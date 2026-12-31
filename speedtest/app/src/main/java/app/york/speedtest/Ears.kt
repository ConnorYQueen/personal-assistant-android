package app.york.speedtest

import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.max
import kotlin.math.sqrt

/** Cuts a stream of 20 ms pieces of 16 kHz sound into the things someone said. Goes by loudness only. */
class Ears(private val pauseMs: Int = 1_000) {
    private val before = ArrayDeque<ShortArray>()
    private var said: ArrayList<ShortArray>? = null
    private var noise = 200.0
    private val recent = ArrayDeque<Double>()
    private var loud = 0
    private var quiet = 0

    val hearing get() = said != null

    /** Gives everything that was said once the speaker has paused, otherwise null. While the phone itself talks, only something clearly louder counts. */
    fun hear(piece: ShortArray, talking: Boolean): ShortArray? {
        val level = sqrt(piece.sumOf { it.toDouble() * it } / piece.size)
        // The quietest moment of the last three seconds is the room itself, even when the room is loud.
        if (!talking) { recent.addLast(level); if (recent.size > 150) recent.removeFirst(); if (recent.size == 150) noise = recent.min() * 1.2 }
        val needed = if (talking) max(1_200.0, noise * 6) else max(350.0, noise * 3)
        val now = said
        if (now == null) {
            before.addLast(piece); while (before.size > 20) before.removeFirst()
            if (level > needed) loud++ else loud = 0
            if (loud >= if (talking) 10 else 4) { said = ArrayList(before); before.clear(); loud = 0; quiet = 0 }
            return null
        }
        now += piece
        quiet = if (level > max(300.0, noise * 2)) 0 else quiet + 1
        // The model takes at most 30 seconds at once.
        if (quiet * 20 < pauseMs && now.size < 28 * 50) return null
        said = null; quiet = 0
        val all = ShortArray(now.sumOf { it.size }); var at = 0
        for (one in now) { one.copyInto(all, at); at += one.size }
        return all
    }

    fun forget() { said = null; before.clear(); loud = 0; quiet = 0 }

    companion object {
        fun wav(sound: ShortArray): ByteArray {
            val head = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN); val size = sound.size * 2
            head.put("RIFF".toByteArray()).putInt(36 + size).put("WAVEfmt ".toByteArray()).putInt(16).putShort(1).putShort(1).putInt(16_000).putInt(32_000).putShort(2).putShort(16).put("data".toByteArray()).putInt(size)
            val body = ByteBuffer.allocate(size).order(ByteOrder.LITTLE_ENDIAN); sound.forEach(body::putShort)
            return ByteArrayOutputStream().apply { write(head.array()); write(body.array()) }.toByteArray()
        }

        /** Splits off the sentences that are finished, so they can be spoken while the rest is still being written. */
        fun sentences(text: String): Pair<List<String>, String> {
            val end = Regex("(?<=[.!?])\\s+").findAll(text).lastOrNull() ?: return emptyList<String>() to text
            return text.substring(0, end.range.first).split(Regex("(?<=[.!?])\\s+")).filter(String::isNotBlank) to text.substring(end.range.last + 1)
        }
    }
}
