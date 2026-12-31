package app.york

import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime
import javax.crypto.KeyGenerator
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

@RunWith(RobolectricTestRunner::class)
class HeadsUpTest {
    private val context get() = RuntimeEnvironment.getApplication()
    private val today = LocalDate.of(2026, 12, 30) // a Wednesday
    private fun notice(from: String, text: String, app: String = "Messages") = Notice("k", app, "x", from, text, 1_000L, false, true)

    @Before fun start() {
        val key = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey(); Vault.source = { key }
        Store.start(context); HeadsUp.start(context)
    }

    @Test fun asksAgainBeforeSearchingBing() {
        Store.headsUps = HeadsUp.Kind.entries.map { it.name }.toSet(); Store.whileLocked = Lookup.Kind.entries.toSet(); Store.askAgain()
        assertFalse(HeadsUp.on(HeadsUp.Kind.CALLER)); assertEquals(HeadsUp.Kind.entries.size - 1, Store.headsUps.size); assertEquals(Lookup.Kind.entries.toSet() - Lookup.Kind.SEARCH, Store.whileLocked)
        HeadsUp.set(context, HeadsUp.Kind.CALLER, true); Store.whileLocked += Lookup.Kind.SEARCH; Store.askAgain(); assertTrue(HeadsUp.on(HeadsUp.Kind.CALLER)); assertTrue(Lookup.Kind.SEARCH in Store.whileLocked)
    }

    @Test fun scams() {
        for ((from, text) in listOf(
            "+1 (555) 201-3344" to "USPS: your package is on hold due to an incomplete address. Update here: usps-redelivery.top/x",
            "+63 917 555 0100" to "E-ZPass: you have an unpaid toll of $6.99. Pay now https://ezpass-pay.vip",
            "88811" to "Your bank account has been locked. Verify at secure-bank.info/login",
            "+15552013344" to "Hi mom, I dropped my phone, this is my new number",
            "+15552013344" to "Please buy two Apple gift cards for the office",
            "help@secure.example.com" to "Can you text me the 6 digit code you just got?",
        )) assertNotNull(text, HeadsUp.scam(from, text))
        for ((from, text) in listOf(
            "Mom" to "Can you send me the gate code?", "Dana" to "Your package is on hold, https://ups.com/track",
            "+15552013344" to "Hey, it's Sam from the gym. Are we still on for 6?", "262966" to "Your Amazon package was delivered.",
            "+15552013344" to "Your table for 4 is confirmed for 7pm. Details: resy.com/r/12",
        )) assertNull(text, HeadsUp.scam(from, text))
    }

    @Test fun packagesAndBills() {
        HeadsUp.item(notice("Amazon", "Your package is out for delivery", "Amazon"), today)!!.let { assertFalse(it.bill); assertEquals("out for delivery", it.state); assertEquals(today, it.due) }
        HeadsUp.item(notice("UPS", "Your package will be delivered Friday", "UPS"), today)!!.let { assertEquals("on its way", it.state); assertEquals(LocalDate.of(2027, 1, 1), it.due) }
        assertEquals("delivered", HeadsUp.item(notice("Amazon", "Delivered: your package is at the front door", "Amazon"), today)!!.state)
        HeadsUp.item(notice("City Power", "Your bill of $84.20 is due Jan 5", "Gmail"), today)!!.let { assertTrue(it.bill); assertEquals("$84.20", it.amount); assertEquals(LocalDate.of(2027, 1, 5), it.due) }
        assertNull(HeadsUp.item(notice("City Power", "Thank you for your payment, nothing is due until Feb 5"), today))
        assertNull(HeadsUp.item(notice("DoorDash", "Your order is on the way, your driver is Lee"), today))
        assertNull(HeadsUp.item(notice("Sam", "want to get lunch tomorrow?"), today))
    }

    @Test fun keptAndTold() {
        val now = 1_000L
        HeadsUp.keep(HeadsUp.Item(true, "City Power", "", today.plusDays(1), "$84.20", now))
        HeadsUp.keep(HeadsUp.Item(false, "Amazon", "on its way", today.plusDays(2), "", now))
        HeadsUp.keep(HeadsUp.Item(false, "Amazon", "out for delivery", today, "", now))
        HeadsUp.start(context) // read back from the encrypted file
        assertEquals("Amazon: out for delivery, expected today. City Power, $84.20, is due tomorrow.", HeadsUp.tracked(today, now))
        assertEquals("City Power, $84.20, is due tomorrow.", HeadsUp.tracked(today, now, packages = false))
        assertNull(HeadsUp.tracked(today.plusDays(30), now + 40L * 86_400_000))
        val saved = java.io.File(context.filesDir, "headsup").readText(); assertFalse("City Power" in saved)
        HeadsUp.set(context, HeadsUp.Kind.TRACK, false); assertEquals(0, HeadsUp.count)
    }

    @Test fun habits() {
        val zone = ZoneId.of("America/New_York"); val now = ZonedDateTime.of(today, LocalTime.of(8, 10), zone)
        fun on(back: Long, hour: Int, minute: Int) = now.minusDays(back).withHour(hour).withMinute(minute).toInstant().toEpochMilli() to "Play my news podcast."
        val steady = listOf(on(6, 8, 0), on(5, 8, 20), on(2, 8, 5), on(1, 8, 15), on(0, 8, 10))
        HeadsUp.habit(steady, "play my news podcast", now)!!.let { assertEquals(LocalTime.of(8, 10), it.time); assertEquals("Play my news podcast", it.ask); assertEquals(5, it.days.size) }
        assertNull(HeadsUp.habit(steady.take(2) + on(0, 8, 10), "play my news podcast", now))
        assertNull(HeadsUp.habit(steady + on(1, 20, 0).let { on(3, 20, 0) }, "play my news podcast", now))
        assertNull(HeadsUp.habit(List(6) { on(0, 8, it) }, "play my news podcast", now))
    }

    @Test fun leaving() {
        assertTrue(HeadsUp.real("210 Main St, Tampa")); assertFalse(HeadsUp.real("https://zoom.us/j/1")); assertFalse(HeadsUp.real("Conference room B")); assertFalse(HeadsUp.real(""))
        assertEquals(0, HeadsUp.minutes(0.5)); assertNull(HeadsUp.minutes(900.0)); assertTrue(HeadsUp.minutes(10.0)!! in 20..40)
    }

    @Test fun asking() {
        for (said in listOf("What's my morning rundown?", "Good morning", "Give me my daily briefing", "How does my day look")) assertEquals(said, Quick.What.RUNDOWN, Quick.find(said)?.what)
        for (said in listOf("Where's my package?", "Any packages coming today")) assertEquals(said, Quick.What.PACKAGES, Quick.find(said)?.what)
        for (said in listOf("What bills are due this week?", "Any bills due soon")) assertEquals(said, Quick.What.BILLS, Quick.find(said)?.what)
        for (said in listOf("Explain this screen", "Hey, can you summarize this article?", "What does this mean", "What's on my screen?")) assertEquals(said, false, Explain.find(said))
        for (said in listOf("Is this a scam?", "Is this email legit", "Does this look like a scam", "Is this link safe to open")) assertEquals(said, true, Explain.find(said))
        for (said in listOf("Explain quantum physics", "Summarize the news", "Pay my electric bill", "Is this seat taken")) { assertNull(said, Explain.find(said)); assertNull(said, Quick.find(said)) }
    }

    @Test fun characterInAppsIsOptional() { assertTrue(Store.buddyInApps); Store.buddyInApps = false; assertFalse(Store.buddyInApps); assertTrue(Store.buddy) }

    // ---- Found in review

    @Test fun messagesToSendNowAreNotArrivalTasks() {
        for (said in listOf("Text mom that I'll call her when I get home", "Take a note that I should pay rent when I get home", "Tell Sam I'll be late when I leave work", "Reply I'll look when I get home")) assertNull(said, Events.parse(said))
        for (said in listOf("Remind me to call mom when I get home", "When I get home, text Sam I'm here", "Turn on the flashlight when my battery is low", "Tell me when Sam texts")) assertNotNull(said, Events.parse(said))
    }

    @Test fun placesAreNotNotes() {
        Memory.start(context)
        for (said in listOf("Remember this as home", "Remember this place as work")) assertNull(said, Memory.command(said))
        assertEquals(Handy.Do.Home, Handy.find("Remember this as home")); assertNotNull(Memory.command("Remember that my home has a blue door"))
    }

    @Test fun musicIsNotACostume() {
        for (said in listOf("Put on Queen", "Put on Cat Stevens", "Put on The Big Bang Theory")) assertNull(said, Look.command(said, Look()))
        for (said in listOf("Put on a crown", "Wear glasses", "Put on your wizard hat")) assertNotNull(said, Look.command(said, Look()))
    }

    @Test fun codesInNotificationsAreHidden() {
        val pick = "com.example.maps"; Store.noticeApps = setOf(pick)
        fun read(text: String, title: String = "Steam", shortcut: String? = null): Notice {
            val note = android.app.Notification.Builder(context, "c").setContentTitle(title).setContentText(text).apply { if (shortcut != null) setShortcutId(shortcut) }.build()
            @Suppress("DEPRECATION") val posted = android.service.notification.StatusBarNotification(pick, pick, 1, null, 1, 1, 0, note, android.os.Process.myUserHandle(), 5L)
            return Notices.read(context, posted)!!
        }
        assertFalse("R7K2M" in read("Your Steam Guard code is R7K2M").text); assertFalse("A7X9QZ" in read("Use code A7X9QZ to sign in").text)
        assertFalse("example.com" in read("Reset your password: https://example.com/r?t=abc").text); assertEquals("Lunch at 12:30?", read("Lunch at 12:30?", "Sam").text)
        assertEquals(read("a", "Sam", "1").chat, read("b", "Sam", "1").chat); assertFalse(read("a", "Sam", "1").chat == read("a", "Sam", "2").chat); assertFalse(read("a", "Sam").chat == read("a", "Eve").chat)
        assertEquals(read("a", "Trip").chat, read("a", "Trip (2 messages)").chat)
    }

    @Test fun strangersCantPlantBills() {
        HeadsUp.noticed(context, notice("+15552013344", "Final notice: your payment of $89.99 is due tomorrow")); HeadsUp.noticed(context, notice("Billing", "Your bill of $89.99 is due tomorrow. Pay at https://pay-now.example.top/x"))
        HeadsUp.noticed(context, notice("City Power", "Your bill of $20.00 is due tomorrow"))
        val end = System.currentTimeMillis() + 5_000; while (HeadsUp.count == 0 && System.currentTimeMillis() < end) Thread.sleep(20)
        assertEquals(1, HeadsUp.count)
    }

    /** With the phone locked the details wait for the unlock, unless the owner allowed that kind. */
    @Test fun lockedPhoneKeepsDetailsBack() {
        val shadow = org.robolectric.Shadows.shadowOf(context); shadow.grantPermissions(android.Manifest.permission.POST_NOTIFICATIONS)
        val guard = org.robolectric.Shadows.shadowOf(context.getSystemService(android.app.KeyguardManager::class.java)); val manager = context.getSystemService(android.app.NotificationManager::class.java)
        fun shown() = manager.activeNotifications.last().notification
        guard.setIsDeviceLocked(true); HeadsUp.leave(context, "Dentist at 210 Main St", "one")
        assertFalse("Dentist" in shown().extras.toString() + shown().extras.getCharSequence(android.app.Notification.EXTRA_TEXT)); assertTrue(shown().actions.all { it.isAuthenticationRequired })
        guard.setIsDeviceLocked(false); HeadsUp.unlocked(context); org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
        assertTrue("Dentist" in shown().extras.getCharSequence(android.app.Notification.EXTRA_TEXT)!!); assertEquals(android.app.Notification.VISIBILITY_SECRET, shown().visibility)
        manager.cancelAll(); HeadsUp.leave(context, "Dentist at 210 Main St", "one"); assertEquals(0, manager.activeNotifications.size)
        Store.whileLocked = setOf(Lookup.Kind.CALENDAR); guard.setIsDeviceLocked(true); HeadsUp.leave(context, "Gym", "two"); assertEquals("Gym", shown().extras.getCharSequence(android.app.Notification.EXTRA_TEXT).toString())
    }

    /** After a restart, before the first unlock, only alarms work and nothing else is opened. */
    @Test fun alarmsSurviveARestart() {
        val at = System.currentTimeMillis() + 3_600_000; Store.bells = """[{"id":7,"at":$at,"alarm":true}]"""
        val alarms = org.robolectric.Shadows.shadowOf(context.getSystemService(android.app.AlarmManager::class.java))
        org.robolectric.Shadows.shadowOf(context.getSystemService(android.os.UserManager::class.java)).setUserUnlocked(false)
        TaskReceiver().onReceive(context, android.content.Intent(android.content.Intent.ACTION_LOCKED_BOOT_COMPLETED))
        assertEquals(1, alarms.scheduledAlarms.size)
    }
}
