package app.york

import android.app.ActivityManager
import android.app.ApplicationExitInfo
import android.app.DownloadManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.Message
import android.os.Messenger
import android.os.RemoteException
import android.os.SystemClock
import java.io.File
import java.security.MessageDigest

/** The model on this phone, for everyday chat. The app decides what it gets: see Smalltalk. Call everything on the main thread. */
object Local {
    const val LABEL = "Gemma, on this phone"
    private const val FILE = "gemma-4-E2B-it.litertlm"
    private const val LINK = "https://huggingface.co/litert-community/gemma-4-E2B-it-litert-lm/resolve/c6a1202a829ddd234650c1adaebfa7215c935c8b/gemma-4-E2B-it.litertlm"
    private const val SIZE = 2_481_831_936L
    private const val SHA = "3bbd6af6e175fec302cf1a0ebbbf13a0dd15a446215e20abec980042d9f27415"
    /** For the second copy while it's checked, and what it keeps for a faster start. */
    private const val SPACE = SIZE + 1_000_000_000L
    /** Phones sold with 8 GB report a little less. */
    private const val MEMORY = 7_000_000_000L
    private val main = Handler(Looper.getMainLooper())

    // ---- The file

    enum class Load { NONE, WAITING, COMING, CHECKING, HERE }
    @Volatile private var checking = false
    /** Where only this app can reach it, so it stays the file that was checked. */
    private fun file(context: Context) = File(context.filesDir, FILE)
    private fun fresh(context: Context) = File(context.getExternalFilesDir(null), FILE)
    fun fits(context: Context) = ActivityManager.MemoryInfo().also { context.getSystemService(ActivityManager::class.java).getMemoryInfo(it) }.totalMem >= MEMORY

    /** Where the download is, and how much of it is here in percent. Also checks a download that has just finished. */
    fun load(context: Context): Pair<Load, Int> {
        if (Store.localReady) return if (file(context).length() == SIZE) Load.HERE to 100 else { Store.localReady = false; Load.NONE to 0 }
        if (checking) return Load.CHECKING to 100
        val id = Store.localDownload; if (id < 0) return Load.NONE to 0
        context.getSystemService(DownloadManager::class.java).query(DownloadManager.Query().setFilterById(id))?.use { row ->
            if (row.moveToFirst()) {
                val got = (row.getLong(row.getColumnIndexOrThrow(DownloadManager.COLUMN_BYTES_DOWNLOADED_SO_FAR)) * 100 / SIZE).toInt().coerceIn(0, 100)
                when (row.getInt(row.getColumnIndexOrThrow(DownloadManager.COLUMN_STATUS))) {
                    DownloadManager.STATUS_SUCCESSFUL -> { check(context.applicationContext); return Load.CHECKING to 100 }
                    DownloadManager.STATUS_FAILED -> { context.getSystemService(DownloadManager::class.java).remove(id); Store.localTrouble = "The download failed. Tap to try again" }
                    DownloadManager.STATUS_RUNNING -> return Load.COMING to got
                    else -> return Load.WAITING to got
                }
            } else Store.localTrouble = "The download was cancelled. Tap to try again"
        }
        Store.localDownload = -1; return Load.NONE to 0
    }

    fun download(context: Context) {
        if (load(context).first != Load.NONE) return
        val folder = context.getExternalFilesDir(null) ?: throw Refused("The phone's storage isn't available right now.")
        file(context).delete(); fresh(context).delete()
        if (folder.usableSpace < SIZE + SPACE) throw Refused("This needs about 6 GB of free space while it installs, and 2.5 GB after that.")
        Store.localTrouble = ""
        Store.localDownload = context.getSystemService(DownloadManager::class.java).enqueue(DownloadManager.Request(Uri.parse(LINK)).setTitle("${Store.name}: the model for this phone").setAllowedOverMetered(false).setAllowedOverRoaming(false)
            .setDestinationInExternalFilesDir(context, null, FILE).setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED))
    }

    /** Only the exact file this version was made for is ever loaded. It's checked while it's copied to where nothing else can change it. */
    private fun check(context: Context) {
        checking = true
        kotlin.concurrent.thread(name = "model-check") {
            val right = try { val sum = MessageDigest.getInstance("SHA-256"); val part = ByteArray(1 shl 20); fresh(context).inputStream().use { from -> file(context).outputStream().use { to -> while (true) { val count = from.read(part); if (count < 0) break; sum.update(part, 0, count); to.write(part, 0, count) } } }; sum.digest().joinToString("") { "%02x".format(it) } == SHA } catch (_: java.io.IOException) { false }
            fresh(context).delete()
            main.post { checking = false; Store.localDownload = -1; Store.localReady = right; if (!right) { file(context).delete(); Store.localTrouble = "The download was damaged. Tap to try again" } else warm(context); Status.changed() }
        }
    }

    fun delete(context: Context) {
        close(context); Store.local = false; Store.localReady = false; Store.localTrouble = ""
        Store.localDownload.takeIf { it >= 0 }?.let { context.getSystemService(DownloadManager::class.java).remove(it) }; Store.localDownload = -1
        file(context).delete(); fresh(context).delete(); File(context.cacheDir, "model").deleteRecursively()
    }

    // ---- Running it

    private var link: ServiceConnection? = null
    private var door: Messenger? = null
    private var loaded = false
    private var count = 0
    private var asking: Triple<Int, (String?) -> Unit, Long>? = null
    private var turns = 0
    private var spoke = 0L
    /** A request that came while it was still loading. It gets a short wait, because the online model isn't quick either. */
    private var queued: Pair<Context, Triple<String, (String?) -> Unit, Long>>? = null
    /** Why the last chat went online, for Settings. */
    @Volatile private var missed = ""
    /** Takes its place in tests: gets the rules and the words, and gives the answer. */
    internal var fake: ((String, String) -> String?)? = null

    /** Android took its memory for something else, so it waits a while before loading again. */
    private var notBefore = 0L
    val ready: Boolean get() = Store.local && (fake != null || loaded)
    /** Being loaded right now. */
    val coming: Boolean get() = Store.local && fake == null && link != null && !loaded
    /** The last thing said in the conversation came from this model, not long ago. */
    val talking: Boolean get() = spoke > 0 && SystemClock.elapsedRealtime() - spoke < TALK_MS
    fun over() { spoke = 0 }

    /** Loads it before it's needed. Until it's ready the online model answers, so nobody waits for this. */
    fun warm(context: Context) {
        if (!Store.local || fake != null) return
        val app = context.applicationContext
        rest(app)
        if (link != null || SystemClock.elapsedRealtime() < notBefore || Store.localTrouble.isNotEmpty() || load(app).first != Load.HERE) return
        val memory = ActivityManager.MemoryInfo().also { app.getSystemService(ActivityManager::class.java).getMemoryInfo(it) }
        if (memory.lowMemory) return
        val number = ++loads
        val back = Messenger(Handler(Looper.getMainLooper()) { message -> if (number == loads) heard(app, message); true })
        val mine = object : ServiceConnection {
            override fun onServiceConnected(name: ComponentName, binder: IBinder) {
                if (link !== this) return
                door = Messenger(binder)
                send(ModelService.LOAD, 0, back) { putString("model", file(app).path); putString("cache", File(app.cacheDir, "model").apply { mkdirs() }.path); putBoolean("gpu", Store.localGpu) }
            }
            override fun onServiceDisconnected(name: ComponentName) {
                if (link !== this) return
                close(app)
                // Android writes down why a moment later. Only a real crash means that this phone can't run it this way.
                main.postDelayed({ if (crashed(app)) broke() else notBefore = SystemClock.elapsedRealtime() + IDLE_MS }, 1_500)
            }
        }
        replies = back
        if (app.bindService(Intent(app, ModelService::class.java), mine, Context.BIND_AUTO_CREATE)) link = mine else app.unbindService(mine)
    }
    private var replies: Messenger? = null
    private var loads = 0
    private fun rest(app: Context) { main.removeCallbacksAndMessages(IDLE); main.postDelayed({ close(app) }, IDLE, IDLE_MS) }
    private fun crashed(context: Context) = try { context.getSystemService(ActivityManager::class.java).getHistoricalProcessExitReasons(context.packageName, 0, 10).firstOrNull { it.processName.endsWith(ModelService.PROCESS) }?.reason in setOf(ApplicationExitInfo.REASON_CRASH, ApplicationExitInfo.REASON_CRASH_NATIVE, ApplicationExitInfo.REASON_ANR, ApplicationExitInfo.REASON_INITIALIZATION_FAILURE) } catch (_: RuntimeException) { false }

    /** The graphics chip is much faster, but not every phone can run a model on it. */
    private fun broke() { if (Store.localGpu) Store.localGpu = false else Store.localTrouble = "It couldn't run on this phone. Tap to try again"; Status.changed() }

    /** Hearing the owner matters more than this model, so it gives its memory back and stays away for a while. */
    fun yield(context: Context) { if (link == null) return; val waiting = queued != null || asking != null; close(context); notBefore = SystemClock.elapsedRealtime() + IDLE_MS; if (waiting) missed = "the phone needed its memory to hear you"; Status.changed() }

    fun close(context: Context) {
        main.removeCallbacksAndMessages(IDLE)
        loads += 1; val old = link; link = null; door = null; loaded = false; turns = 0
        if (old != null) try { context.applicationContext.unbindService(old) } catch (_: IllegalArgumentException) { }
        queued?.let { queued = null; missed = "it couldn't load"; it.second.second(null) }
        finish(null, "it was closed partway")
    }

    private fun send(what: Int, id: Int, back: Messenger?, fill: Bundle.() -> Unit = {}) = try { door?.send(Message.obtain(null, what, id, 0).apply { replyTo = back; data = Bundle().apply(fill) }); door != null } catch (_: RemoteException) { false }

    private fun heard(app: Context, message: Message) {
        when (message.what) {
            ModelService.READY -> if (link != null) { loaded = true; Status.changed(); queued?.let { (context, one) -> queued = null; ask(context, one.first, one.second) } }
            ModelService.FAILED -> if (link != null) { close(app); broke(); main.postDelayed({ warm(app) }, 1_500) }
            ModelService.ANSWER -> if (asking?.first == message.arg1) finish(message.data.getString("text"))
        }
    }

    private fun finish(text: String?, why: String = "the online model was a better fit") { val one = asking ?: return; asking = null; val good = text?.let(Smalltalk::clean); if (good == null) { turns = 0; missed = why } else { missed = ""; turns += 1; spoke = SystemClock.elapsedRealtime() }; one.second(good) }

    /** answer gets null if the online model should answer instead. */
    fun ask(context: Context, text: String, answer: (String?) -> Unit) {
        if (coming && queued == null && asking == null) {
            val one = Triple(text, answer, SystemClock.elapsedRealtime()); queued = context.applicationContext to one
            main.postDelayed({ if (queued?.second === one) { queued = null; missed = "it was still loading"; Status.changed(); answer(null) } }, LOAD_MS)
            return
        }
        if (!ready || asking != null) return answer(null)
        rest(context.applicationContext)
        val fresh = turns == 0 || turns >= MOST || !talking; if (fresh) turns = 0
        val id = ++count; asking = Triple(id, answer, SystemClock.elapsedRealtime()); val rules = Smalltalk.rules(Store.name, Memory.note(text, all = true), java.time.LocalDateTime.now())
        fake?.let { made -> main.post { if (asking?.first == id) finish(made(rules, text)) }; return }
        if (!send(ModelService.ASK, id, replies) { putString("text", text); putBoolean("fresh", fresh); putString("rules", rules) }) return finish(null)
        main.postDelayed({ if (asking?.first == id) { send(ModelService.DROP, id, replies); finish(null, "it took too long to answer"); Status.changed() } }, WAIT_MS)
    }

    /** The owner called it off. Call after Store.drop, so the request ends instead of moving to the online model. */
    fun drop() { queued?.let { queued = null; it.second.second(null) }; val one = asking ?: return; send(ModelService.DROP, one.first, replies); finish(null, missed) }

    /** For Settings. */
    fun note(context: Context): String {
        val (state, percent) = load(context)
        return when {
            !fits(context) -> "Needs a phone with at least 8 GB of memory"
            Store.localTrouble.isNotEmpty() -> Store.localTrouble
            state == Load.WAITING -> "Waiting for Wi-Fi. $percent% downloaded"
            state == Load.COMING -> "Downloading: $percent%"
            state == Load.CHECKING -> "Checking the download…"
            state == Load.NONE -> "Off. Needs a one-time download of 2.5 GB"
            !Store.local -> "Off. The model is downloaded"
            else -> "On. Everyday chat stays on this phone" + (if (Store.localGpu) "" else ". Running without the graphics chip, so it's slower") + (if (loaded) ". Ready now" else if (link != null) ". Loading" else ". Loads when you talk to it") + (if (missed.isEmpty()) "" else ". The last chat went online because $missed")
        }
    }

    private val IDLE = Any()
    private const val IDLE_MS = 10 * 60_000L
    private const val LOAD_MS = 3_000L
    private const val WAIT_MS = 6_000L
    private const val TALK_MS = 2 * 60_000L
    private const val MOST = 10
}
