package app.york

import android.app.Notification
import android.app.Person
import android.app.RemoteInput
import app.york.Handy.Do
import java.time.ZonedDateTime
import javax.crypto.KeyGenerator
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class HandyTest {
    private val context get() = RuntimeEnvironment.getApplication()
    private val now = ZonedDateTime.parse("2027-01-04T15:00:00-05:00[America/New_York]")
    @Before fun start() { val secret = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey(); Vault.source = { secret }; Memory.start(context); Memory.erase(); Store.whileLocked = emptySet(); Notices.clear() }

    @Test fun understandsSmallJobs() {
        val expect = mapOf(
            "Set a timer for 10 minutes" to Do.Timer(600), "set a five minute timer" to Do.Timer(300), "set a timer for an hour and 20 minutes" to Do.Timer(4_800), "start a timer for one and a half hours" to Do.Timer(5_400), "set a timer for half an hour" to Do.Timer(1_800),
            "set an alarm for 7 AM" to Do.Alarm(now.plusHours(16).toInstant().toEpochMilli()), "wake me up at 6:30 am tomorrow" to Do.Alarm(now.plusHours(15).plusMinutes(30).toInstant().toEpochMilli()),
            "turn on the flashlight" to Do.Light(true), "flashlight off" to Do.Light(false), "set the volume to 40%" to Do.Volume(40), "turn the volume up to 70 percent" to Do.Volume(70),
            "how much battery do I have left" to Do.Battery, "What song is this?" to Do.Song, "cancel the timer" to Do.Cancel(false), "stop the alarm" to Do.Cancel(true), "how much time is left on my timer" to Do.Left,
            "take a note: Buy blue paint" to Do.Note("Buy blue paint"), "read my notes" to Do.Notes, "what did I miss?" to Do.Missed(null, false), "read my messages from Sam" to Do.Missed("sam", true),
            "reply to that saying I'm on my way" to Do.Reply(null, "I'm on my way"), "reply to Sam with yes" to Do.Reply("Sam", "yes"), "this is home" to Do.Home,
            "answer the phone" to null, "play Timer by Ed" to null, "I'm at work" to null, "set an alarm every weekday at 7 am" to null, "what's the weather" to null, "turn on the lights in Spotify" to null)
        expect.forEach { (said, wanted) -> assertEquals(said, wanted, Handy.find(said, now)) }
    }

    @Test fun aLockedPhoneGivesNothingPrivateAway() {
        for (safe in listOf(Do.Timer(5), Do.Battery, Do.Light(true), Do.Song)) assertTrue(Handy.may(safe, true))
        val private = listOf(Do.Notes, Do.Missed(null, true), Do.Reply(null, "yes"), Do.Note("x"), Do.Cancel(true), Do.Home)
        for (one in private) { assertFalse("$one", Handy.may(one, true)); assertTrue(Handy.may(one, false)) }
        Store.whileLocked = setOf(Lookup.Kind.NOTES, Lookup.Kind.NOTICES)
        assertTrue(Handy.may(Do.Note("x"), true)); assertTrue(Handy.may(Do.Missed(null, true), true)); assertFalse(Handy.may(Do.Notes, true)); assertFalse(Handy.may(Do.Reply(null, "x"), true))
    }

    @Test fun notesToSelfAreKeptApartFromMemory() {
        Handy.run(context, Do.Note("call the plumber"), { true }); assertEquals("call the plumber", Memory.notes.single().text)
        assertTrue(Memory.current.isEmpty()); assertFalse("plumber" in Memory.note("call the plumber", all = true))
    }

    @Test fun understandsEvents() {
        fun event(said: String) = Events.parse(said)
        event("When Sam texts, read it to me")!!.let { assertEquals(Event(Event.Kind.MESSAGE, who = "Sam"), it.event); assertEquals(Events.READ, it.ask) }
        event("whenever I get a message from my boss on WhatsApp, read it out loud")!!.let { assertEquals(Event(Event.Kind.MESSAGE, who = "my boss", app = "WhatsApp"), it.event); assertEquals(Events.READ, it.ask) }
        event("when I get a text from my boss read it to me")!!.let { assertEquals("my boss", it.event!!.who) }
        event("When I get home, remind me to call Mom")!!.let { assertEquals(Event(Event.Kind.ARRIVE, place = "home", once = true), it.event); assertEquals("Remind me to call Mom", it.ask) }
        event("remind me to buy milk when I leave work")!!.let { assertEquals(Event(Event.Kind.LEAVE, place = "work", once = true), it.event); assertEquals("Remind me to buy milk", it.ask) }
        event("every time I get to the office play some jazz")!!.let { assertEquals(Event(Event.Kind.ARRIVE, place = "work"), it.event) }
        event("when my battery is low, remind me to charge it")!!.let { assertEquals(Event.Kind.LOW, it.event!!.kind) }
        for (other in listOf("when I get home what should I cook", "when is my next meeting", "play When I Get Home", "when the Lakers play tell me the score", "text Sam when you can", "remind me to call at 5")) assertNull(other, event(other))
        val saved = event("When Sam texts, read it to me")!!.copy(id = 4); assertEquals(saved, Timed.from(org.json.JSONObject(saved.json().toString())))
        assertNull(saved.next(now)); assertEquals("When Sam messages you", saved.whenText())
    }

    private fun note(from: String?, text: String): Notification = Notification.Builder(context, "x").setSmallIcon(1)
        .setStyle(Notification.MessagingStyle(Person.Builder().setName("Me").build()).addMessage(text, System.currentTimeMillis(), from?.let { Person.Builder().setName(it).build() }))
        .addAction(Notification.Action.Builder(null, "Reply", android.app.PendingIntent.getBroadcast(context, 1, android.content.Intent("x"), android.app.PendingIntent.FLAG_IMMUTABLE)).addRemoteInput(RemoteInput.Builder("r").build()).build()).build()

    @Test fun onlyPickedAppsAreRead() {
        @Suppress("DEPRECATION") fun from(app: String, note: Notification) = android.service.notification.StatusBarNotification(app, app, 1, null, 1, 1, 0, note, android.os.Process.myUserHandle(), System.currentTimeMillis())
        Store.noticeApps = setOf("com.chat")
        assertNull(Notices.read(context, from("com.bank", note("Bank", "Balance 5"))))
        assertNull(Notices.read(context, from("com.chat", note(null, "my own reply"))))
        val notice = Notices.read(context, from("com.chat", note("Sam Lee", "Here soon")))!!
        assertEquals("Sam Lee", notice.from); assertTrue(notice.canReply); assertTrue(notice.message)
        assertFalse("482913" in Notices.read(context, from("com.chat", note("Bank", "Your verification code is 482913")))!!.text)
        assertTrue(Events.fits(Event(Event.Kind.MESSAGE, who = "Sam"), notice)); assertFalse(Events.fits(Event(Event.Kind.MESSAGE, who = "Sa"), notice))
        assertTrue(Notices.add(notice)); assertFalse(Notices.add(notice)); assertEquals(1, Notices.recent().size)
        Store.noticeApps = emptySet(); assertTrue(Notices.recent().isEmpty())
    }
}
