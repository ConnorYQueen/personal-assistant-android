package app.york

import android.Manifest
import android.app.AlarmManager
import android.app.KeyguardManager
import android.app.Notification
import android.app.NotificationManager
import android.content.Context
import android.os.Looper
import java.time.DayOfWeek
import java.time.ZonedDateTime
import java.util.concurrent.TimeUnit
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class TasksTest {
    private val app get() = RuntimeEnvironment.getApplication()
    private val alarms get() = shadowOf(app.getSystemService(AlarmManager::class.java)).scheduledAlarms
    private val notices get() = shadowOf(app.getSystemService(NotificationManager::class.java)).allNotifications
    private fun title(notice: Notification) = notice.extras.getCharSequence(Notification.EXTRA_TITLE).toString()
    private fun add(ask: String, days: Set<DayOfWeek> = DayOfWeek.entries.toSet()): Timed { val soon = ZonedDateTime.now().plusHours(2); return Tasks.save(app, Timed(0, ask, soon.toLocalTime().withSecond(0).withNano(0), days, if (days.isEmpty()) soon.toLocalDate() else null)) }
    private fun fire(task: Timed, at: Long = System.currentTimeMillis()) = Tasks.due(app, task.id, at)
    private fun last(task: Timed) = Tasks.all.first { it.id == task.id }.last

    @Before fun start() { Store.resume(); Chat.lines.clear(); shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS); lock(false) }

    @Test fun keepsOneAlarmForEachTask() {
        val one = add("play jazz"); val two = add("read my texts"); assertEquals(2, alarms.size)
        Tasks.save(app, one.copy(ask = "play blues")); assertEquals(2, alarms.size); assertEquals(2, Tasks.all.size)
        Tasks.save(app, two.copy(on = false)); assertEquals(1, alarms.size)
        Tasks.setAll(app); assertEquals(1, alarms.size)
        Tasks.delete(app, one.id); assertEquals(0, alarms.size); assertEquals(1, Tasks.all.size)
    }

    @Test fun givesTimeToSkip() {
        val task = add("read my texts"); fire(task)
        assertEquals("Starting by itself in 10 seconds", title(notices.single())); assertEquals("", last(task))
        Tasks.skip(app, task.id); shadowOf(Looper.getMainLooper()).idleFor(20, TimeUnit.SECONDS)
        assertEquals("You skipped it", last(task)); assertTrue(Chat.lines.isEmpty()); assertTrue(notices.isEmpty())
    }

    @Test fun runsAfterTheHeadStart() {
        val task = add("read my texts"); fire(task); shadowOf(Looper.getMainLooper()).idleFor(11, TimeUnit.SECONDS)
        // The accessibility service isn't running in this test, so the task gets as far as saying so.
        assertTrue(last(task), last(task).contains("Accessibility"))
    }

    private fun lock(on: Boolean) { val shadow = shadowOf(app.getSystemService(KeyguardManager::class.java)); shadow.setKeyguardLocked(on); shadow.setIsDeviceLocked(on) }
    private fun pass(seconds: Long) = shadowOf(Looper.getMainLooper()).idleFor(seconds, TimeUnit.SECONDS)

    @Test fun aSongStartsByItselfWithoutAskingEvenWithoutTheWordPlay() {
        val task = add("Redbone by childish gambino"); assertEquals("Play Redbone by childish gambino", task.ask); assertEquals("Plays Redbone by childish gambino in Spotify.", task.effect())
        fire(task); assertTrue(last(task), last(task).contains("Accessibility")); assertEquals("A timed task didn't work", title(notices.single()))
    }

    @Test fun startsByItselfAfterUnlocking() {
        lock(true); val task = add("text Sam saying hi"); fire(task); pass(20)
        assertTrue(last(task).startsWith("Waiting")); assertTrue(Chat.lines.isEmpty())
        val notice = notices.single(); assertTrue(notice.actions.single().isAuthenticationRequired); assertFalse(notice.extras.toString().contains("Sam")); assertFalse(notice.publicVersion.extras.toString().contains("Sam"))
        Tasks.unlocked(app); pass(20); assertTrue(last(task).startsWith("Waiting"))
        lock(false); Tasks.unlocked(app); assertEquals("Starting by itself in 10 seconds", title(notices.single())); pass(11)
        assertTrue(last(task), last(task).contains("Accessibility")); Tasks.unlocked(app); pass(20); assertEquals(1, notices.size)
    }

    @Test fun waitingEndsOnStopEditOrTime() {
        lock(true)
        val stopped = add("read my texts"); fire(stopped); Store.stop(); Store.resume()
        lock(false); Tasks.unlocked(app); assertTrue(last(stopped).startsWith("Skipped"))
        lock(true); val gone = add("read my mail"); fire(gone); Tasks.delete(app, gone.id)
        val old = add("read my notes"); fire(old); org.robolectric.shadows.ShadowSystemClock.advanceBy(java.time.Duration.ofMillis(Tasks.WAIT_MS + 1_000))
        lock(false); Tasks.unlocked(app); assertTrue(last(old), last(old).startsWith("Missed")); pass(20); assertTrue(Chat.lines.isEmpty())
    }

    @Test fun waitingIsNeverLeftHanging() {
        lock(true); val task = add("read my texts"); fire(task); pass(Tasks.WAIT_MS / 1_000 + 1); assertEquals("Missed, because the phone stayed locked", last(task))
        val other = add("read my mail"); fire(other); Store.stop(); Tasks.stopped(app); pass(1); assertTrue(last(other).startsWith("Skipped"))
    }

    @Test fun editingATaskEndsItsPermissionToSend() {
        val task = add("text Sam saying hi"); Store.allowRepeat(task.id, "+15550100", "hi"); assertTrue(Store.sendsAlone(task.id))
        Tasks.save(app, task.copy(time = task.time.plusMinutes(1))); assertFalse(Store.sendsAlone(task.id))
    }

    @Test fun aScreenThatIsOnlyOffIsWokenUp() {
        val power = shadowOf(app.getSystemService(android.os.PowerManager::class.java)); power.turnScreenOn(false)
        val task = add("read my texts"); fire(task)
        assertEquals(WakeActivity::class.java.name, shadowOf(app).nextStartedActivity.component!!.className)
        power.turnScreenOn(true); org.robolectric.Robolectric.buildActivity(WakeActivity::class.java).setup(); pass(11)
        assertTrue(last(task), last(task).contains("Accessibility"))
    }

    @Test fun saysWhenATaskNeedsAModel() {
        assertTrue(add("read my email").problem().contains("needs an AI model")); assertEquals("", add("remind me to stretch").problem()); assertEquals("", add("play Redbone").problem())
    }

    @Test fun remindsEvenWhenLocked() {
        lock(true)
        val task = add("remind me to call mom", emptySet()); fire(task, task.date!!.atTime(task.time).atZone(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli())
        assertEquals("Call mom", title(notices.single())); assertFalse(Tasks.all.single().on)
    }

    @Test fun stopAndLatenessPreventARun() {
        val task = add("read my texts"); fire(task, System.currentTimeMillis() - 60 * 60_000); assertTrue(last(task).startsWith("Missed"))
        fire(task); Store.stop(); Store.resume(); shadowOf(Looper.getMainLooper()).idleFor(11, TimeUnit.SECONDS); assertTrue(last(task), last(task).startsWith("Skipped"))
        Store.stop(); fire(task); assertTrue(last(task).startsWith("Skipped")); assertTrue(Chat.lines.isEmpty())
        Store.resume(); fire(task.copy(id = 99)); Tasks.save(app, task.copy(on = false, last = "")); fire(task); assertEquals("", last(task))
    }

    @Test fun runNowRespectsStop() {
        val task = add("play music"); Store.stop(); Tasks.runNow(app, task.id); shadowOf(Looper.getMainLooper()).idleFor(20, TimeUnit.SECONDS)
        assertTrue(last(task).startsWith("Skipped")); assertTrue(Chat.lines.isEmpty())
    }

    @Test fun notificationsNeverShowTheTaskOrItsAnswer() {
        val task = add("text Sam saying hi"); Tasks.runNow(app, task.id); shadowOf(Looper.getMainLooper()).idleFor(5, TimeUnit.SECONDS)
        val finished = notices.single(); assertEquals("A timed task didn't work", title(finished)); assertFalse(finished.extras.toString().contains("Accessibility"))
        lock(true); fire(task)
        assertEquals("A timed task is waiting", title(notices.single())); assertFalse(notices.single().extras.toString().contains("Sam"))
    }

    @Test fun aTimeSkippedByTheClocksStillRuns() {
        val before = java.util.TimeZone.getDefault(); java.util.TimeZone.setDefault(java.util.TimeZone.getTimeZone("America/New_York"))
        try {
            val task = Tasks.save(app, Timed(0, "remind me to stretch", java.time.LocalTime.of(2, 30), emptySet(), java.time.LocalDate.of(2027, 3, 14)))
            fire(task, alarms.single().triggerAtTime); assertEquals("Reminded you", last(task))
        } finally { java.util.TimeZone.setDefault(before) }
    }

    @Test fun oneTimeTasksMissedWhileOffAreReported() {
        val old = ZonedDateTime.now().minusHours(3)
        val task = Tasks.save(app, Timed(0, "read my texts", old.toLocalTime().withNano(0), emptySet(), old.toLocalDate()))
        Tasks.setAll(app); assertFalse(Tasks.all.single().on); assertTrue(last(task).startsWith("Missed")); assertEquals("A timed task was missed", title(notices.single()))
    }

    @Test fun thereIsALimit() {
        repeat(Tasks.MOST) { add("task number $it") }
        assertThrows(Refused::class.java) { add("one more") }
    }
}
