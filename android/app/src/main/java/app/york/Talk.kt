package app.york

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import com.k2fsa.sherpa.onnx.GenerationConfig
import com.k2fsa.sherpa.onnx.OfflineTts
import com.k2fsa.sherpa.onnx.OfflineTtsConfig
import com.k2fsa.sherpa.onnx.OfflineTtsKokoroModelConfig
import com.k2fsa.sherpa.onnx.OfflineTtsModelConfig
import com.k2fsa.sherpa.onnx.OfflineTtsSupertonicModelConfig
import java.util.concurrent.Executors
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/** A voice that comes with the app and never uses the internet. */
data class Own(val number: Int, val label: String, val fast: Boolean, val speaker: Int, val speed: Float, val robot: Boolean = false,
    /** How much higher than recorded it sounds. */ val pitch: Float = 1f) {
    val id get() = "own:$number"

    companion object {
        // The owner chose these speeds by ear: 1 to 10, 14 and the robot are 20% quicker than the samples they heard.
        val all = (1..10).map { Own(it, "Voice $it", true, it - 1, 1.05f * 1.2f) } + listOf(
            Own(11, "Voice 11 (slower to answer)", false, 3, 1f), Own(12, "Voice 12 (slower to answer)", false, 2, 1f),
            Own(13, "Voice 13 (slower to answer)", false, 16, 1f), Own(14, "Voice 14 (slower to answer)", false, 26, 1.2f),
            Own(15, "Robot", true, 6, 1.05f * 1.2f, robot = true),
            Own(16, "Pip (cute)", true, 1, 1.15f, pitch = 1.32f), Own(17, "Mochi (cute)", true, 3, 1.1f, pitch = 1.24f), Own(18, "Bubbles (cute)", true, 2, 1.18f, pitch = 1.4f), Own(19, "Sprout (cute)", true, 4, 1.12f, pitch = 1.45f),
            Own(20, "Peanut (cute)", true, 8, 1.15f, pitch = 1.55f), Own(21, "Beep (cute robot)", true, 1, 1.15f, robot = true, pitch = 1.28f))
        fun of(id: String?) = all.firstOrNull { it.id == id }
    }
}

/** Turns a natural voice into a robot: a fast wobble and a short metallic echo. */
class Robot(private val rate: Int) {
    private val near = FloatArray(rate * 12 / 1000); private val far = FloatArray(rate * 24 / 1000)
    private var at = 0L
    fun change(samples: FloatArray) = FloatArray(samples.size) { index ->
        val input = samples[index] * (0.35f + 0.65f * sin(2 * PI * 55 * (at % rate) / rate).toFloat())
        val a = (at % near.size).toInt(); val b = (at % far.size).toInt()
        val out = input * 0.8f + near[a] * 0.5f + far[b] * 0.3f
        near[a] = input; far[b] = input; at += 1; out
    }
}

/** Speaks with the voices inside the app. */
object Talk {
    class Sound(val samples: FloatArray, val rate: Int)
    interface Maker { fun make(text: String, own: Own): Sound; fun close() }

    private val END = Sound(FloatArray(0), 0)
    private const val IDLE_MS = 10 * 60_000L
    private val work = Executors.newSingleThreadExecutor { Thread(it, "voice") }
    private val main = Handler(Looper.getMainLooper())
    private val turn = AtomicInteger()
    private val busy = AtomicInteger()
    private var maker: Maker? = null
    private var fast = true
    private val lock = Any()
    private var track: AudioTrack? = null

    internal var load: (Context, Boolean) -> Maker = ::Engine

    val speaking get() = busy.get() != 0

    /** Said as soon as a request is heard. It's kept ready for the voice in use, so it doesn't wait for the model. */
    const val ACK = "Got it."
    private val clips = java.util.concurrent.ConcurrentHashMap<Int, Sound>()
    /** The turn of an ACK that is being heard right now. The next thing to say lets it finish. */
    @Volatile private var acking = 0

    fun quiet() { acking = 0; turn.incrementAndGet(); busy.set(0); silence() }

    private fun silence() = synchronized(lock) { try { track?.pause(); track?.flush() } catch (_: IllegalStateException) {} }

    /** Gets the voice ready while the request is still being worked on, so the answer starts sooner. */
    fun warm(context: Context, own: Own) = work.execute { try { ready(context.applicationContext, own.fast); clip(context.applicationContext, own) } catch (_: Throwable) {} finally { rest() } }

    private fun clip(context: Context, own: Own) = clips.getOrPut(own.number) { ready(context, own.fast).make(ACK, own).let { Sound(level(if (own.robot) Robot(it.rate).change(it.samples) else it.samples), it.rate) } }

    fun ack(context: Context, own: Own, failed: () -> Unit) = say(context, ACK, own, failed = failed)

    /** Stop, or a newer request, must not be followed by the backup voice. Speaker's lock is the one both of them take. */
    private fun backup(mine: Int, failed: () -> Unit) = synchronized(Speaker) { if (turn.get() == mine) failed() }

    fun say(context: Context, text: String, own: Own, done: () -> Unit = {}, began: () -> Unit = {}, failed: () -> Unit) {
        val app = context.applicationContext; val mine = turn.incrementAndGet()
        if (acking == 0) silence()
        busy.set(mine)
        work.execute {
            var heard = false
            try { if (turn.get() == mine) speak(app, text, own, mine) { if (!heard) { heard = true; began() } }; if (heard && turn.get() == mine) done() }
            catch (error: Throwable) {
                Log.w("York", "The built-in voice failed: ${error.javaClass.simpleName}")
                if (!heard) backup(mine, failed)
            } finally { if (acking == mine) acking = 0; busy.compareAndSet(mine, 0); rest() }
        }
    }

    /** Gives the memory back after a while without speech. Each use starts the wait again. */
    private val free = Runnable { work.execute { if (!speaking) { maker?.close(); maker = null } } }
    /** So one test's voice isn't still loaded in the next. */
    internal fun unload() { work.submit { maker?.close(); maker = null; clips.clear() }.get() }
    private fun rest() { main.removeCallbacks(free); main.postDelayed(free, IDLE_MS) }

    private fun ready(context: Context, wanted: Boolean): Maker {
        maker?.let { if (fast == wanted) return it }
        maker?.close(); maker = null
        return load(context, wanted).also { maker = it; fast = wanted }
    }

    private fun speak(context: Context, text: String, own: Own, mine: Int, started: () -> Unit) {
        val short = text == ACK
        val going = { turn.get() == mine || acking == mine }
        if (short) {
            val sound = clip(context, own)
            synchronized(Speaker) { if (turn.get() != mine) return; acking = mine }
            return play(LinkedBlockingQueue(listOf(sound, END)), END, going, started)
        }
        val voice = ready(context, own.fast); var robot: Robot? = null
        val sounds = LinkedBlockingQueue<Sound>(); val end = END
        var player: Thread? = null; var problem: Throwable? = null
        try {
            for (part in Words.parts(Words.say(text))) {
                if (!going() || problem != null) break
                var sound = voice.make(part, own)
                if (own.robot) { val effect = robot ?: Robot(sound.rate).also { robot = it }; sound = Sound(effect.change(sound.samples), sound.rate) }
                if (sound.samples.isEmpty()) continue
                sounds += Sound(level(sound.samples), sound.rate)
                if (player == null) player = Thread({ try { play(sounds, end, going, started) } catch (error: Throwable) { problem = error } }, "voice-out").apply { start() }
            }
        } finally { sounds += end; player?.join() }
        problem?.let { throw it }
    }

    /** Brings every voice to about the same loudness. */
    internal fun level(samples: FloatArray): FloatArray {
        var sum = 0.0; var peak = 0f
        for (one in samples) { sum += one * one; peak = maxOf(peak, abs(one)) }
        if (peak < 0.001f) return samples
        val gain = min(0.12f / sqrt(sum / samples.size).toFloat(), 0.95f / peak)
        return FloatArray(samples.size) { samples[it] * gain }
    }

    private fun play(sounds: LinkedBlockingQueue<Sound>, end: Sound, going: () -> Boolean, started: () -> Unit) {
        var next = sounds.take(); if (next === end) return
        val rate = next.rate
        val format = AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_FLOAT).setSampleRate(rate).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build()
        val size = maxOf(AudioTrack.getMinBufferSize(rate, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_FLOAT), rate / 5 * 4)
        val out = AudioTrack.Builder().setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ASSISTANT).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
            .setAudioFormat(format).setBufferSizeInBytes(size).setTransferMode(AudioTrack.MODE_STREAM).build()
        var written = 0L
        try {
            // Quiet() stops whichever track is here, so a request that ended while this was being made must not start.
            synchronized(lock) { if (!going()) return; track = out; out.play() }
            while (next !== end && going()) {
                var at = 0
                while (at < next.samples.size && going()) {
                    val done = out.write(next.samples, at, min(rate / 10, next.samples.size - at), AudioTrack.WRITE_BLOCKING)
                    if (done < 0) throw IllegalStateException("The speaker stopped.")
                    if (done == 0) Thread.sleep(5) else started()
                    at += done; written += done
                }
                next = sounds.take()
            }
            if (!going()) return
            out.stop()
            val latest = SystemClock.elapsedRealtime() + 1_500
            while (going() && out.playbackHeadPosition < written && SystemClock.elapsedRealtime() < latest) Thread.sleep(20)
        } finally { synchronized(lock) { track = null; out.release() } }
    }

    private class Engine(context: Context, private val fast: Boolean) : Maker {
        private val words: Set<String> = if (fast) emptySet() else HashSet<String>(280_000).apply {
            listOf("lexicon-us-en.txt", "lexicon-more.txt").forEach { file -> context.assets.open("voices/slow/$file").bufferedReader().forEachLine { add(it.substringBefore(' ')) } }
        }
        private val voice = OfflineTts(context.assets, OfflineTtsConfig(model = if (fast) "voices/fast".let { at ->
            OfflineTtsModelConfig(supertonic = OfflineTtsSupertonicModelConfig("$at/duration_predictor.int8.onnx", "$at/text_encoder.int8.onnx", "$at/vector_estimator.int8.onnx", "$at/vocoder.int8.onnx", "$at/tts.json", "$at/unicode_indexer.bin", "$at/voice.bin"), numThreads = 4)
        } else "voices/slow".let { at ->
            OfflineTtsModelConfig(kokoro = OfflineTtsKokoroModelConfig(model = "$at/model.int8.onnx", voices = "$at/voices.bin", tokens = "$at/tokens.txt", lexicon = "$at/lexicon-us-en.txt,$at/lexicon-more.txt"), numThreads = 4)
        }))
        override fun make(text: String, own: Own): Sound {
            val said = if (fast) text else Words.known(text, words::contains)
            val made = voice.generateWithConfig(said, GenerationConfig(speed = own.speed / own.pitch, sid = own.speaker, numSteps = 8, extra = mapOf("lang" to "en")))
            // Playing it faster raises it, and it was made slower by as much, so it keeps its pace.
            return Sound(made.samples, (made.sampleRate * own.pitch).toInt())
        }
        override fun close() = voice.release()
    }
}
