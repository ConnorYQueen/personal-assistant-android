package app.york

import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class TimingTest {
    // A Wednesday.
    private val now = ZonedDateTime.of(2026, 12, 30, 15, 20, 30, 0, ZoneId.of("America/New_York"))
    private fun read(said: String) = Timing.parse(said, now)?.let { "${it.whenText()}: ${it.ask}" }

    @Test fun understandsTimesAtTheStart() {
        mapOf(
            "Every day at 8 AM, play Redbone by Childish Gambino" to "Every day at 8:00 AM: play Redbone by Childish Gambino",
            "every weekday at 7:30 a.m. read my texts" to "Weekdays at 7:30 AM: read my texts",
            "every morning at 8 play jazz" to "Every day at 8:00 AM: play jazz",
            "On weekends at 10 play jazz" to "Weekends at 10:00 AM: play jazz",
            "every Monday and Thursday at 6 text Sam saying gym?" to "Mon, Thu at 6:00 PM: text Sam saying gym",
            "Every Tuesday, Thursday at 18:15 pause the music" to "Tue, Thu at 6:15 PM: pause the music",
            "at 8 play jazz" to "Once, Wed, Dec 30 at 8:00 PM: play jazz",
            "at 3 play jazz" to "Once, Thu, Dec 31 at 3:00 AM: play jazz",
            "at 8 o'clock in the morning play jazz" to "Once, Thu, Dec 31 at 8:00 AM: play jazz",
            "tomorrow at 9 text Sam saying good luck" to "Once, Thu, Dec 31 at 9:00 AM: text Sam saying good luck",
            "tomorrow at noon remind me to eat" to "Once, Thu, Dec 31 at 12:00 PM: remind me to eat",
            "tonight at 9:15 pause the music" to "Once, Wed, Dec 30 at 9:15 PM: pause the music",
            "tonight at 1 pause the music" to "Once, Thu, Dec 31 at 1:00 AM: pause the music",
            "on Friday at 5pm play jazz" to "Once, Fri, Jan 1 at 5:00 PM: play jazz",
            "on Wednesday at 9 am play jazz" to "Once, Wed, Jan 6 at 9:00 AM: play jazz",
            "in 20 minutes pause the music" to "Once, Wed, Dec 30 at 3:41 PM: pause the music",
            "in half an hour, remind me to call mom" to "Once, Wed, Dec 30 at 3:51 PM: remind me to call mom",
            "in an hour play jazz" to "Once, Wed, Dec 30 at 4:21 PM: play jazz",
            "next Wednesday at 5pm play jazz" to "Once, Wed, Jan 6 at 5:00 PM: play jazz",
            "this Wednesday at 5pm play jazz" to "Once, Wed, Dec 30 at 5:00 PM: play jazz",
            "at midnight pause the music" to "Once, Thu, Dec 31 at 12:00 AM: pause the music",
        ).forEach { (said, expected) -> assertEquals(said, expected, read(said)) }
    }

    @Test fun understandsTimesAtTheEndOnlyWhenClear() {
        assertEquals("Every day at 8:00 AM: play jazz", read("play jazz every day at 8 am"))
        assertEquals("Weekdays at 5:00 PM: play jazz", read("Play jazz at 5 every weekday.")!!.replace("Play", "play"))
        assertEquals("Once, Thu, Dec 31 at 8:00 AM: remind me to call mom", read("remind me to call mom tomorrow at 8"))
        assertEquals("Once, Wed, Dec 30 at 3:26 PM: remind me to stretch", read("remind me to stretch in 5 minutes"))
        listOf("Text Sam saying dinner at 8", "text Sam saying I run every day at 8", "what's on tomorrow at 8", "play 3 AM by Matchbox Twenty", "book a table tomorrow at 7", "play at last by etta james", "every day 8 songs please",
            "at 25 play jazz", "at 8:75 play jazz", "in 0 minutes play jazz", "every day at 8", "stop", "", "on Friday and Monday at 5pm play jazz").forEach { assertNull(it, read(it)) }
    }

    @Test fun aSongWithATimeAtTheEndWaits() {
        assertEquals("Once, Wed, Dec 30 at 8:00 PM: Play Redbone by Childish Gambino", read("Play Redbone by Childish Gambino at 8 PM"))
        assertEquals("Once, Wed, Dec 30 at 8:00 PM: Redbone by Childish Gambino", read("Redbone by Childish Gambino at 8 PM"))
        assertEquals("Once, Wed, Dec 30 at 3:41 PM: pause", read("pause in 20 minutes"))
    }

    @Test fun aTimeThatHasPassedIsNeverRunNow() {
        listOf("today at 9 am play jazz", "remind me to call mom today at 9 am", "Play Redbone by Childish Gambino today at 9 am").forEach { assertThrows(it, Refused::class.java) { read(it) } }
        assertNull(read("what happened today at 9 am"))
    }

    @Test fun aTimeThatHappensTwiceUsesTheOneStillToCome() {
        // The clocks go back at 2 AM on November 7, 2027, so 1:10 happens twice. This is 1:50 the first time.
        val fall = ZonedDateTime.ofLocal(java.time.LocalDateTime.of(2027, 11, 7, 1, 50), now.zone, java.time.ZoneOffset.ofHours(-4))
        assertEquals(fall.plusMinutes(20).toInstant(), Timing.parse("in 20 minutes play jazz", fall)!!.next(fall)!!.toInstant())
    }

    @Test fun findsTheNextRun() {
        val eight = LocalTime.of(8, 0)
        assertEquals(LocalDate.of(2026, 12, 31), Timed(1, "x", eight, DayOfWeek.entries.toSet(), null).next(now)!!.toLocalDate())
        assertEquals(LocalDate.of(2027, 1, 6), Timed(1, "x", eight, setOf(DayOfWeek.WEDNESDAY), null).next(now)!!.toLocalDate())
        assertEquals(now.toLocalDate(), Timed(1, "x", LocalTime.of(16, 0), setOf(DayOfWeek.WEDNESDAY), null).next(now)!!.toLocalDate())
        assertNull(Timed(1, "x", eight, emptySet(), now.toLocalDate()).next(now))
        // The clocks go forward at 2 AM on March 14, 2027, so 2:30 doesn't exist that day.
        val spring = ZonedDateTime.of(2027, 3, 13, 12, 0, 0, 0, now.zone)
        assertEquals(LocalDate.of(2027, 3, 14), Timed(1, "x", LocalTime.of(2, 30), DayOfWeek.entries.toSet(), null).next(spring)!!.toLocalDate())
    }

    @Test fun savesAndLoads() {
        listOf(Timed(4, "say \"hi\"\n", LocalTime.of(7, 5), Timing.WEEKDAYS, null, false, "Done."), Timed(5, "x y z", LocalTime.of(0, 0), emptySet(), LocalDate.of(2027, 1, 1))).forEach { assertEquals(it, Timed.from(JSONObject(it.json().toString()))) }
        assertEquals("call mom", Timing.reminder("Remind me to call mom")); assertNull(Timing.reminder("play jazz"))
    }
}
