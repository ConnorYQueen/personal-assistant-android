package app.york

import android.Manifest
import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.RingtoneManager
import android.os.BatteryManager
import java.time.Instant
import java.time.ZoneId
import java.time.ZonedDateTime
import org.json.JSONArray
import org.json.JSONObject

/** Small jobs the phone does itself, without a model or an open app, so most of them work behind the lock too. */
object Handy {
    sealed interface Do {
        data class Timer(val seconds: Long) : Do
        data class Alarm(val at: Long) : Do
        data class Cancel(val alarm: Boolean) : Do
        data object Left : Do
        data class Light(val on: Boolean) : Do
        data class Volume(val percent: Int) : Do
        data object Battery : Do
        data object Song : Do
        data class Note(val text: String) : Do
        data object Notes : Do
        data class Missed(val from: String?, val all: Boolean) : Do
        data class Reply(val to: String?, val text: String) : Do
        data object Shot : Do
        data object Home : Do
        data object Work : Do
    }

    private val lead = Regex("^(?:(?:please|can you|could you|would you|will you|now|and|ok|okay) )+", RegexOption.IGNORE_CASE)
    private val numbers = mapOf("a" to 1, "an" to 1, "one" to 1, "two" to 2, "three" to 3, "four" to 4, "five" to 5, "six" to 6, "seven" to 7, "eight" to 8, "nine" to 9, "ten" to 10, "eleven" to 11, "twelve" to 12, "fifteen" to 15, "twenty" to 20, "thirty" to 30, "forty" to 40, "forty five" to 45, "fifty" to 50, "sixty" to 60, "ninety" to 90)
    private const val COUNT = "(\\d{1,4}|forty five|[a-z]+)"
    private const val LENGTH = "((?:half an hour|(?:\\d{1,4}|forty five|[a-z]+) (?:and a half )?(?:hours?|minutes?|mins?|seconds?|secs?))(?:(?: and)? (?:\\d{1,4}|forty five|[a-z]+) (?:minutes?|mins?|seconds?|secs?))*)"
    private val timer = listOf("(?:set|start) (?:a |the )?timer (?:for |to )?$LENGTH", "(?:set|start) (?:a |an )?$LENGTH timer", "$LENGTH timer").map(::Regex)
    private val alarm = Regex("(?:(?:set|make|create) (?:an |the |my )?alarm|wake me(?: up)?)(?: for| at)? (.+)")
    private val lightOn = Regex("(?:(?:turn|switch) on (?:the |my )?(?:flash ?light|torch)|(?:turn|switch) (?:the |my )?(?:flash ?light|torch) on|(?:flash ?light|torch) on)")
    private val lightOff = Regex("(?:(?:turn|switch) off (?:the |my )?(?:flash ?light|torch)|(?:turn|switch) (?:the |my )?(?:flash ?light|torch) off|(?:flash ?light|torch) off)")
    private val volume = Regex("(?:set |turn |put )?(?:the |my )?(?:music |media )?volume (?:up |down )?(?:to |at )?(\\d{1,3})(?: ?percent)?|(?:set|turn|put) (?:it|the music) (?:up |down )?to (\\d{1,3}) ?percent")
    private val battery = Regex("(?:whats|what is|hows|how is|check|tell me) (?:my |the )?(?:phones? )?battery(?: level| at| percentage| life| like)?|how much battery (?:do i have|is left|have i got)(?: left)?|battery(?: level)?|is my phone charging")
    private val song = Regex("(?:whats|what is) (?:this song|playing|the song playing|the name of this song)(?: right now| now)?|what song is (?:this|playing|on)(?: right now| now)?|who (?:sings|is singing) this(?: song)?")
    private val left = Regex("how (?:much (?:time|longer)|long) (?:is )?(?:left |is left )?(?:on (?:my |the )?timer)?(?: left)?|(?:whats|what is) (?:my |the )?timer at")
    private val cancel = Regex("(?:stop|cancel|turn off|end|silence|delete|clear) (?:the |my |all )?(?:(timers?)|(alarms?))")
    private val note = Regex("^(?:take|make|save|add|write)(?: me)? (?:a |down a |this )?(?:quick )?note(?: that| to self)?[:,]? (.{2,})$|^(?:write|note) (?:this )?down[:,]? (.{2,})$", RegexOption.IGNORE_CASE)
    private val notes = Regex("(?:read|show|whats in|what are|tell me)(?: me)? my notes")
    private val missed = Regex("(?:what did i miss|(?:whats|what is) new|did i miss anything|(?:do i have |any |are there )(?:any )?(?:new |unread )?(?:messages|notifications|texts)|(?:read|check|show)(?: me)? (?:my |the )?(?:new |latest |last )?(?:messages?|notifications?))(?: (?:from|on|in) (.{2,40}))?")
    private val reply = Regex("^(?:reply|respond|write back)(?: to (?:that|it|this|them|him|her|the message|(.{2,40}?)))?(?: with| saying| and say| that)?[:,]? (?!to\\b)(.{1,1000})$", RegexOption.IGNORE_CASE)
    private val shot = Regex("(?:(?:take|grab|get|make|save|capture)(?: me)? (?:a |the |this |my )?(?:screen ?shot|screen ?capture|screen|picture of (?:the|my|this) screen)|screen ?shot(?: this| that| it)?|(?:do a |do )?screen ?capture)(?: of (?:this|that|it|the screen|my screen|this screen))?(?: now)?")
    private val here = Regex("(?:this is|save this as|remember this (?:place )?as) (?:my )?(home|work|(?:the |my )?office)")

    fun find(asked: String, now: ZonedDateTime = ZonedDateTime.now()): Do? {
        val text = asked.trim().trimEnd('.', '!', '?').replace(lead, ""); val said = Rules.simple(text)
        timer.firstNotNullOfOrNull { it.matchEntire(said) }?.let { return length(it.groupValues[1])?.let(Do::Timer) }
        alarm.matchEntire(said)?.let { return moment(text, now)?.let(Do::Alarm) }
        volume.matchEntire(said)?.let { found -> return found.groupValues.drop(1).first { it.isNotEmpty() }.toInt().takeIf { it <= 100 }?.let(Do::Volume) }
        cancel.matchEntire(said)?.let { return Do.Cancel(it.groupValues[2].isNotEmpty()) }
        here.matchEntire(said)?.let { found -> return if (found.groupValues[1] == "home") Do.Home else Do.Work }
        note.find(text)?.let { found -> return Do.Note(found.groupValues.drop(1).first { it.isNotEmpty() }) }
        missed.matchEntire(said)?.let { return Do.Missed(it.groupValues[1].ifEmpty { null }, all = Regex("\\b(?:read|show|latest|last)\\b").containsMatchIn(said)) }
        // "Reply yes" makes sense only for a message. Without a name it's the one just read out.
        reply.find(text)?.let { return Do.Reply(it.groupValues[1].ifEmpty { null }, it.groupValues[2]) }
        return when {
            lightOn.matches(said) -> Do.Light(true)
            lightOff.matches(said) -> Do.Light(false)
            battery.matches(said) -> Do.Battery
            song.matches(said) -> Do.Song
            notes.matches(said) -> Do.Notes
            shot.matches(said) -> Do.Shot
            left.matches(said) && "timer" in said -> Do.Left
            else -> null
        }
    }

    private fun length(said: String): Long? {
        if (said == "half an hour") return 1_800
        var total = 0L
        Regex("$COUNT (and a half )?(hour|min|sec)").findAll(said.replace(Regex("\\band (?!a half)"), "")).forEach { part ->
            val count = part.groupValues[1].let { it.toIntOrNull() ?: numbers[it] } ?: return null
            val unit = when (part.groupValues[3]) { "hour" -> 3_600L; "min" -> 60L; else -> 1L }
            total += count * unit + if (part.groupValues[2].isEmpty()) 0 else unit / 2
        }
        return total.takeIf { it in 1..86_400 }
    }

    /** Uses the same clock words as timed tasks. */
    private fun moment(text: String, now: ZonedDateTime): Long? {
        val time = text.replace(Regex("^.*?(?:alarm|wake me(?: up)?)\\s+", RegexOption.IGNORE_CASE), "").replace(Regex("^(?:for|at) (?=\\d|noon|midnight)", RegexOption.IGNORE_CASE), "at ").replace(Regex("^for ", RegexOption.IGNORE_CASE), "")
        val found = Timing.parse("$time remind me to wake", now) ?: return null
        // A repeating alarm is a timed task, which asks for days.
        if (found.days.isNotEmpty() || found.ask != "remind me to wake") return null
        return found.next(now)?.toInstant()?.toEpochMilli()
    }

    /** False when the model could still do better, such as reading texts from the messages app or replying in an email. */
    fun fits(context: Context, what: Do): Boolean = when (what) {
        is Do.Missed -> (Notices.allowed(context) && Store.noticeApps.isNotEmpty()) || !Status.canThink
        is Do.Reply -> Notices.canReply(what.to)
        else -> true
    }

    /** A locked phone does only what can't tell anyone nearby something private or undo what the owner set up. */
    fun may(what: Do, locked: Boolean): Boolean = !locked || when (what) {
        is Do.Timer, is Do.Alarm, is Do.Light, is Do.Volume, Do.Battery, Do.Left, Do.Song -> true
        is Do.Cancel -> !what.alarm || ringing()
        is Do.Note -> Lookup.Kind.NOTES in Store.whileLocked
        is Do.Missed -> Lookup.Kind.NOTICES in Store.whileLocked
        Do.Notes, is Do.Reply, Do.Home, Do.Work, Do.Shot -> false
    }

    /** Blocks, so never call it on the main thread. */
    fun run(context: Context, what: Do, live: () -> Boolean): String = when (what) {
        is Do.Timer -> { set(context, System.currentTimeMillis() + what.seconds * 1_000, false); "OK, ${words(what.seconds)}, starting now." }
        is Do.Alarm -> { set(context, what.at, true); "OK, your alarm is set for ${clock(what.at)}." }
        is Do.Cancel -> stop(context, what.alarm)
        Do.Left -> bells().filter { !it.alarm && it.at > System.currentTimeMillis() }.minByOrNull { it.at }?.let { "${words((it.at - System.currentTimeMillis() + 999) / 1_000)} left." } ?: "No timer is running."
        is Do.Light -> light(context, what.on)
        is Do.Volume -> context.getSystemService(AudioManager::class.java).let { audio ->
            val most = audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
            audio.setStreamVolume(AudioManager.STREAM_MUSIC, Math.round(what.percent * most / 100f), 0); "Volume is at ${what.percent} percent."
        }
        Do.Battery -> context.getSystemService(BatteryManager::class.java).let { "Your battery is at ${it.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)} percent${if (it.isCharging) " and charging" else ""}." }
        Do.Song -> Notices.playing(context)?.let { "This is $it." } ?: throw Refused(if (Notices.allowed(context)) "Nothing is playing that I can name." else "To name songs I need notification access. Turn it on in my Settings, under Notifications.")
        is Do.Note -> { Memory.jot(what.text); "Saved to your notes." }
        Do.Notes -> Memory.notes.let { list -> if (list.isEmpty()) "You have no notes." else list.take(8).joinToString(". ") { it.text.trimEnd('.') } + "." + if (list.size > 8) " The rest is in Settings, under Memory." else "" }
        is Do.Missed -> Notices.tell(context, what.from, what.all)
        is Do.Reply -> Notices.replyLast(context, what.to, what.text, live)
        Do.Shot -> { (YorkService.current ?: throw Refused("Turn on Personal Assistant in Accessibility first.")).actions.shoot(); "Took a screenshot. If the app allows it, you'll find it in your gallery." }
        Do.Home -> Places.save(context, "home")
        Do.Work -> Places.save(context, "work")
    }

    private fun light(context: Context, on: Boolean): String {
        val cameras = context.getSystemService(CameraManager::class.java)
        val id = cameras.cameraIdList.firstOrNull { cameras.getCameraCharacteristics(it).get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true } ?: throw Refused("This phone has no flashlight.")
        try { cameras.setTorchMode(id, on) } catch (_: Exception) { throw Refused("The flashlight isn't available. The camera may be using it.") }
        return if (on) "Flashlight on." else "Flashlight off."
    }

    fun words(seconds: Long): String = listOf(seconds / 3_600 to "hour", seconds / 60 % 60 to "minute", seconds % 60 to "second").filter { it.first > 0 }.joinToString(" and ") { "${it.first} ${it.second}${if (it.first == 1L) "" else "s"}" }
    private fun clock(at: Long) = Instant.ofEpochMilli(at).atZone(ZoneId.systemDefault()).let { "${Timing.clock(it.toLocalTime())}${if (it.toLocalDate() == java.time.LocalDate.now()) " today" else if (it.toLocalDate() == java.time.LocalDate.now().plusDays(1)) " tomorrow" else " on ${it.dayOfWeek.getDisplayName(java.time.format.TextStyle.FULL, java.util.Locale.US)}"}" }

    // Timers and alarms. Android rings them exactly on time even while the phone sleeps, and the sound repeats until someone stops it.
    class Bell(val id: Int, val at: Long, val alarm: Boolean)
    private const val CHANNEL = "ringing"
    private const val NOTICE = 90_000
    @Volatile private var rang = 0L
    private fun ringing() = System.currentTimeMillis() - rang < 15 * 60_000

    @Synchronized private fun bells(): List<Bell> = try { JSONArray(Store.bells).let { list -> (0 until list.length()).map { list.getJSONObject(it) }.map { Bell(it.getInt("id"), it.getLong("at"), it.getBoolean("alarm")) } } } catch (_: Exception) { emptyList() }
    @Synchronized private fun keep(list: List<Bell>) { Store.bells = JSONArray(list.map { JSONObject().put("id", it.id).put("at", it.at).put("alarm", it.alarm) }).toString() }

    private fun set(context: Context, at: Long, alarm: Boolean) {
        if (!Setup.has(context, Manifest.permission.POST_NOTIFICATIONS)) throw Refused("I need notifications to ring. Allow them in my Settings, under Timed tasks.")
        if (!context.getSystemService(AlarmManager::class.java).canScheduleExactAlarms()) throw Refused("I can't ring on time until you finish the Stay connected step in my Settings.")
        val bell = Bell(Store.nextTaskId(), at, alarm)
        if (bells().size >= 20) throw Refused("There are already 20 timers and alarms. Cancel some first.")
        keep(bells() + bell); schedule(context, bell)
    }

    private fun intent(context: Context, id: Int, what: String) = PendingIntent.getBroadcast(context, id, Intent(context, TaskReceiver::class.java).setAction(what).putExtra("id", id), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
    private fun schedule(context: Context, bell: Bell) = context.getSystemService(AlarmManager::class.java).setAlarmClock(
        AlarmManager.AlarmClockInfo(bell.at, PendingIntent.getActivity(context, 7, Intent(context, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)), intent(context, bell.id, RING))

    /** After a restart. One that was due while the phone was off rings now if it's less than an hour late. */
    fun setAll(context: Context) {
        val now = System.currentTimeMillis(); val list = bells(); if (list.isEmpty()) return
        keep(list.filter { it.at > now - 3_600_000 }); bells().forEach { try { schedule(context, it) } catch (_: SecurityException) { } }
    }

    fun ring(context: Context, id: Int) {
        val bell = bells().firstOrNull { it.id == id } ?: return
        keep(bells().filter { it.id != id }); rang = System.currentTimeMillis()
        val manager = context.getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(NotificationChannel(CHANNEL, "Timers and alarms", NotificationManager.IMPORTANCE_HIGH).apply {
            setSound(RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM), AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ALARM).build()); enableVibration(true); setBypassDnd(true); lockscreenVisibility = Notification.VISIBILITY_PUBLIC
        })
        val off = intent(context, id, HUSH)
        val note = Notification.Builder(context, CHANNEL).setSmallIcon(R.drawable.ic_mic).setContentTitle(if (bell.alarm) "Alarm" else "Time's up").setContentText(clock(bell.at)).setCategory(Notification.CATEGORY_ALARM)
            .setVisibility(Notification.VISIBILITY_PUBLIC).setDeleteIntent(off).setContentIntent(off).setTimeoutAfter(15 * 60_000).addAction(Notification.Action.Builder(null, "Stop", off).build()).build()
        note.flags = note.flags or Notification.FLAG_INSISTENT
        manager.notify(NOTICE + id, note)
    }

    /** Plain "stop" while something rings means the ringing. */
    fun hushed(context: Context): Boolean = ringing().also { if (it) hush(context) }
    fun hush(context: Context) { rang = 0; context.getSystemService(NotificationManager::class.java).let { manager -> manager.activeNotifications.filter { it.id >= NOTICE && it.notification.channelId == CHANNEL }.forEach { manager.cancel(it.id) } } }

    private fun stop(context: Context, alarm: Boolean): String {
        if (ringing()) { hush(context); return "Stopped." }
        val gone = bells().filter { it.alarm == alarm }; val what = if (alarm) "alarm" else "timer"
        if (gone.isEmpty()) return "No $what is set."
        gone.forEach { context.getSystemService(AlarmManager::class.java).cancel(intent(context, it.id, RING)) }
        keep(bells().filter { it.alarm != alarm }); return if (gone.size == 1) "OK, your $what is cancelled." else "OK, all ${gone.size} ${what}s are cancelled."
    }

    const val RING = "ring"; const val HUSH = "hush"
}
