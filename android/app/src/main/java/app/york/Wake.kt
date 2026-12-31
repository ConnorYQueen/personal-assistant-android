package app.york

import android.content.Context
import org.json.JSONObject
import org.vosk.Model
import org.vosk.Recognizer
import java.io.File
import kotlin.math.abs

/** Listens for one phrase, entirely on the phone. Nothing it hears is kept or sent anywhere. */
class Wake(model: Model, word: String) : AutoCloseable {
    private val phrase = "hey ${word.lowercase()}"
    private val recognizer = Recognizer(model, RATE.toFloat(), grammar(word))
    private val gate = Gate()
    private var held = 0

    /** Give it CHUNK samples at a time. True once the phrase is heard. */
    fun hears(sound: ShortArray, count: Int): Boolean {
        val hear = gate.pass(sound.copyOf(count))
        for (piece in hear) {
            val sure = recognizer.acceptWaveForm(piece, piece.size)
            val said = if (sure) JSONObject(recognizer.result).optString("text") else JSONObject(recognizer.partialResult).optString("partial")
            // The engine often guesses the phrase for a moment and then corrects itself, so the guess has to last.
            held = if (" $phrase " in " $said ") held + 1 else 0
            if (held >= STEADY || (sure && held > 0)) { restart(); return true }
        }
        if (gate.justClosed) { held = 0; recognizer.reset() }
        return false
    }

    fun restart() { held = 0; recognizer.reset(); gate.restart() }
    override fun close() = recognizer.close()

    /** Skips silence to save battery, but keeps the half second before a sound so the start of the phrase isn't lost. */
    class Gate {
        private var floor = 0f; private var open = 0
        private val before = ArrayDeque<ShortArray>()
        var justClosed = false; private set

        fun pass(sound: ShortArray): List<ShortArray> {
            justClosed = false
            val level = if (sound.isEmpty()) 0f else sound.sumOf { abs(it.toInt()) }.toFloat() / sound.size
            floor = if (floor == 0f || level < floor) level else floor + (level - floor) * 0.02f
            if (level > floor * 1.6f + 12f) {
                val wasShut = open == 0
                open = HOLD
                return if (wasShut) (before + sound).also { before.clear() } else listOf(sound)
            }
            if (open > 0) { open -= 1; justClosed = open == 0; return listOf(sound) }
            before.addLast(sound); if (before.size > 5) before.removeFirst()
            return emptyList()
        }

        fun restart() { open = 0; before.clear() }
        private companion object { const val HOLD = 12 }
    }

    companion object {
        const val RATE = 16_000
        const val CHUNK = 1_600
        private const val STEADY = 4
        /** Suggestions that tested well. Any other name works too if the speech model knows its words. */
        val WORDS = listOf("York", "Jarvis", "Nova", "Friday", "Computer", "Max")

        /** Similar phrases are listed so that the engine has something better to match them to than the wake phrase. */
        fun grammar(word: String): String {
            val it = word.lowercase()
            val alike = if (it == "york") listOf("new york", "okay york", "they work", "hard worker", "pork", "work", "hey your", "your", "hey you're", "you're", "hey yours") else listOf("okay $it", "the $it")
            val phrase = "hey $it"
            return (listOf(phrase, it, "hey", "hey you", "hey mark", "hey there", "hey what", "the", "[unk]") + alike).distinct().filter { other -> other == phrase || !other.startsWith("$phrase ") }.joinToString(",", "[", "]") { "\"$it\"" }
        }

        /** The part of a name that can be listened for, or null if there's nothing usable in it. */
        fun spoken(name: String): String? = java.text.Normalizer.normalize(name, java.text.Normalizer.Form.NFD).replace(Regex("\\p{M}+"), "")
            .replace(Regex("[^A-Za-z' ]+"), " ").trim().split(Regex("\\s+")).filter { it.any(Char::isLetter) }
            .takeIf { it.size in 1..3 && it.sumOf(String::length) >= 2 && !name.any(Char::isDigit) }?.joinToString(" ")

        /** The speech model can only listen for words in its own vocabulary. */
        fun knows(model: Model, word: String): Boolean {
            val find = com.sun.jna.NativeLibrary.getInstance("vosk").getFunction("vosk_model_find_word")
            return word.lowercase().split(' ').all { find.invokeInt(arrayOf(model.pointer, it)) >= 0 }
        }

        /** Answers on the main thread with the phrase to listen for, or null if it can't be heard. */
        fun check(context: Context, name: String, answer: (String?) -> Unit) {
            val app = context.applicationContext; val main = android.os.Handler(android.os.Looper.getMainLooper())
            kotlin.concurrent.thread(name = "wake-check") {
                val word = try { spoken(name)?.takeIf { word -> model(app).use { knows(it, word) } } } catch (_: Throwable) { null }
                main.post { answer(word) }
            }
        }

        /** Android can't open the model from inside the app package, so it's copied out once per app version. */
        @Synchronized fun model(context: Context): Model {
            val version = context.packageManager.getPackageInfo(context.packageName, 0).longVersionCode.toString()
            val folder = File(context.noBackupFilesDir, "hearing"); val done = File(folder, "version")
            if (!done.exists() || done.readText() != version) { folder.deleteRecursively(); copy(context, "hearing", folder); done.writeText(version) }
            return Model(folder.path)
        }

        private fun copy(context: Context, from: String, to: File) {
            val inside = context.assets.list(from).orEmpty()
            if (inside.isEmpty()) context.assets.open(from).use { input -> to.outputStream().use { input.copyTo(it) } }
            else { to.mkdirs(); inside.forEach { copy(context, "$from/$it", File(to, it)) } }
        }
    }
}
