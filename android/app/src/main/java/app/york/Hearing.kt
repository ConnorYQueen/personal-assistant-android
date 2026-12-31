package app.york

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer

/** Turns one spoken request into text with the phone's own speech recognition. Use it on the main thread. */
class Hearing(private val context: Context, private val partly: (String) -> Unit = {}, private val level: (Float) -> Unit = {}, private val done: (heard: String, problem: String?) -> Unit) {
    private var recognizer: SpeechRecognizer? = null
    private var going = false
    private var live: () -> Boolean = { true }
    private val main = Handler(Looper.getMainLooper())
    /** What was said before a pause. Android ends at the first short one, so this keeps listening and joins the parts. */
    private var sofar = ""
    private var began = 0L
    private var mine: Pair<String?, Approvals.Pending?>? = null
    private var newest = 0L
    private var latest = ""
    /** How often the phone's speech recognition was lost during this request. */
    private var lost = 0
    private val quiet = Runnable { finish(sofar, null) }
    private val giveUp = Runnable { if (sofar.isNotBlank()) finish(sofar, null) else finish("", "${Store.name} stopped listening because nothing came back. Try again.") }

    fun start(offline: Boolean = true) {
        recognizer?.destroy(); recognizer = null
        val other = SpeechRecognizer.isRecognitionAvailable(context)
        val onDevice = offline && SpeechRecognizer.isOnDeviceRecognitionAvailable(context) && !(other && SystemClock.elapsedRealtime() < unwell)
        if (!going) { going = true; lost = 0; val heard = Speaker.heard(); mine = heard to Approvals.pending?.takeIf { heard != null && it.question == heard }; sofar = ""; began = SystemClock.elapsedRealtime(); live = Store.untilStopped(); current?.takeIf { it !== this }?.end(); current = this }
        Speaker.quiet()
        if (!onDevice && !other) return finish("", "This phone has no speech recognition. Type your request instead.")
        latest = ""; main.removeCallbacks(giveUp); main.postDelayed(giveUp, 25_000)
        fun best(results: Bundle?) = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull().orEmpty()
        val fresh = if (onDevice) SpeechRecognizer.createOnDeviceSpeechRecognizer(context) else SpeechRecognizer.createSpeechRecognizer(context)
        recognizer = fresh
        fresh.setRecognitionListener(object : RecognitionListener {
            private fun mine() = going && recognizer === fresh
            override fun onResults(results: Bundle?) { if (mine()) pause(best(results), offline) }
            override fun onPartialResults(partial: Bundle?) { if (mine()) best(partial).let { if (it.isNotBlank() && it != latest) { latest = it; newest = SystemClock.elapsedRealtime(); main.removeCallbacks(quiet) }; partly(join(sofar, it)) } }
            override fun onError(error: Int) {
                if (!mine()) return
                if (onDevice && error in 12..13) { main.post { if (mine()) start(offline = false) }; return }
                // Android closed or is still starting its speech recognition, often because memory ran short. What was heard so far is kept.
                if (error in LOST) { sofar = join(sofar, latest); latest = "" }
                // The other one may need the internet. Without it, the one on the phone is the better bet after all.
                if (!onDevice && error in OFFLINE && SystemClock.elapsedRealtime() < unwell) { unwell = 0; main.post { if (mine()) start(offline) }; return }
                if (error in LOST && lost < 2) {
                    lost += 1; Local.yield(context); fresh.destroy()
                    // The phone's other speech recognition takes over if there is one, and keeps the job for a while.
                    if (onDevice && error == SpeechRecognizer.ERROR_SERVER_DISCONNECTED) unwell = SystemClock.elapsedRealtime() + UNWELL_MS
                    main.postDelayed({ if (mine()) start(offline) }, 300L * lost); return
                }
                // 6 and 7: nobody has said anything yet, or nothing more. Someone who is thinking gets time to.
                if (error == SpeechRecognizer.ERROR_SPEECH_TIMEOUT || error == SpeechRecognizer.ERROR_NO_MATCH) {
                    if (sofar.isNotBlank()) return pause("", offline)
                    if (SystemClock.elapsedRealtime() - began < THINK_MS) { main.postDelayed({ if (mine()) start(offline) }, 60); return }
                }
                if (sofar.isNotBlank()) return finish(sofar, null)
                finish("", if (error == SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS) "Android didn't let ${Store.name} use the microphone. Open the app and try again." else if (error in LOST) "The phone's speech recognition stopped working (code $error). Try again in a moment, or restart the phone if it keeps happening." else "${Store.name} didn't catch that (code $error). Try again.")
            }
            override fun onRmsChanged(rms: Float) { if (mine()) level(rms) }
            override fun onReadyForSpeech(params: Bundle?) = Unit
            override fun onBeginningOfSpeech() = Unit
            override fun onBufferReceived(buffer: ByteArray?) = Unit
            override fun onEndOfSpeech() = Unit
            override fun onEvent(type: Int, params: Bundle?) = Unit
        })
        fresh.startListening(Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM).putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            .putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, PAUSE_MS).putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS, PAUSE_MS))
    }

    private fun join(first: String, second: String) = listOf(first.trim(), second.trim()).filter { it.isNotEmpty() }.joinToString(" ")

    /** Android says the owner finished. Wait until it has really been quiet for a while, and longer in the middle of a sentence. */
    private fun pause(more: String, offline: Boolean) {
        sofar = join(sofar, more); if (more.isNotBlank() && latest.isBlank()) newest = SystemClock.elapsedRealtime()
        partly(sofar)
        val left = Rules.patience(sofar) - (SystemClock.elapsedRealtime() - newest)
        if (sofar.isBlank() || left <= 0) return finish(sofar, null)
        main.removeCallbacks(quiet); main.postDelayed(quiet, left)
        start(offline)
    }

    fun cancel() { going = false; close() }
    private fun end() = finish("", null)
    private fun close() { if (current === this) current = null; main.removeCallbacks(giveUp); main.removeCallbacks(quiet); recognizer?.destroy(); recognizer = null }
    private fun finish(heard: String, problem: String?) { if (!going) return; going = false; close(); answering = mine; waited = if (newest > 0 && heard.isNotBlank()) SystemClock.elapsedRealtime() - newest else -1
        try { if (live()) done(heard, problem) else done("", null) } finally { answering = null; waited = -1 } }

    companion object {
        private val LOST = setOf(SpeechRecognizer.ERROR_SERVER_DISCONNECTED, SpeechRecognizer.ERROR_RECOGNIZER_BUSY, SpeechRecognizer.ERROR_CLIENT)
        private val OFFLINE = setOf(SpeechRecognizer.ERROR_NETWORK, SpeechRecognizer.ERROR_NETWORK_TIMEOUT, SpeechRecognizer.ERROR_SERVER)
        private const val UNWELL_MS = 60 * 60_000L
        /** Until then, the recognition that runs on the phone isn't tried, because it was just lost. */
        internal var unwell = 0L
        private const val PAUSE_MS = 2_000L
        /** How long someone can take before the first word. */
        private const val THINK_MS = 10_000L
        private var current: Hearing? = null
        /** How long after the last word it took to decide the owner was done. Set only while what they said is handled, and otherwise -1. */
        @Volatile var waited = -1L
            private set
        /** What the owner had just heard, to the end, when they began to answer: the words, and the open question if that's what it was. Set only while their answer is handled. */
        @Volatile var answering: Pair<String?, Approvals.Pending?>? = null
            internal set
        /** Stop ends whatever is being heard, and nothing said before it is acted on. */
        fun stop() { Handler(Looper.getMainLooper()).post { current?.end() } }
    }
}
