package app.york

import android.media.AudioManager
import java.util.concurrent.CopyOnWriteArrayList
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
class ConversationTest {
    /** Shared, because the voice stays loaded from one test to the next. */
    private companion object { val said = CopyOnWriteArrayList<String>() }
    private val app get() = RuntimeEnvironment.getApplication()
    private val normal = Talk.load
    private lateinit var service: YorkService

    @Before fun start() {
        Store.resume(); Store.direct = false; Chat.lines.clear(); Talk.quiet(); Talk.unload(); said.clear()
        Talk.load = { _, _ -> object : Talk.Maker { override fun make(text: String, own: Own): Talk.Sound { said += text; return Talk.Sound(FloatArray(0), 44_100) }; override fun close() {} } }
        service = Robolectric.buildService(YorkService::class.java).get()
        YorkService::class.java.getDeclaredMethod("onServiceConnected").apply { isAccessible = true }.invoke(service)
    }
    @After fun end() { Talk.quiet(); Talk.unload(); Talk.load = normal; service.onDestroy(); Store.resume() }

    private fun until(what: String, check: () -> Boolean) {
        val end = System.nanoTime() + 5_000_000_000
        while (!check()) { shadowOf(app.mainLooper).idle(); if (System.nanoTime() > end) fail("$what: ${Chat.lines.map { it.text }} said $said"); Thread.sleep(10) }
    }

    @Test fun plainSongsSkipTheModel() {
        listOf("play Redbone", "And play Redbone", "can you play Redbone.", "No, play Redbone instead", "play the song Redbone").forEach { assertEquals(it, Spoken.Play("Redbone", null), Rules.plainSong(it)) }
        assertEquals(Spoken.Play("Please Please Please", null), Rules.plainSong("play Please Please Please"))
        listOf("play again", "play something relaxing", "play my workout playlist", "play the latest episode of The Daily", "play Redbone on YouTube", "play jazz radio", "play Redbone and then turn it up", "what's playing", "display Redbone").forEach { assertNull(it, Rules.plainSong(it)) }
    }

    @Test fun startingWordsDontHideACommandOrChangeAnythingElse() {
        assertEquals(Spoken.Play("Redbone", "Childish Gambino"), Rules.understand("And play Redbone by Childish Gambino"))
        assertEquals(Spoken.Music("pause"), Rules.understand("okay pause the music")); assertEquals(Spoken.Stop, Rules.understand("no, stop"))
        assertEquals(Spoken.Text("Sam", "no, please wait"), Rules.understand("can you text Sam saying no, please wait"))
        assertEquals(Spoken.Ask("No Scrubs by TLC"), Rules.understand("No Scrubs by TLC"))
        assertEquals(Spoken.Ask("okay next week I travel"), Rules.understand("okay next week I travel"))
    }

    @Test fun knowsWhenAnAnswerWantsAReply() {
        listOf("I don't know, but I can check your accounts to find out.", "Which one?", "Found two. Want me to open the first?", "Let me know if that works.").forEach { assertTrue(it, Rules.wantsReply(it)) }
        listOf("Redbone by Childish Gambino is playing.", "It's 72 degrees and sunny.", "Done.").forEach { assertFalse(it, Rules.wantsReply(it)) }
        assertTrue(Rules.closes("No, thanks!")); assertFalse(Rules.closes("yes")); assertFalse(Rules.closes("no, the other one"))
        assertTrue(Rules.callsOff("Never mind.")); assertTrue(Rules.callsOff("actually cancel that")); listOf("Okay cancel that", "um, never mind", "please cancel", "no wait cancel that", "cancel that please").forEach { assertTrue(it, Rules.callsOff(it)) }; assertFalse(Rules.callsOff("cancel my dentist appointment"))
    }

    @Test fun confirmsFirstAndStaysQuietAfterAMusicButton() {
        Chat.handle(app, "skip this song", aloud = true)
        until("done") { Chat.lines.last().text == "Done." }
        until("voice") { !Talk.speaking }
        assertTrue(said.toString(), said.all { it == Talk.ACK })
    }

    @Test fun offersTheGamesAndThenOpensTheBoard() {
        val shadow = shadowOf(app as android.app.Application); while (shadow.nextStartedActivity != null) Unit
        Chat.handle(app, "I want to play a game"); assertEquals(PickActivity::class.java.name, shadow.nextStartedActivity.component!!.className)
        assertTrue(Chat.lines.last().text, "You pick: chess, checkers, tic-tac-toe or four in a row" in Chat.lines.last().text)
        Chat.handle(app, "let's do chess"); val board = shadow.nextStartedActivity; assertEquals(GameActivity::class.java.name, board.component!!.className); assertEquals("CHESS", board.getStringExtra("kind"))
        // The agent on the VPS opens the same ones.
        fun ask(game: String?) = Actions(service).run("game.open", org.json.JSONObject().apply { game?.let { put("game", it) } }, { true }).also { shadowOf(app.mainLooper).idle() }
        ask("checkers"); assertEquals("CHECKERS", shadow.nextStartedActivity.getStringExtra("kind")); ask(null); assertEquals(PickActivity::class.java.name, shadow.nextStartedActivity.component!!.className)
        lock(true); try { ask("chess"); fail() } catch (_: Refused) {} finally { lock(false) }; assertNull(shadow.nextStartedActivity)
    }

    @Test fun saysGotItOnceNotEveryTime() {
        Chat::class.java.getDeclaredField("talked").apply { isAccessible = true; setLong(Chat, 0) }
        fun wait(ms: Long) = shadowOf(app.mainLooper).idleFor(java.time.Duration.ofMillis(ms))
        lock(true); Store.whileLocked = setOf(Lookup.Kind.SEARCH); var open = false
        Web.fake = { while (!open) Thread.sleep(5); org.json.JSONObject().put("cards", org.json.JSONArray(listOf("Alexander Graham Bell invented the telephone in 1876."))) }
        try {
            Chat.handle(app, "who invented the telephone"); wait(1_000); assertTrue(said.isEmpty()); wait(1_000); until("got it") { said.contains(Talk.ACK) }
            open = true; until("answer") { "Bell" in Chat.lines.last().text }; until("quiet") { !Talk.speaking }; said.clear(); open = false
            Chat.handle(app, "who invented the light bulb"); wait(5_000); Thread.sleep(100); assertTrue(said.toString(), said.isEmpty())
            open = true; until("second answer") { "Bell" in Chat.lines.last().text }; wait(20_000); Thread.sleep(100); assertFalse(said.toString(), said.any { it == Talk.ACK || "Still" in it })
        } finally { open = true; Web.fake = null; lock(false); Store.whileLocked = emptySet() }
    }

    @Test fun cancellingEndsTheRequestButNotTheAssistant() {
        val live = Store.untilDropped(); val timed = Store.untilStopped(); assertTrue(live())
        Chat.handle(app, "never mind"); assertFalse(live()); assertTrue(timed()); assertFalse(Store.paused); assertEquals("Nothing is running right now.", Chat.lines.last().text)
        assertTrue(Store.untilStopped()())
    }

    @Test fun theQuickWordFinishesBeforeTheAnswer() {
        Talk.quiet(); Talk.warm(app, Own.all[3])
        Talk.ack(app, Own.all[3]) {}; Talk.say(app, "Here you go.", Own.all[3]) {}
        until("answer") { "Here you go." in said }
    }

    @Test fun musicIsNotMistakenForItsOwnVoice() {
        val audio = shadowOf(app.getSystemService(AudioManager::class.java))
        audio.setIsMusicActive(true); assertTrue(Music.playing(app)); assertTrue(Music.on(app))
        audio.setIsMusicActive(false); assertFalse(Music.playing(app)); Music.hold(app, true); assertFalse(Music.on(app))
        audio.setIsMusicActive(true); Music.hold(app, true); audio.setIsMusicActive(false); assertTrue(Music.on(app)); Music.release(app); assertFalse(Music.on(app))
    }

    private fun lock(on: Boolean) = shadowOf(app.getSystemService(android.app.KeyguardManager::class.java)).run { setIsDeviceLocked(on); setKeyguardLocked(on) }

    @Test fun aLockedPhoneAnswersOnlyWhatTheOwnerChose() {
        lock(true)
        try {
            Store.whileLocked = emptySet()
            Chat.handle(app, "what's on my calendar today"); assertEquals(Lookup.LOCKED, Chat.lines.last().text)
            Store.whileLocked = setOf(Lookup.Kind.WEATHER)
            Chat.handle(app, "what's on my calendar today"); assertEquals(Lookup.LOCKED, Chat.lines.last().text)
            Chat.handle(app, "read my latest email"); assertEquals(Lookup.LOCKED, Chat.lines.last().text)
            Chat.handle(app, "text Sam saying hi"); assertEquals(Lookup.LOCKED, Chat.lines.last().text)
            Store.place = null
            Chat.handle(app, "will it rain tomorrow"); until("weather") { "choose a place" in Chat.lines.last().text }
            Store.whileLocked = Lookup.Kind.entries.toSet()
            Chat.handle(app, "check my bank account"); assertEquals(Lookup.LOCKED, Chat.lines.last().text)
            Web.fake = { org.json.JSONObject().put("cards", org.json.JSONArray(listOf("Alexander Graham Bell invented the telephone in 1876."))) }
            Chat.handle(app, "who invented the telephone"); until("search") { "Alexander Graham Bell" in Chat.lines.last().text }
        } finally { Web.fake = null; lock(false); Store.whileLocked = emptySet() }
    }

    @Test fun answersEverydayQuestionsItself() {
        fun what(said: String) = Quick.find(said)?.what.also { Quick.forget() }
        mapOf("What time is it?" to Quick.What.TIME, "can you tell me what time it is" to Quick.What.TIME, "what's today's date" to Quick.What.DATE, "what day is it" to Quick.What.DATE, "Who is calling?" to Quick.What.CALLER, "who is calling it" to Quick.What.CALLER, "who just called me" to Quick.What.CALLER, "who called the meeting" to null, "what city am I in" to Quick.What.WHERE,
            "What's the weather like outside" to Quick.What.WEATHER, "how's the weather in New York this weekend" to Quick.What.WEATHER, "is it going to rain tomorrow" to Quick.What.WEATHER, "do I need an umbrella today" to Quick.What.WEATHER,
            "what's on my calendar tomorrow" to Quick.What.CALENDAR, "do I have any meetings on Friday" to Quick.What.CALENDAR,
            // These need more than the phone knows.
            "what time is it in Tokyo" to null, "what time is the game" to null, "what's the weather and text it to Sam" to null, "what's the temperature of the sun" to null, "how hot is it in the oven" to null, "is it hot in here" to null, "what's the temperature in celsius" to null, "will it rain in two hours" to null, "is it cold in July" to null, "forecast for Boston tomorrow" to Quick.What.WEATHER, "what about tomorrow" to null, "do I have any new emails" to null)
            .forEach { (said, kind) -> assertEquals(said, kind, what(said)) }
        assertEquals("new york", Quick.place("how's the weather in New York this weekend")); assertNull(Quick.place("what's the weather today")); assertNull(Quick.place("will it rain in the morning")); assertEquals("boston", Quick.place("the forecast for Boston")); assertNull(Quick.place("forecast for tomorrow"))
        assertEquals("Tokyo, JP", Lookup.named("tokyo japan") { if (it == "tokyo") listOf(Lookup.Place("Tokyo, JP", 1.0, 1.0, "Japan")) else emptyList() }.name)
        Quick.find("what's the weather"); assertEquals("whats the weather tomorrow", Quick.find("what about tomorrow")!!.text); assertEquals("miami", Quick.place(Quick.find("and how about in Miami")!!.text)); Quick.forget()
        val now = java.time.ZonedDateTime.of(2026, 12, 31, 20, 5, 0, 0, java.time.ZoneId.of("America/New_York"))
        assertEquals("It's 8:05 PM.", Quick.answer(app, Quick.Found(Quick.What.TIME, ""), now)); assertEquals("It's Thursday, December 31, 2026.", Quick.answer(app, Quick.Found(Quick.What.DATE, ""), now))
        assertEquals("Miami, Florida, US", Lookup.named("miami florida") { if (it == "miami") listOf(Lookup.Place("Miami, Oklahoma, US", 1.0, 1.0), Lookup.Place("Miami, Florida, US", 2.0, 2.0)) else emptyList() }.name)
    }

    @Test fun aLockedPhoneTellsTheTimeButNotWhereYouAre() {
        lock(true)
        try {
            Store.whileLocked = Lookup.Kind.entries.toSet()
            Chat.handle(app, "who called me"); assertEquals(Lookup.LOCKED, Chat.lines.last().text)
            // Being allowed to use the location isn't agreeing to tell people near a locked phone.
            shadowOf(app as android.app.Application).grantPermissions(Here.PERMISSION); Store.place = null; Store.lockedHere = false; Store.found(Lookup.Place("Boston, Massachusetts, US", 42.36, -71.06))
            Chat.handle(app, "what's the weather"); until("no city") { "choose a place" in Chat.lines.last().text }
            Chat.handle(app, "where am I"); assertEquals(Lookup.LOCKED, Chat.lines.last().text)
            Chat.handle(app, "what time is it"); until("time") { Chat.lines.last().text.startsWith("It's ") }
        } finally { lock(false); shadowOf(app as android.app.Application).denyPermissions(Here.PERMISSION); Store.found(null); Store.whileLocked = emptySet() }
    }

    @Test fun knowsTheCityOnlyWhenAllowed() {
        assertNull(Here.place(app)); assertTrue(Here.tell(app).getString("location").startsWith("Not allowed")); assertFalse(Here.tell(app).has("latitude"))
        shadowOf(app as android.app.Application).grantPermissions(Here.PERMISSION)
        try {
            Store.found(Lookup.Place("Boston, Massachusetts, US", 42.36, -71.06)); assertEquals("Boston, Massachusetts, US", Here.tell(app).getString("city"))
            assertEquals("You're in or near Boston, Massachusetts.", Quick.answer(app, Quick.Found(Quick.What.WHERE, ""))); assertEquals(42.36, Here.rough(42.358431), 0.0)
        } finally { shadowOf(app as android.app.Application).denyPermissions(Here.PERMISSION); Store.found(null) }
    }

    @Test fun saysWhoIsCalling() {
        val receiver = Calls.Receiver(); fun state(name: String, number: String? = null) = receiver.onReceive(app, android.content.Intent("android.intent.action.PHONE_STATE").putExtra("state", name).apply { number?.let { putExtra("incoming_number", it) } })
        state("RINGING"); assertEquals("", Calls.number); state("RINGING", "+13055550142"); state("RINGING"); assertEquals("+13055550142", Calls.number)
        val unknown = Calls.Caller("+13055550142", null, 0, ringing = true)
        val unsure = Calls.Caller("+13055550142", null, 0, ringing = true, checked = false); assertFalse("not one of" in Calls.say(unsure)); assertNull(Calls.question(unsure))
        assertTrue(Calls.say(unknown).startsWith("It's not one of your contacts. The number is ")); assertEquals("It's Sam.", Calls.say(Calls.Caller("1", "Sam", 0, ringing = true))); assertEquals("They're hiding their number.", Calls.say(Calls.Caller("", null, 0, ringing = true)))
        assertTrue("555" in Calls.question(unknown)!!); assertNull(Calls.question(Calls.Caller("+13055550142", "Sam", 0))); assertNull(Calls.question(Calls.Caller("", null, 0))); assertNull(Calls.question(Calls.Caller("72000", null, 0)))
        assertTrue(Quick.may(app, Quick.What.CALLER, true)); state("OFFHOOK"); assertNotNull(Calls.number); state("IDLE"); assertNull(Calls.number); assertFalse(Quick.may(app, Quick.What.CALLER, true))
        Chat.handle(app, "who is calling?"); until("permission") { "under Alerts" in Chat.lines.last().text }
        assertEquals("A B is open.", Now.clean("A]\nB is open."))
    }

    @Test fun sortsLockedQuestions() {
        mapOf("what's on my calendar tomorrow" to Lookup.Kind.CALENDAR, "do I have any meetings Friday" to Lookup.Kind.CALENDAR, "what's the weather like" to Lookup.Kind.WEATHER, "do I need an umbrella" to Lookup.Kind.WEATHER,
            "tell me about the events of World War 2" to Lookup.Kind.SEARCH, "how tall is Mount Everest" to Lookup.Kind.SEARCH, "tell me who won the game last night" to Lookup.Kind.SEARCH, "read my texts" to null, "what's my bank balance" to null, "add lunch to my calendar" to null, "open Amazon" to null, "please send an email" to null)
            .forEach { (said, kind) -> assertEquals(said, kind, Lookup.kind(said)) }
    }

    @Test fun readsDaysAndSaysTheCalendar() {
        val zone = java.time.ZoneId.of("America/New_York"); val today = java.time.LocalDate.of(2026, 12, 31)
        assertEquals(java.time.LocalDate.of(2027, 1, 4), Lookup.days("what's on Monday", today).from); assertEquals(7, Lookup.days("my week", today).count)
        val at = today.atTime(15, 30).atZone(zone).toInstant().toEpochMilli(); val days = Lookup.days("today", today)
        assertEquals("You have 1 event today: 3:30 PM, Dentist.", Lookup.say(listOf(Lookup.Event("Dentist", "", at, at + 1, false)), days, zone))
        assertEquals("Nothing on your calendar today.", Lookup.say(emptyList(), days, zone))
    }

    @Test fun saysTheForecast() {
        val answer = org.json.JSONObject("""{"current":{"time":"2026-12-31T09:00","temperature_2m":34.5,"weather_code":0},"daily":{"time":["2026-12-31","2027-01-01"],"weather_code":[73,3],"temperature_2m_max":[44.7,42.8],"temperature_2m_min":[30.1,29.6],"precipitation_probability_max":[60,5]}}""")
        val today = java.time.LocalDate.of(2026, 12, 31)
        assertEquals("It's 35 degrees and clear in Boston. Today: snow, high 45, low 30, 60 percent chance of rain or snow.", Lookup.forecast(answer, Lookup.days("weather", today), "Boston"))
        assertEquals("In Boston tomorrow: cloudy, high 43, low 30.", Lookup.forecast(answer, Lookup.days("weather tomorrow", today), "Boston"))
    }
}
