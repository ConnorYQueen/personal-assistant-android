package app.york.speedtest

import org.junit.Assert.*
import org.junit.Test
import kotlin.math.sin

class EarsTest {
    private fun tone(level: Int) = ShortArray(320) { (sin(it * 0.3) * level).toInt().toShort() }
    private fun Ears.feed(ms: Int, level: Int, talking: Boolean = false): List<ShortArray> = (1..ms / 20).mapNotNull { hear(tone(level), talking) }

    @Test fun waitsThroughAShortPauseAndEndsAfterALongOne() {
        val ears = Ears(); assertTrue(ears.feed(1_000, 50).isEmpty())
        assertTrue(ears.feed(800, 6_000).isEmpty()); assertTrue(ears.hearing); assertTrue(ears.feed(800, 50).isEmpty()); assertTrue(ears.feed(600, 6_000).isEmpty())
        val said = ears.feed(1_200, 50); assertEquals(1, said.size); assertTrue("kept both parts", said[0].size > 16_000 * 2.8); assertFalse(ears.hearing)
    }
    @Test fun aClickOrItsOwnVoiceIsNotSpeech() {
        val ears = Ears(); ears.feed(1_000, 50); ears.feed(40, 9_000); ears.feed(500, 50); assertFalse(ears.hearing)
        ears.feed(1_000, 1_000, talking = true); assertFalse(ears.hearing); ears.feed(400, 9_000, talking = true); assertTrue("can be interrupted", ears.hearing)
    }
    @Test fun aLoudRoomIsLearnedAndSpeechStillHeard() {
        val ears = Ears(); assertTrue(ears.feed(30_000, 1_000).size <= 1); assertFalse(ears.hearing); assertTrue(ears.feed(10_000, 1_000).isEmpty())
        ears.feed(600, 9_000); assertTrue(ears.hearing); assertEquals(1, ears.feed(1_500, 1_000).size)
    }
    @Test fun neverSendsMoreThanTheModelTakes() { val ears = Ears(); assertTrue(ears.feed(30_000, 6_000).single().size <= 16_000 * 30) }
    @Test fun speaksWholeSentencesOnly() {
        assertEquals(listOf("Hi there.", "How are you?") to "I am", Ears.sentences("Hi there. How are you? I am")); assertEquals(emptyList<String>() to "It costs 4.98", Ears.sentences("It costs 4.98"))
    }
    @Test fun writesAProperSoundFile() { val wav = Ears.wav(ShortArray(160) { 1 }); assertEquals(44 + 320, wav.size); assertEquals("RIFF", String(wav, 0, 4)); assertEquals("data", String(wav, 36, 4)) }
}
