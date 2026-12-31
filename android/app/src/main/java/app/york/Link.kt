package app.york

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import java.security.MessageDigest
import java.security.SecureRandom
import java.security.cert.CertificateException
import java.security.cert.X509Certificate
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import javax.net.ssl.SSLContext
import javax.net.ssl.X509TrustManager
import okhttp3.ConnectionSpec
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.TlsVersion
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.json.JSONObject

class PinnedTrust(private val pin: String) : X509TrustManager {
    override fun checkServerTrusted(chain: Array<X509Certificate>, authType: String) {
        val actual = MessageDigest.getInstance("SHA-256").digest(chain.first().encoded)
        val expected = pin.chunked(2).map { it.toInt(16).toByte() }.toByteArray()
        if (!MessageDigest.isEqual(actual, expected)) throw CertificateException("This is not the hub ${Store.name} was paired with.")
    }
    override fun checkClientTrusted(chain: Array<X509Certificate>, authType: String) = throw CertificateException("Not supported")
    override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
}

class Link(private val context: Context, private val run: (String, JSONObject, () -> Boolean) -> JSONObject) {
    private val main = Handler(Looper.getMainLooper())
    private val slow = Executors.newSingleThreadExecutor()
    private val quick = Executors.newSingleThreadExecutor()
    private val cancelled = ConcurrentHashMap.newKeySet<String>()
    private val asking = ConcurrentHashMap<String, (String, Boolean, Boolean) -> Unit>()
    /** Requests that got a first answer and are still being worked on. */
    private val longer = ConcurrentHashMap.newKeySet<String>()
    /** The owner called something off. Until they ask again, or this time passes, nothing that was already on its way may run. */
    @Volatile private var offUntil = 0L
    private var owed = false
    /** Requests for timed tasks. "Never mind" is about what the owner just asked, not about these. */
    private val timed = ConcurrentHashMap.newKeySet<String>()
    /** Requests made while it's still connecting. They go out after the hub says hello, and after any FORGET it is owed. */
    private val queued = LinkedHashMap<String, String>()
    private var greeted = false
    private var hub = ""
    private val hearing = ConcurrentHashMap<String, (String) -> Unit>()
    private val connectivity = context.getSystemService(ConnectivityManager::class.java)
    @Volatile private var socket: WebSocket? = null
    private var client: OkHttpClient? = null
    private var attempt = 0
    /** Finding the phone can take seconds, and music buttons mustn't wait for it. */
    private val finding = java.util.concurrent.Executors.newSingleThreadExecutor()
    private var stopped = false
    private val retry = Runnable { open() }
    private val network = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) { main.post { if (Status.link != CONNECTED) { attempt = 0; open() } } }
    }

    fun start() { connectivity.registerDefaultNetworkCallback(network); main.post { open() } }

    fun restart() = main.post { attempt = 0; open() }

    fun stop() {
        stopped = true
        connectivity.unregisterNetworkCallback(network)
        main.removeCallbacks(retry)
        socket?.cancel(); slow.shutdownNow(); finding.shutdownNow(); quick.shutdownNow()
        Status.link = "Off"
    }

    /** Call on the main thread, like forget. */
    fun ask(text: String, forTask: Boolean = false, own: Boolean = true, photos: List<Photos.Photo> = emptyList(), progress: (String) -> Unit = {}, answer: (String, Boolean, Boolean) -> Unit) {
        offUntil = 0
        val id = UUID.randomUUID().toString()
        asking[id] = answer; hearing[id] = progress; if (forTask) timed.add(id)
        val message = JSONObject().put("type", "ask").put("id", id).put("text", text).put("name", Store.name).put("later", true).put("own", own && !forTask).put("heard", Hearing.answering?.first).put("context", Now.note).put("memory", Memory.note(text, all = false)).put("zone", java.time.ZoneId.systemDefault().id).apply { if (photos.isNotEmpty()) put("photos", org.json.JSONArray(photos.map { it.jpeg })) }.toString()
        if (socket != null && !greeted) queued[id] = message
        if (socket == null || (greeted && socket?.send(message) != true)) finish(id, "I'm not connected right now. Check that Tailscale is on.")
        else {
            main.postDelayed({ if (id !in longer) finish(id, "${Store.name} took too long to answer.") }, 200_000)
            main.postDelayed({ finish(id, "I lost track of that one. Ask me again.") }, 35 * 60_000)
        }
    }

    /** The owner called off what they asked for, so the agent on the VPS has to stop too. */
    fun forget(all: Boolean) {
        if (!all && asking.keys.all { it in timed }) return
        offUntil = SystemClock.elapsedRealtime() + 30_000
        queued.clear()
        owed = !greeted || socket?.send(FORGET) != true
        asking.keys.toList().forEach { finish(it, "Cancelled.") }
    }

    private fun finish(id: String, text: String, ok: Boolean = false) { hearing.remove(id); longer.remove(id); timed.remove(id); asking.remove(id)?.let { main.post { it(text, ok, false) } } }

    /** An answer from the hub. more: another one will follow. */
    private fun answered(id: String, text: String, ok: Boolean, more: Boolean) {
        val tell = asking[id] ?: return main.post { if (ok && text.isNotBlank() && SystemClock.elapsedRealtime() > offUntil) Chat.late(context, text) }.let {}
        if (!more) return finish(id, text, ok)
        longer.add(id); main.post { tell(text, ok, true) }
    }

    /** A short break is normal when the phone changes networks, and the hub keeps the answers meanwhile. */
    private fun endAsks() { queued.clear(); asking.keys.toList().forEach { finish(it, "I lost my connection. Ask me again in a moment.") } }

    private fun greet(from: WebSocket, run: String) {
        // A hub that restarted has forgotten what it was asked, so nothing more will come for those.
        if (hub.isNotEmpty() && run != hub) asking.keys.filter { it !in queued }.forEach { finish(it, "My connection restarted, so I lost track of that. Ask me again.") }
        hub = run; greeted = true
        if (owed) owed = !from.send(FORGET)
        queued.values.toList().also { queued.clear() }.forEach { from.send(it) }
    }

    private fun open() {
        main.removeCallbacks(retry)
        if (stopped) return
        val old = socket; socket = null; greeted = false; old?.cancel()
        // Only one of the two may control the phone, so the VPS is cut off while a direct model is chosen.
        if (Store.direct) { endAsks(); Status.link = "Off"; return }
        val pairing = Store.pairing ?: run { endAsks(); Status.link = "Not paired yet"; return }
        Status.link = "Connecting"
        val trust = PinnedTrust(pairing.pin)
        val tls = SSLContext.getInstance("TLS").apply { init(null, arrayOf(trust), SecureRandom()) }
        client?.dispatcher?.executorService?.shutdown()
        val fresh = OkHttpClient.Builder()
            .sslSocketFactory(tls.socketFactory, trust)
            .hostnameVerifier { _, _ -> true }
            .connectionSpecs(listOf(ConnectionSpec.Builder(ConnectionSpec.RESTRICTED_TLS).tlsVersions(TlsVersion.TLS_1_3).build()))
            .followRedirects(false).pingInterval(25, TimeUnit.SECONDS).connectTimeout(10, TimeUnit.SECONDS).build()
        client = fresh
        socket = fresh.newWebSocket(Request.Builder().url(pairing.url).header("Authorization", "Bearer ${pairing.token}").build(), Listener())
    }

    private inner class Listener : WebSocketListener() {
        override fun onOpen(webSocket: WebSocket, response: Response) { main.post { if (webSocket === socket) { attempt = 0; Status.link = CONNECTED } } }
        override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) = lost(webSocket, if (response?.code == 401) "The hub refused this pairing" else "Can't reach your server")
        override fun onClosing(webSocket: WebSocket, code: Int, reason: String) { webSocket.close(1000, null); lost(webSocket, "Disconnected") }

        override fun onMessage(webSocket: WebSocket, text: String) {
            val message = try { JSONObject(text) } catch (_: Exception) { return }
            val id = message.optString("id")
            when (message.optString("type")) {
                "hello" -> main.post { if (webSocket === socket) { Status.agent = message.optBoolean("agent", true); greet(webSocket, message.optString("run")) } }
                "reply" -> if (message.optBoolean("joined")) finish(id, Chat.JOINED, true) else answered(id, message.optString("text"), !message.optBoolean("error"), message.optBoolean("more"))
                "later" -> answered(id, message.optString("text"), !message.optBoolean("error"), message.optBoolean("more"))
                "unstopped" -> main.post { Chat.late(context, "I couldn't confirm that it stopped. Have a look at the app before you ask again.") }
                "progress" -> hearing[id]?.let { tell -> main.post { if (asking.containsKey(id)) tell(message.optString("text")) } }
                "cancel" -> cancelled.add(id)
                "call" -> {
                    val action = message.optString("action")
                    val end = SystemClock.elapsedRealtime() + message.optLong("expiresInMs", 30_000)
                    val going = Store.untilDropped()
                    val live = { id !in cancelled && SystemClock.elapsedRealtime() < end && webSocket === socket && !Store.direct && going() }
                    (if (action == "where") finding else if (action in QUICK) quick else slow).execute {
                        val answer = JSONObject().put("type", "result").put("id", id)
                        try {
                            if (Store.paused) throw Refused("The owner stopped ${Store.name}. They can resume it in the app.")
                            if (SystemClock.elapsedRealtime() < offUntil) throw Refused("The owner called this off. Don't continue with it.")
                            if (!live()) throw Refused("This request expired before it could run.")
                            answer.put("result", run(action, message.optJSONObject("params") ?: JSONObject(), live))
                        } catch (error: Refused) { answer.put("error", error.message) }
                        catch (error: Exception) { answer.put("error", "${Store.name} hit a problem on the phone (${error.javaClass.simpleName}). Check the phone before trying again.") }
                        cancelled.remove(id)
                        webSocket.send(answer.toString())
                    }
                }
            }
        }
    }

    private fun lost(from: WebSocket, why: String) {
        main.post {
            if (from !== socket || stopped) return@post
            socket = null; greeted = false
            if (Status.link == CONNECTED) Stats.count(Stats.LOST)
            Status.link = why
            main.postDelayed({ if (socket == null || Status.link != CONNECTED) endAsks() }, 25_000)
            main.removeCallbacks(retry)
            main.postDelayed(retry, minOf(30_000L, 1_000L shl minOf(attempt++, 5)))
        }
    }

    private companion object {
        const val CONNECTED = "Connected"
        val QUICK = setOf("status", "character", "number", "music.control", "texts.read", "calendar.read", "notices.read")
        const val FORGET = """{"type":"forget"}"""
    }
}
