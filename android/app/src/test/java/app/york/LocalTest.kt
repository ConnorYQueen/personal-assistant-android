package app.york

import java.time.LocalDateTime
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class LocalTest {
    private val app get() = RuntimeEnvironment.getApplication()
    private val key = Vault.source
    private lateinit var service: YorkService
    private var asked = ArrayList<String>()

    @Before fun start() {
        val made = javax.crypto.KeyGenerator.getInstance("AES").apply { init(256) }.generateKey(); Vault.source = { made }
        Store.resume(); Store.direct = false; Store.remembers = true; Chat.abandon(); Chat.lines.clear(); Stats.erase(); Memory.erase(); Local.over()
        service = Robolectric.buildService(YorkService::class.java).get(); YorkService::class.java.getDeclaredMethod("onServiceConnected").apply { isAccessible = true }.invoke(service)
        Store.local = true; Local.fake = { _, text -> asked += text; "I'm glad to hear it!" }
    }
    @After fun end() { Local.fake = null; Store.local = false; Local.over(); Stats.erase(); Memory.erase(); service.onDestroy(); Vault.source = key }

    private fun say(text: String): String {
        Chat.handle(app, text); val end = System.nanoTime() + 5_000_000_000
        while (Chat.busy) { shadowOf(app.mainLooper).idle(); assertTrue("$text: ${Chat.lines.map { it.text }}", System.nanoTime() < end); Thread.sleep(5) }
        return Chat.lines.last().text
    }
    private fun fits(text: String, following: Boolean = false) = Smalltalk.fits(text, following, listOf("Mapz", "Maps", "Hinge"))

    @Test fun onlyClearSmallTalkIsForTheSmallModel() {
        listOf("Hey, how are you doing today?", "Good morning!", "Tell me a joke", "Can you tell me another joke, please?", "Thanks, you're the best", "What's your favorite color?", "Do you ever get bored?", "Are you real?", "I'm so tired", "I got the job!", "I'm kind of stressed about work", "I had a really long day today", "My boss was rude to me today", "You're funny").forEach { assertTrue(it, fits(it)) }
        listOf("What pokemon is small, blue and black?", "What's the capital of Australia?", "Did my wife text me?", "I feel sick, how much Tylenol can I take", "I feel sick", "Is ibuprofen safe with alcohol?", "What do you think about the new Batman movie?", "Do you like Pikachu, what type is he?", "You should turn on the lights",
            "I'm hungry", "I need a ride", "I want two hot dogs", "I'm feeling like hurting myself", "I don't want to be here anymore", "I had chest pains today", "I'm at Mapz", "I got a match on Hinge", "I was born in 1990", "Tell me something fun about space", "Thanks, now call mom", "How was your day and who won the game", "Text Sam I'm late", "Do you know my password", "", "Yes", "A golden retriever").forEach { assertFalse(it, fits(it)) }
        assertTrue(fits("A golden retriever", following = true)); assertTrue(fits("Yeah, it was pretty rough", following = true)); listOf("What breed is that?", "Look it up", "Really?", "Remind me about it").forEach { assertFalse(it, fits(it, following = true)) }
    }

    @Test fun factsAndJobsSaidAsAReplyGoOnline() = listOf("Capital of Australia", "Let mom know I am on my way", "Ping Sam that I am running behind", "Give dad a ring", "Snooze it").forEach { assertFalse(it, fits(it, following = true)) }

    @Test fun stopEndsIt() { Local.fake = { _, _ -> "Too late" }; Chat.handle(app, "Tell me a joke"); YorkService.stopEverything(); shadowOf(app.mainLooper).idle(); assertFalse(Chat.lines.any { it.text == "Too late" }) }

    @Test fun chatHereIsNotKeptForLearning() {
        Store.learns = true; say("I had a really long day at work"); Thread.sleep(150); assertTrue(Memory.unread().isEmpty())
        say("What pokemon is small, blue and black?"); val end = System.nanoTime() + 2_000_000_000; while (Memory.unread().isEmpty() && System.nanoTime() < end) Thread.sleep(10); assertEquals(1, Memory.unread().size)
    }

    @Test fun nothingAskedOfAnAppGoesToTheSmallModel() {
        val all = LocalTest::class.java.getResource("/asks.txt")!!.readText().lines().filter(String::isNotBlank); assertTrue(all.size > 65)
        assertEquals(emptyList<String>(), all.filter { fits(it) })
    }

    @Test fun answersThatCannotBeUsedAreNotSpoken() {
        assertEquals("Why did the scarecrow win? He was outstanding!", Smalltalk.clean("Why did the *scarecrow* win?\nHe was outstanding! \uD83D\uDE02"))
        listOf("", "  ", "pass_on", "call:pass_on{reason:fact}", "I've sent it to Sam.", "I'll set a timer for you!", "I just looked it up.", "Sure, I can text them.", "<tool>").forEach { assertNull(it, Smalltalk.clean(it)) }
        assertNotNull(Smalltalk.clean("I love that for you.")); assertTrue("It is Thursday, 9 PM" in Smalltalk.rules("Personal Assistant", "", LocalDateTime.of(2026, 12, 31, 21, 5)))
    }

    @Test fun chatIsAnsweredHereAndEverythingElseIsNot() {
        assertEquals("I'm glad to hear it!", say("I had a great day")); assertEquals(listOf("I had a great day"), asked); assertEquals(Local.LABEL, Stats.list(1).first().by); assertEquals(Stats.End.OWN, Stats.list(1).first().result)
        assertTrue("connected" in say("What pokemon is small, blue and black?")); assertEquals(1, asked.size); assertEquals(Trial.setup, Stats.list(1).first().by)
        Store.local = false; assertTrue("connected" in say("I had a great day")); assertEquals(1, asked.size)
    }

    @Test fun whatItPassesOnIsAnsweredOnline() {
        Local.fake = { _, text -> asked += text; "pass_on" }
        assertTrue("connected" in say("I love old trains")); assertEquals(1, asked.size); assertEquals(Trial.setup, Stats.list(1).single().by)
    }

    @Test fun theOnlineModelIsToldWhatWasSaid() {
        say("Tell me a joke"); say("Why was that funny?"); assertTrue(Now.note, "Tell me a joke" in Now.note && "glad to hear" in Now.note)
        say("Why was that funny?"); assertFalse(Now.note, "joke" in Now.note)
    }

    @Test fun callingItOffEndsIt() {
        Local.fake = { _, _ -> "Too late" }; Chat.handle(app, "Tell me a joke"); Chat.handle(app, "Never mind"); shadowOf(app.mainLooper).idle()
        assertFalse(Chat.lines.any { it.text == "Too late" }); assertFalse(Chat.busy); assertEquals(Stats.End.STOPPED, Stats.list(1).single().result); assertEquals("I'm glad to hear it!", run { Local.fake = { _, _ -> "I'm glad to hear it!" }; say("I had a great day") })
    }

    @Test fun sayingItWasWrongMarksIt() {
        assertEquals("the blue one", Smalltalk.correction("No, that's wrong, the blue one")); assertEquals("", Smalltalk.correction("That didn't work.")); assertEquals("I said Mapz", Smalltalk.correction("That's not what I said. I said Mapz"))
        listOf("What's wrong with my car?", "That's great", "Wrong turn, go back").forEach { assertNull(it, Smalltalk.correction(it)) }
        say("Tell me a joke"); say("That's wrong, I meant a clean one"); val one = Stats.list(1).last(); assertEquals(false, one.worked); assertEquals("I meant a clean one", one.note)
    }

    @Test fun silenceIsNeverTheAnswer() {
        // A connection that takes requests and answers them with nothing.
        val socket = object : okhttp3.WebSocket { override fun request() = okhttp3.Request.Builder().url("https://localhost").build(); override fun queueSize() = 0L; override fun send(text: String) = true; override fun send(bytes: okio.ByteString) = true; override fun close(code: Int, reason: String?) = true; override fun cancel() = Unit }
        fun field(name: String) = Link::class.java.getDeclaredField(name).apply { isAccessible = true }
        val finish = Link::class.java.declaredMethods.first { it.name == "finish" }.apply { isAccessible = true }
        for ((ok, part) in listOf(true to "nothing came back", false to "didn't work")) {
            shadowOf(app.mainLooper).idle(); field("socket").set(service.link, socket); Chat.handle(app, "What's the tallest building?")
            finish.invoke(service.link, (field("asking").get(service.link) as Map<*, *>).keys.single(), "", ok); shadowOf(app.mainLooper).idle(); assertTrue(Chat.lines.last().text, part in Chat.lines.last().text); assertFalse(Chat.busy)
        }
        field("socket").set(service.link, null)
    }

    @Test fun theFileIsNeverUsedUnchecked() { Local.fake = null; assertFalse(Local.ready); assertEquals(Local.Load.NONE, Local.load(app).first); Store.localReady = true; assertEquals("gone or the wrong size", Local.Load.NONE, Local.load(app).first); assertFalse(Store.localReady) }

    @Test fun soundsAlike() = assertEquals(Rules.sound("Life360"), Rules.sound("live 360"))
}
