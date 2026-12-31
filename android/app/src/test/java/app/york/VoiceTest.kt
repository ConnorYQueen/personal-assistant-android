package app.york

import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import org.junit.After
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class VoiceTest {
    private val app get() = RuntimeEnvironment.getApplication()
    private val normal = Talk.load
    @After fun reset() { Talk.quiet(); Talk.load = normal; Store.names = emptyMap() }

    @Test fun numbersAreWrittenAsTheyAreSaid() {
        for ((text, said) in listOf(
            "Your total is $12.50." to "Your total is twelve dollars and fifty cents.",
            "It costs $1, or $1,200, or $3.5 million." to "It costs one dollar, or one thousand two hundred dollars, or three point five million dollars.",
            "At 3:45 PM on December 30th, 2026." to "At three forty five PM on December thirtieth, twenty twenty six.",
            "It's 3:00 p.m. now, not 3:05 or 8:00." to "It's three PM now, not three oh five or eight o'clock.",
            "Meet at 5pm." to "Meet at five PM.",
            "Call 555-0142 or (212) 555-0142." to "Call five five five, zero one four two or two one two, five five five, zero one four two.",
            "Battery is at 80%." to "Battery is at eighty percent.",
            "Your code is 0427." to "Your code is zero four two seven.",
            "In 1905 and 2007" to "In nineteen oh five and two thousand seven",
            "**Done** ✅ see https://example.com/a?b=1." to "Done see a link.",
            "Milk & eggs\n- bread" to "Milk and eggs. - bread",
            "It's -5° out, or 23°F." to "It's minus five degrees out, or twenty three degrees Fahrenheit.",
            "Open 9-5 on the 3-day trip" to "Open nine-five on the three-day trip",
            "21 songs, 100 texts, 1,000,000 views" to "twenty one songs, one hundred texts, one million views",
        )) assertEquals(said, Words.say(text))
    }

    @Test fun everyNumberCanBeSaid() {
        for (value in (0L..12_000L) + listOf(999_999_999L)) assertTrue(Words.number(value).matches(Regex("[a-z]+( [a-z]+)*")))
        for (odd in listOf("$", "$0.05", "%", ":", "12:", "99:99", "1,2,3", "3.", "...", "$1.234", "+", "00", "1st 2nd 3rd 112th", "123456789012345678901234567890", "$4.5.6", "(1)(2)", "\uD83D\uDE00")) assertFalse(odd, Words.say(odd).any(Char::isDigit))
    }

    @Test fun longRepliesAreCutWithoutLosingWords() {
        val text = "First one here. " + "word ".repeat(200) + "end. Is it done? Yes!"
        val parts = Words.parts(Words.say(text)); assertTrue(parts.all { it.length <= 161 })
        assertEquals(Words.say(text).replace(" ", ""), parts.joinToString("").replace(" ", ""))
        assertEquals(1, Words.parts("x".repeat(100)).size); assertEquals(emptyList<String>(), Words.parts("..."))
    }

    @Test fun unknownWordsAreSpelledFromKnownOnes() {
        val knows = setOf("ma", "ken", "our", "call", "parkers")::contains
        assertEquals("Call ma ken our", Words.known("Call Makenour", knows)); assertEquals("Parkers", Words.known("Parker's", knows))
        assertEquals("ma ken our", Words.known("Makenour", (listOf("ma", "ken", "keno", "our", "ur").toSet())::contains))
    }

    @Test fun namesAreSaidAndHeardTheOwnersWay() {
        var all = Names.with(emptyMap(), " Machenour ", "Makenour"); all = Names.with(all, "Ann", "Anne")
        assertEquals("Text from MAKENOUR's phone".lowercase(), Names.say("Text from Machenour’s phone", all).lowercase())
        assertEquals("text Machenour saying hi", Names.hear("text makenour saying hi", all))
        assertEquals("Annual Machenours", Names.say("Annual Machenours", all))
        assertEquals("Anne", Names.say("ann", all))
        assertEquals(2, Names.with(all, "machenour", "Mackenower").size)
        for (bad in listOf("" to "x", "a" to "", "Kai" to "kai", "a1" to "b", "x".repeat(41) to "b")) assertThrows(Refused::class.java) { Names.with(all, bad.first, bad.second) }
        Store.names = all; assertEquals(all, Store.names); assertEquals(emptyMap<String, String>(), Names.read("broken"))
    }

    @Test fun aTaughtSoundNeverChangesWhoOrWhat() {
        val names = mapOf("Ann" to "Anne", "Machenour" to "Makenour", "Wil" to "will"); fun find(wanted: String, vararg people: String) = Names.find(people.toList(), wanted, names) { it }
        assertEquals(listOf("Anne Lee"), find("Anne", "Ann Fox", "Anne Lee")); assertEquals(listOf("Ann Fox"), find("Anne", "Ann Fox", "Bo"))
        assertEquals(listOf("Sam Machenour"), find("Sam Makenour", "Sam Machenour", "Sam Hill")); assertEquals(emptyList<String>(), find("Makenour", "Sam Hill")); assertEquals(emptyList<String>(), find("?", "Sam Hill"))
        Store.names = names
        assertEquals(Spoken.Text("Anne", "I will be late"), Rules.understand("text Anne saying I will be late", Store.name, Store.wakeWord))
    }

    @Test fun theModelIsFreedAfterAWhile() {
        val made = CountDownLatch(1); val closed = CountDownLatch(1)
        Talk.load = { _, _ -> object : Talk.Maker { override fun make(text: String, own: Own) = Talk.Sound(FloatArray(0), 44_100).also { made.countDown() }; override fun close() = closed.countDown() } }
        Talk.say(app, "Hello.", Own.all[12]) {}; assertTrue(made.await(5, TimeUnit.SECONDS))
        val end = System.nanoTime() + 5_000_000_000; while (Talk.speaking && System.nanoTime() < end) Thread.sleep(5); Thread.sleep(100)
        val looper = org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper())
        looper.idleFor(9, TimeUnit.MINUTES); assertFalse(closed.await(200, TimeUnit.MILLISECONDS))
        looper.idleFor(2, TimeUnit.MINUTES); assertTrue(closed.await(5, TimeUnit.SECONDS))
    }

    @Test fun theVoicesHaveTheSpeedsTheOwnerChose() {
        assertEquals((1..21).toList(), Own.all.map { it.number }); assertEquals("Robot", Own.all[14].label)
        assertTrue(Own.all.drop(15).all { it.fast && it.pitch > 1.1f && "cute" in it.label }); assertTrue(Own.all.take(15).all { it.pitch == 1f })
        for (own in Own.all.take(15)) assertEquals(own.label, (if (own.fast) 1.05f else 1f) * (if (own.number in 11..13) 1f else 1.2f), own.speed, 0.001f)
    }

    @Test fun oldInternetVoicesAreReplaced() {
        Store.saveVoice("en-us-x-net", "United States voice 2 (uses the internet)"); assertEquals("own:1", Store.voice); assertEquals("Voice 1", Store.voiceLabel)
        Store.saveVoice("en-us-x-local", "United States voice 1"); assertEquals("en-us-x-local", Store.voice)
        Store.saveVoice("own:15", "Robot"); assertEquals("Robot", Store.voiceLabel)
    }

    @Test fun loudnessIsEvenAndNeverClips() {
        val loud = Talk.level(FloatArray(4_000) { if (it % 400 == 0) 1f else 0.001f }); assertTrue(loud.max() <= 0.951f)
        assertArrayEquals(FloatArray(5), Talk.level(FloatArray(5)), 0f)
        val whole = FloatArray(9_000) { kotlin.math.sin(it / 9.0).toFloat() / 2 }; val robot = Robot(44_100)
        assertArrayEquals("no click between parts", Robot(44_100).change(whole), robot.change(whole.copyOfRange(0, 3_333)) + robot.change(whole.copyOfRange(3_333, 9_000)), 0f)
    }

    @Test fun aBrokenVoiceFallsBackAndANewerRequestReplacesAnOlderOne() {
        Talk.load = { _, _ -> throw UnsatisfiedLinkError("x") }
        val failed = CountDownLatch(1); Talk.say(app, "Hello.", Own.all[0]) { failed.countDown() }
        assertTrue(failed.await(5, TimeUnit.SECONDS))
        val said = java.util.concurrent.CopyOnWriteArrayList<String>(); val first = CountDownLatch(1); val release = CountDownLatch(1); val last = CountDownLatch(1)
        Talk.load = { _, _ -> object : Talk.Maker {
            override fun make(text: String, own: Own): Talk.Sound { said += text; if (text == "One.") { first.countDown(); release.await(5, TimeUnit.SECONDS) } else last.countDown(); return Talk.Sound(FloatArray(0), 44_100) }
            override fun close() {}
        } }
        Talk.say(app, "One. Two.", Own.all[0]) {}; assertTrue(first.await(5, TimeUnit.SECONDS)); assertTrue(Talk.speaking)
        Talk.say(app, "Three.", Own.all[0]) {}; release.countDown(); assertTrue(last.await(5, TimeUnit.SECONDS))
        assertEquals(listOf("One.", "Three."), said)
    }

    /** Writes the exact words the voices are given, so they can be tried with the real voice engine. */
    @Test fun wordsForTheRealVoices() {
        val known = listOf("lexicon-us-en.txt", "lexicon-more.txt").flatMap { file -> File("src/main/assets/voices/slow/$file").readLines().map { it.substringBefore(' ') } }.toHashSet()
        val text = Words.say(Names.say("Machenour's appointment is at 3:45 PM on December 30th. Your total is $12.50, and the battery is at 80%. Sam's number is 555-0142.", mapOf("Machenour" to "Makenour")))
        File("build/voice-words.txt").writeText(text + "\n" + Words.known(text, known::contains) + "\n"); assertFalse(text.any(Char::isDigit))
    }
}
