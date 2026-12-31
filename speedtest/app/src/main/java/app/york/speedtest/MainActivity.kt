package app.york.speedtest

import android.Manifest
import android.app.Activity
import android.app.DownloadManager
import android.content.*
import android.content.pm.PackageManager
import android.media.*
import android.net.Uri
import android.os.*
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.view.View
import android.view.WindowManager
import android.widget.*
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread

/** A test only: how fast, how warm and how natural a model on this phone is. It can't touch other apps. */
class MainActivity : Activity() {
    private lateinit var state: TextView; private lateinit var log: TextView
    private lateinit var get: Button; private lateinit var test: Button; private lateinit var talk: Button; private lateinit var copy: Button; private lateinit var retry: Button
    private val prefs by lazy { getSharedPreferences("speed", MODE_PRIVATE) }
    private val model by lazy { File(getExternalFilesDir(null), FILE) }
    @Volatile private var busy = false
    @Volatile private var live = false
    private var voice: TextToSpeech? = null
    private val speaking = AtomicInteger()

    override fun onCreate(saved: Bundle?) {
        super.onCreate(saved)
        val pad = (20 * resources.displayMetrics.density).toInt()
        val column = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(pad, pad, pad, pad) }
        fun text(size: Float) = TextView(this).apply { textSize = size; setPadding(0, 0, 0, pad / 2); column.addView(this) }
        fun button(name: String, act: () -> Unit) = Button(this).apply { text = name; isAllCaps = false; textSize = 17f; setOnClickListener { act() }; column.addView(this, LinearLayout.LayoutParams(-1, -2)) }
        text(24f).text = "Personal Assistant speed test"
        text(15f).text = "Tries Gemma 4 E2B, a small model that runs on this phone. It hears you directly and nothing you say leaves the phone. It can't use your other apps: it only says what it would do."
        get = button("1. Download the model (2.5 GB, Wi-Fi)") { download() }
        test = button("2. Run the speed test") { speedTest() }
        talk = button("3. Talk to it") { if (live) { live = false; hush(); refresh(); state.text = "Stopping…" } else startTalking() }
        copy = button("Copy the results") { getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("Speed test", prefs.getString("results", ""))); Toast.makeText(this, "Copied", Toast.LENGTH_SHORT).show() }
        retry = button("Try the graphics chip again") { prefs.edit().remove("noGraphics").commit(); refresh() }
        state = text(17f); log = text(15f).apply { setTextIsSelectable(true) }
        setContentView(ScrollView(this).apply { fitsSystemWindows = true; addView(column) })
        // If a part of the test closed the whole app, say which.
        prefs.getString("running", null)?.let { part -> prefs.edit().remove("running").commit(); note("$part: this was interrupted. Either the app was closed or this phone can't manage it."); if (part.startsWith("Graphics")) prefs.edit().putBoolean("noGraphics", true).apply() }
        log.text = prefs.getString("results", ""); refresh()
    }

    override fun onResume() { super.onResume(); refresh() }
    override fun onStop() { super.onStop(); live = false; hush() }
    override fun onDestroy() { voice?.shutdown(); super.onDestroy() }

    private fun ready() = model.length() == SIZE && prefs.getBoolean("checked", false)
    private fun refresh() {
        val waiting = prefs.getLong("download", -1) != -1L
        get.isEnabled = !busy && !ready() && !waiting; test.isEnabled = !busy && ready(); talk.isEnabled = live || (!busy && ready()); talk.text = if (live) "Stop talking" else "3. Talk to it"; retry.visibility = if (prefs.getBoolean("noGraphics", false)) View.VISIBLE else View.GONE; retry.isEnabled = !busy; copy.isEnabled = !prefs.getString("results", "").isNullOrBlank()
        if (waiting && !busy) follow() else if (!busy) state.text = if (ready()) "Ready." else "Start with the download."
    }
    private fun say(what: String) = runOnUiThread { state.text = what }
    private fun note(line: String) { val all = ((prefs.getString("results", "") ?: "") + "\n" + line).trim(); prefs.edit().putString("results", all).commit(); runOnUiThread { log.text = all } }
    private fun work(run: () -> Unit) { busy = true; window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON); refresh(); thread { try { run() } catch (e: Throwable) { note("Stopped: ${e.message ?: e.javaClass.simpleName}") } finally { prefs.edit().remove("running").commit(); runOnUiThread { busy = false; live = false; window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON); refresh() } } } }

    // ---- The download

    private fun download() {
        if (getExternalFilesDir(null)!!.usableSpace < SIZE + 1_500_000_000) { state.text = "This needs about 4 GB of free space."; return }
        model.delete(); prefs.edit().putBoolean("checked", false).commit()
        val id = getSystemService(DownloadManager::class.java).enqueue(DownloadManager.Request(Uri.parse(LINK)).setTitle("Gemma 4 for the speed test").setAllowedOverMetered(false).setDestinationInExternalFilesDir(this, null, FILE).setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED))
        prefs.edit().putLong("download", id).commit(); refresh()
    }

    private fun follow() = work { try { finishDownload() } finally { prefs.edit().putLong("download", -1).commit() } }
    /** The download is remembered until it has been checked, so closing the app halfway doesn't lose it. */
    private fun finishDownload() {
        val id = prefs.getLong("download", -1); val loads = getSystemService(DownloadManager::class.java); var end: String? = null
        while (end == null) {
            loads.query(DownloadManager.Query().setFilterById(id)).use { row ->
                if (!row.moveToFirst()) { end = "The download was cancelled."; return@use }
                val got = row.getLong(row.getColumnIndexOrThrow(DownloadManager.COLUMN_BYTES_DOWNLOADED_SO_FAR))
                when (row.getInt(row.getColumnIndexOrThrow(DownloadManager.COLUMN_STATUS))) {
                    DownloadManager.STATUS_SUCCESSFUL -> end = ""
                    DownloadManager.STATUS_FAILED -> end = "The download failed. Try again."
                    DownloadManager.STATUS_PAUSED -> say("Waiting for Wi-Fi. ${got * 100 / SIZE}% done.")
                    else -> say("Downloading: ${got * 100 / SIZE}%. You can leave this screen.")
                }
            }
            if (end == null) Thread.sleep(700)
        }
        if (end != "") { note(end!!); return }
        say("Checking the download…")
        val sum = MessageDigest.getInstance("SHA-256"); model.inputStream().use { from -> val part = ByteArray(1 shl 20); while (true) { val n = from.read(part); if (n < 0) break; sum.update(part, 0, n) } }
        if (sum.digest().joinToString("") { "%02x".format(it) } == SHA) prefs.edit().putBoolean("checked", true).commit() else { model.delete(); note("The download was damaged. Try again.") }
    }

    // ---- The speed test

    private fun warmth() = registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))!!.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 0) / 10.0
    private fun memory() = Debug.getPss() / 1024

    private fun speedTest() = work {
        prefs.edit().remove("results").commit(); val info = ActivityManagerInfo(this)
        note("${Build.MANUFACTURER} ${Build.MODEL}, ${Build.SOC_MODEL}, ${info.total} GB memory (${info.free} GB free), Android ${Build.VERSION.RELEASE}")
        for ((name, gpu) in listOf("Graphics chip" to true, "Main processor" to false)) {
            if (gpu && prefs.getBoolean("noGraphics", false)) { note("\n$name: skipped, because it didn't finish last time."); continue }
            prefs.edit().putString("running", name).commit(); say("$name: loading…"); val before = warmth(); val start = System.nanoTime()
            try {
                Brain(model, cacheDir, gpu).use { brain ->
                    brain.load(); note("\n$name: loaded in ${(System.nanoTime() - start) / 100_000_000 / 10.0} s"); val waits = ArrayList<Long>()
                    for (n in 1..6) {
                        say("$name: question $n of 6…"); brain.fresh(); val reply = brain.ask(assets.open("say/$n.wav").use { it.readBytes() }) {}
                        if (reply.error == null) waits += reply.firstMs
                        note("$n. ${reply.firstMs / 100 / 10.0} s to start, ${reply.allMs / 100 / 10.0} s in all. ${reply.error?.let { "Error: $it" } ?: (reply.text + reply.jobs.joinToString("") { " [would do: $it]" })}")
                    }
                    note("$name: usually starts in ${waits.sorted().getOrNull(waits.size / 2)?.let { "${it / 100 / 10.0} s" } ?: "?"}. Memory ${memory()} MB. Battery ${before}° to ${warmth()}°C.")
                }
            } catch (e: Exception) { note("$name: couldn't run. ${e.message?.take(200)}"); if (gpu) prefs.edit().putBoolean("noGraphics", true).commit() }
            prefs.edit().remove("running").commit()
        }
        say("Done. Tap Copy the results and send them to me.")
    }

    private class ActivityManagerInfo(context: Context) { private val all = android.app.ActivityManager.MemoryInfo().also { context.getSystemService(android.app.ActivityManager::class.java).getMemoryInfo(it) }; val total = all.totalMem / 1_000_000_000; val free = all.availMem / 100_000_000 / 10.0 }

    // ---- Talking

    private fun startTalking() {
        if (busy) return
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) return requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), 1)
        live = true
        if (voice == null) voice = TextToSpeech(this) { }.apply { setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(id: String?) {}
            override fun onDone(id: String?) { left() }
            @Deprecated("Deprecated in Java") override fun onError(id: String?) { left() }
            override fun onStop(id: String?, interrupted: Boolean) { left() }
        }) }
        work { talking() }
    }
    override fun onRequestPermissionsResult(code: Int, names: Array<String>, results: IntArray) { if (results.firstOrNull() == PackageManager.PERMISSION_GRANTED) startTalking() else state.text = "Talking needs the microphone." }

    private fun left() { speaking.updateAndGet { maxOf(0, it - 1) } }
    private fun hush() { voice?.stop(); speaking.set(0) }
    private fun speak(sentence: String) { speaking.incrementAndGet(); if (voice?.speak(sentence, TextToSpeech.QUEUE_ADD, null, "s${System.nanoTime()}") != TextToSpeech.SUCCESS) left() }

    private fun talking() {
        val gpu = !prefs.getBoolean("noGraphics", false); prefs.edit().putString("running", if (gpu) "Graphics chip, talking" else "Talking").commit(); say("Loading. This can take a while the first time…")
        Brain(model, cacheDir, gpu).use { brain ->
            try { brain.load() } catch (e: Exception) { if (gpu) { prefs.edit().putBoolean("noGraphics", true).commit(); note("The graphics chip couldn't load it. Tap Talk again to use the main processor.") }; throw e }
            val size = maxOf(AudioRecord.getMinBufferSize(16_000, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT), 32_000)
            // This kind of listening takes the phone's own voice out of what the microphone hears.
            @Suppress("MissingPermission") val mic = AudioRecord(MediaRecorder.AudioSource.VOICE_COMMUNICATION, 16_000, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, size)
            if (mic.state != AudioRecord.STATE_INITIALIZED) { mic.release(); note("The microphone is in use by something else."); return }
            val said = java.util.concurrent.LinkedBlockingQueue<Pair<ShortArray, Int>>(); val turn = AtomicInteger()
            val thinker = thread {
                try { while (live) {
                    val (sound, mine) = said.poll(200, java.util.concurrent.TimeUnit.MILLISECONDS) ?: continue; var rest = ""
                    say("Thinking…")
                    val reply = brain.ask(Ears.wav(sound)) { more -> if (turn.get() == mine) { val (whole, open) = Ears.sentences(rest + more); rest = open; whole.forEach(::speak) } }
                    if (turn.get() == mine && rest.isNotBlank()) speak(rest)
                    note("Personal Assistant (${reply.firstMs / 100 / 10.0} s): ${reply.error?.let { "Error: $it" } ?: reply.text}${reply.jobs.joinToString("") { " [would do: $it]" }}")
                    if (reply.error != null) brain.fresh()
                    if (live && turn.get() == mine) say("Listening. Just talk, and interrupt any time.")
                } } catch (e: Exception) { note("Stopped: ${e.message}"); live = false }
            }
            try {
                mic.startRecording(); say("Listening. Just talk, and interrupt any time."); val ears = Ears(); val piece = ShortArray(320); var was = false
                while (live) {
                    var got = 0; while (got < 320) { val n = mic.read(piece, got, 320 - got); if (n <= 0) throw IllegalStateException("The microphone stopped."); got += n }
                    val whole = ears.hear(piece.copyOf(), speaking.get() > 0)
                    // Talking over it stops it at once.
                    if (ears.hearing && !was) { turn.incrementAndGet(); hush(); say("Hearing you…") }; was = ears.hearing
                    if (whole != null) said.put(whole to turn.get())
                }
            } finally { live = false; mic.stop(); mic.release(); hush(); thinker.join() }
        }
    }

    private companion object {
        const val FILE = "gemma-4-E2B-it.litertlm"
        const val LINK = "https://huggingface.co/litert-community/gemma-4-E2B-it-litert-lm/resolve/c6a1202a829ddd234650c1adaebfa7215c935c8b/gemma-4-E2B-it.litertlm"
        const val SIZE = 2_481_831_936L
        const val SHA = "3bbd6af6e175fec302cf1a0ebbbf13a0dd15a446215e20abec980042d9f27415"
    }
}
