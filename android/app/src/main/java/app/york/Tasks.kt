package app.york

import android.app.AlarmManager
import android.app.KeyguardManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import java.time.LocalDate
import java.time.ZonedDateTime
import org.json.JSONArray

/** Keeps the owner's timed tasks, sets Android alarms for them, and runs them. Use it on the main thread. */
object Tasks {
    private val main = Handler(Looper.getMainLooper())
    private val starting = HashMap<Int, Runnable>()
    private class Waiting(val until: Long, val live: () -> Boolean)
    /** Tasks that came due on a locked phone. They start by themselves when the owner unlocks it. */
    private val waiting = HashMap<Int, Waiting>()
    /** Counts changes to each task, so a run that is still waiting ends when its task is edited or deleted. */
    private val changes = java.util.concurrent.ConcurrentHashMap<Int, Int>()

    var all: List<Timed>
        get() = try { JSONArray(Store.tasksText).let { list -> (0 until list.length()).map { Timed.from(list.getJSONObject(it)) } } } catch (_: Exception) { emptyList() }
        private set(value) { Store.tasksText = JSONArray(value.map { it.json() }).toString() }

    /** Saves a new task (id 0) or a changed one, and gives it back with its id. */
    fun save(context: Context, task: Timed): Timed {
        val now = all
        if (task.id == 0 && now.size >= MOST) throw Refused("There are already $MOST timed tasks. Delete one first.")
        val kept = task.copy(id = if (task.id != 0) task.id else Store.nextTaskId(), ask = Timing.tidy(task.ask))
        Store.endRepeats(kept.id)
        cancelStart(context, kept.id); changes.merge(kept.id, 1, Int::plus)
        all = if (now.any { it.id == kept.id }) now.map { if (it.id == kept.id) kept else it } else now + kept
        set(context, kept); Places.watch(context)
        return kept
    }

    fun delete(context: Context, id: Int) { cancelStart(context, id); changes.merge(id, 1, Int::plus); Store.endRepeats(id); alarms(context).cancel(alarm(context, id, 0)); all = all.filter { it.id != id }; notices(context).cancel(NOTICE + id) }

    /** Alarms are lost when the phone restarts or the app is updated, so this sets them all again. */
    fun setAll(context: Context) {
        val now = ZonedDateTime.now()
        all = all.filterNot { !it.on && it.date?.isBefore(LocalDate.now().minusDays(7)) == true }.map { task ->
            val missed = task.event == null && task.on && task.days.isEmpty() && task.moments(now.zone).all { it.plusSeconds(LATE_MS / 1_000).isBefore(now) }
            if (missed) task.copy(on = false, last = "Missed, because the phone was off").also { tell(context, it, "A timed task was missed", "The phone was off at the time.", again = true) } else if (task.last == WAITING && task.id !in waiting) task.copy(last = "Missed, because the phone stayed locked") else task
        }
        all.forEach { set(context, it) }
        Handy.setAll(context); Places.watch(context, again = true)
    }

    private fun set(context: Context, task: Timed) {
        val manager = alarms(context)
        val now = ZonedDateTime.now()
        // A one-time task that is only just due still runs.
        val at = (task.next(now) ?: task.moments(now.zone).lastOrNull()).takeIf { task.on }?.toInstant()?.toEpochMilli()
        if (at == null) return manager.cancel(alarm(context, task.id, 0))
        val intent = alarm(context, task.id, at)
        // Allowed by the "Stay connected" step in Settings. Without it Android may run the task some minutes late.
        if (manager.canScheduleExactAlarms()) manager.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, intent) else manager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, intent)
    }

    fun due(context: Context, id: Int, at: Long) {
        val task = all.firstOrNull { it.id == id && it.on } ?: return
        // An alarm that was already on its way when the task was changed or the clock moved.
        if (task.days.isEmpty() && task.moments(ZonedDateTime.now().zone).none { it.toInstant().toEpochMilli() == at }) return
        if (task.days.isEmpty()) update(task.id) { it.copy(on = false) } else set(context, task)
        val late = System.currentTimeMillis() - at > LATE_MS
        if (Store.paused) return missed(context, task, "Skipped, because ${Store.name} is stopped")
        if (late) return missed(context, task, "Missed, because the phone was off or asleep")
        go(context, task)
    }

    /** An event happened. One that's only for the next time turns itself off. */
    fun fired(task: Timed) { result(task.id, "Started ${java.time.LocalDateTime.now().format(java.time.format.DateTimeFormatter.ofPattern("MMM d, h:mm a", java.util.Locale.US))}"); if (task.event?.once == true) update(task.id) { it.copy(on = false) } }

    /** Starts a task whose time or event has come. */
    fun go(context: Context, task: Timed) {
        val id = task.id
        Timing.reminder(task.ask)?.let { result(task.id, "Reminded you"); return tell(context, task, it.replaceFirstChar(Char::uppercase), "Reminder") }
        if (Rules.understand(task.ask).let { it is Spoken.Music || it == Spoken.Stop }) return run(context, task)
        if (open(context)) return begin(context, task, Store.untilStopped())
        hold(context, id, Store.untilStopped())
        if (context.getSystemService(KeyguardManager::class.java).isDeviceLocked) return waitNotice(context, task)
        // Only the screen is off, or the lock screen needs no PIN, so the task can open it by itself.
        try { context.startActivity(Intent(context, WakeActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION)) } catch (_: Exception) { }
        main.postDelayed({ if (id in waiting) waitNotice(context, task) }, 5_000)
    }

    private fun hold(context: Context, id: Int, live: () -> Boolean) {
        val wait = Waiting(android.os.SystemClock.elapsedRealtime() + WAIT_MS, live)
        waiting[id] = wait; result(id, WAITING)
        main.postDelayed({ if (waiting[id] === wait) end(context, id, "Missed, because the phone stayed locked") }, WAIT_MS)
    }

    private fun end(context: Context, id: Int, why: String) { waiting.remove(id); all.firstOrNull { it.id == id }?.let { missed(context, it, why) } }

    /** Stop ends the ones that are waiting for an unlock too. */
    fun stopped(context: Context) = main.post { waiting.filter { !it.value.live() }.keys.toList().forEach { end(context, it, "Skipped, because ${Store.name} was stopped") } }

    private fun waitNotice(context: Context, task: Timed) = tell(context, task, "A timed task is waiting", "It starts by itself when you unlock your phone.", again = true)

    /** Called when the owner unlocks the phone. Android can report that a moment before the lock screen is gone. */
    fun unlocked(context: Context, tries: Int = 10) {
        if (waiting.isEmpty()) return
        if (!open(context)) { if (tries > 0) main.postDelayed({ unlocked(context, tries - 1) }, 300); return }
        val ready = waiting.toMap(); waiting.clear()
        ready.forEach { (id, wait) ->
            val task = all.firstOrNull { it.id == id } ?: return@forEach
            notices(context).cancel(NOTICE + id)
            if (!wait.live()) missed(context, task, "Skipped, because ${Store.name} was stopped")
            else if (android.os.SystemClock.elapsedRealtime() > wait.until) missed(context, task, "Missed, because the phone stayed locked")
            else begin(context, task, wait.live)
        }
    }

    private fun begin(context: Context, task: Timed, live: () -> Boolean) {
        val id = task.id
        // Playing a song is easy to undo and exactly what was asked for, so it just starts.
        if (Rules.understand(task.ask) is Spoken.Play) return run(context, task)
        // The owner may be in the middle of something, so give them a moment to say no to the rest.
        val start = Runnable {
            starting.remove(id); notices(context).cancel(NOTICE + id)
            if (!live()) missed(context, task, "Skipped, because ${Store.name} was stopped")
            else if (!open(context)) { hold(context, id, live); waitNotice(context, task) }
            else run(context, task)
        }
        starting[id] = start
        tell(context, task, "Starting by itself in 10 seconds", task.ask, starting = true)
        main.postDelayed(start, HEAD_START_MS)
    }

    fun skip(context: Context, id: Int) { if (cancelStart(context, id)) result(id, "You skipped it") }

    private fun cancelStart(context: Context, id: Int): Boolean { if (waiting.remove(id) != null) notices(context).cancel(NOTICE + id); val start = starting.remove(id) ?: return false; main.removeCallbacks(start); notices(context).cancel(NOTICE + id); return true }

    /** From the Run now button. On a locked phone, Android asks the owner to unlock first and may still be doing so. */
    fun runNow(context: Context, id: Int, tries: Int = 10) {
        val task = all.firstOrNull { it.id == id } ?: return
        cancelStart(context, id)
        if (Store.paused) return missed(context, task, "Skipped, because ${Store.name} is stopped")
        if (!open(context) && tries > 0) { main.postDelayed({ runNow(context, id, tries - 1) }, 500); return }
        notices(context).cancel(NOTICE + id)
        if (!open(context)) { hold(context, id, Store.untilStopped()); return waitNotice(context, task) }
        run(context, task)
    }

    private fun run(context: Context, task: Timed) {
        Timing.reminder(task.ask)?.let { result(task.id, "Reminded you"); return tell(context, task, it.replaceFirstChar(Char::uppercase), "Reminder") }
        result(task.id, "Running…")
        val version = changes[task.id]
        // The answer can quote messages, and the phone may lock at any time, so the notification never contains it.
        // Without this, the screen can switch off halfway through.
        @Suppress("DEPRECATION") context.getSystemService(PowerManager::class.java).newWakeLock(PowerManager.SCREEN_DIM_WAKE_LOCK, "york:screen").acquire(45_000)
        Chat.timed(context, task, { changes[task.id] == version }) { answer, ok -> result(task.id, answer.replace('\n', ' ').take(160)); if (ok) tell(context, task, "Timed task finished", "Tap to see how it went.") else tell(context, task, "A timed task didn't work", "Tap to see why.", again = true) }
    }

    private fun open(context: Context) = context.getSystemService(PowerManager::class.java).isInteractive && !context.getSystemService(KeyguardManager::class.java).isKeyguardLocked

    private fun update(id: Int, change: (Timed) -> Timed) { all = all.map { if (it.id == id) change(it) else it } }
    private fun result(id: Int, text: String) = update(id) { it.copy(last = text) }
    private fun missed(context: Context, task: Timed, why: String) { Stats.missed(task.ask, why); result(task.id, why); tell(context, task, "A timed task didn't run", why, again = true) }

    private fun tell(context: Context, task: Timed, title: String, body: String, starting: Boolean = false, again: Boolean = false) {
        val manager = notices(context)
        manager.createNotificationChannel(NotificationChannel(CHANNEL, "Timed tasks", NotificationManager.IMPORTANCE_HIGH))
        val button = { label: String, what: String, code: Int -> Notification.Action.Builder(null, label, PendingIntent.getBroadcast(context, task.id * 4 + code, Intent(context, TaskReceiver::class.java).setAction(what).putExtra("id", task.id), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)) }
        val base = { Notification.Builder(context, CHANNEL).setSmallIcon(R.drawable.ic_mic).setAutoCancel(true)
            .setContentIntent(PendingIntent.getActivity(context, 3, Intent(context, TasksActivity::class.java), PendingIntent.FLAG_IMMUTABLE)) }
        // The lock screen shows this version when the owner hides sensitive notifications.
        val builder = base().setContentTitle(title).setContentText(body).setStyle(Notification.BigTextStyle().bigText(body)).setVisibility(Notification.VISIBILITY_PRIVATE)
            .setPublicVersion(base().setContentTitle(Store.name).setContentText("Unlock to see this timed task.").build())
        if (starting) { builder.setTimeoutAfter(HEAD_START_MS + 1_000); builder.addAction(button("Skip", SKIP, 1).build()) }
        if (starting || again) builder.addAction(button(if (starting) "Start now" else "Run now", NOW, 2).setAuthenticationRequired(true).build())
        manager.notify(NOTICE + task.id, builder.build())
    }

    private fun alarm(context: Context, id: Int, at: Long) = PendingIntent.getBroadcast(context, id * 4, Intent(context, TaskReceiver::class.java).setAction(DUE).putExtra("id", id).putExtra("at", at), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
    private fun alarms(context: Context) = context.getSystemService(AlarmManager::class.java)
    private fun notices(context: Context) = context.getSystemService(NotificationManager::class.java)

    const val DUE = "due"; const val SKIP = "skip"; const val NOW = "now"
    const val HEAD_START_MS = 10_000L
    const val LATE_MS = 15 * 60_000L
    const val MOST = 50
    private const val WAITING = "Waiting for you to unlock the phone"
    const val WAIT_MS = 30 * 60_000L
    private const val NOTICE = 1_000
    private const val CHANNEL = "tasks"
}

/** Not exported, so only this app and Android itself can reach it. */
class TaskReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val app = context.applicationContext; val id = intent.getIntExtra("id", 0)
        // Between a restart and the first unlock only timers and alarms can be read.
        if (!app.getSystemService(android.os.UserManager::class.java).isUserUnlocked && intent.action != Handy.RING && intent.action != Handy.HUSH) return Handy.setAll(app)
        when (intent.action) {
            Tasks.DUE -> { awake(app); Tasks.due(app, id, intent.getLongExtra("at", 0)) }
            Tasks.NOW -> { awake(app); Tasks.runNow(app, id) }
            Tasks.SKIP -> Tasks.skip(app, id)
            Handy.RING -> { awake(app); Handy.ring(app, id) }
            Handy.HUSH -> Handy.hush(app)
            Places.MOVED -> { awake(app); Places.moved(app, intent.getStringExtra("place").orEmpty(), intent.getBooleanExtra(android.location.LocationManager.KEY_PROXIMITY_ENTERING, false)) }
            HeadsUp.LOOK -> { awake(app); HeadsUp.look(app) }
            HeadsUp.LEAVE -> { awake(app); HeadsUp.leave(app, intent.getStringExtra("text").orEmpty(), intent.getStringExtra("key").orEmpty()) }
            HeadsUp.MUTE, HeadsUp.READ, HeadsUp.AUTO -> { awake(app); HeadsUp.pressed(app, intent) }
            else -> { Tasks.setAll(app); HeadsUp.arm(app) }
        }
    }

    /** Android may sleep again as soon as this returns, so keep it up long enough to start. */
    private fun awake(context: Context) = context.getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "york:task").acquire(60_000)
}
