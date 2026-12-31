package app.york

import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.vosk.Model
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** Runs the real listener on synthetic voices. It needs clips and the desktop engine, which are only on the build machine. */
class WakeTest {
    private val clips = File(System.getProperty("user.home"), "android-tools/vosk/clips")

    @Test fun hearsEveryWakePhraseAndIgnoresOrdinaryTalk() {
        assumeTrue(clips.isDirectory)
        val sounds = clips.listFiles { it -> it.extension == "pcm" }!!.sorted().associate { it.name to ByteBuffer.wrap(it.readBytes()).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer().let { buffer -> ShortArray(buffer.remaining()).also(buffer::get) } }
        val report = StringBuilder()
        var least = 1f; var fooled = 0
        Model("src/main/assets/hearing").use { model -> (Wake.WORDS + listOf("Luna", "Sam", "Personal Assistant")).forEach { word -> Wake(model, word).use { wake ->
            fun heard(sound: ShortArray): Boolean { wake.restart(); return sound.toList().chunked(Wake.CHUNK).any { wake.hears(it.toShortArray(), it.size) } }
            val yes = sounds.filterKeys { it.startsWith("yes_${word}_") }.values.count(::heard); val all = sounds.keys.count { it.startsWith("yes_${word}_") }
            val no = sounds.filterKeys { it.startsWith("no_") }.filterValues(::heard).keys
            report.append("$word heard $yes/$all missed ${sounds.filterKeys { it.startsWith("yes_${word}_") }.filterValues { !heard(it) }.keys}, fooled by ${no.size}/${sounds.keys.count { it.startsWith("no_") }} $no\n")
            least = minOf(least, yes / all.toFloat()); fooled += no.size
        } } }
        File("build/wake.txt").writeText(report.toString())
        assertTrue(report.toString(), least >= 0.85f && fooled <= 1)
    }

    @Test fun namesAreCheckedAgainstTheVocabulary() {
        assumeTrue(clips.isDirectory)
        Model("src/main/assets/hearing").use { model ->
            listOf("Luna", "Personal Assistant", "Zoe", "Max").forEach { assertTrue(it, Wake.knows(model, Wake.spoken(it)!!)) }
            listOf("Zyxxq", "Luna Zyxxq").forEach { assertFalse(it, Wake.knows(model, Wake.spoken(it)!!)) }
        }
        assertEquals("Zoe", Wake.spoken(" Zoë! "))
        listOf("", "42", "R2D2", "J", "🤖", "one two three four").forEach { assertNull(it, Wake.spoken(it)) }
        assertTrue("\"hey you\"" in Wake.grammar("You"))
    }

    @Test fun silenceIsSkippedButTheStartOfSpeechIsKept() {
        val gate = Wake.Gate(); fun sound(level: Int) = ShortArray(Wake.CHUNK) { if (it % 2 == 0) level.toShort() else (-level).toShort() }
        gate.pass(sound(40))
        val quiet = (1..30).sumOf { gate.pass(sound(40)).size }
        assertEquals(0, quiet)
        assertEquals(6, gate.pass(sound(900)).size)
        assertTrue((1..11).all { gate.pass(sound(40)).size == 1 && !gate.justClosed })
        gate.pass(sound(40)); assertTrue(gate.justClosed)
        assertEquals(0, gate.pass(sound(40)).size)
    }

    @Test fun repeatedWakePhraseIsDropped() {
        assertEquals("play Redbone", Rules.withoutWake("Hey York, play Redbone", "York"))
        assertEquals("play Redbone", Rules.withoutWake("york play Redbone", "York"))
        assertEquals("play New York by Sinatra", Rules.withoutWake("play New York by Sinatra", "York"))
        assertEquals("Hey York", Rules.withoutWake("Hey York", "York"))
    }
}
