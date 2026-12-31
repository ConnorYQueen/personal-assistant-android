package app.york

import android.Manifest
import android.annotation.SuppressLint
import android.app.KeyguardManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.location.Location
import android.location.LocationManager
import android.os.CancellationSignal
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import java.time.LocalTime
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit
import org.json.JSONObject

/** Something that can start a task instead of a time. who and app are for messages, place is "home" or "work". */
data class Event(val kind: Kind, val who: String = "", val app: String = "", val place: String = "", val once: Boolean = false) {
    enum class Kind { MESSAGE, ARRIVE, LEAVE, PLUGGED, LOW }

    fun text(): String = (if (once) "Next time " else "When ") + when (kind) {
        Kind.MESSAGE -> "${who.ifEmpty { "anyone" }} messages you${if (app.isEmpty()) "" else " on $app"}"
        Kind.ARRIVE -> "you get ${if (place == "home") "home" else "to work"}"
        Kind.LEAVE -> "you leave $place"
        Kind.PLUGGED -> "the phone starts charging"
        Kind.LOW -> "the battery is low"
    }
    fun json(): JSONObject = JSONObject().put("kind", kind.name).put("who", who).put("app", app).put("place", place).put("once", once)
    companion object { fun from(json: JSONObject) = Event(Kind.valueOf(json.getString("kind")), json.optString("who"), json.optString("app"), json.optString("place"), json.optBoolean("once")) }
}

/** Starts tasks when something happens. What a message says is only ever read out: it never becomes part of a request. */
object Events {
    const val READ = "Read it to me"
    private val main = Handler(Looper.getMainLooper())
    private val ran = HashMap<Int, Long>()

    private const val WHEN = "(the next time|next time|every time|whenever|when|once|if|as soon as)"
    private const val APP = "(?: (?:on|in|via|through) (.{2,25}?))?"
    /** Without a comma, only one of these words can start what to do. Otherwise "from my boss read it" would split after "my". */
    private const val VERBS = "read|tell|remind|play|text|send|open|turn|let me|say|call|message|start|stop|pause|set|show|check|notify|alert|reply|order|add|ask|look|find|search|resume|put|mute|please"
    private const val AT = "(home|work|(?:the|my) office)"
    private val any = RegexOption.IGNORE_CASE
    private val conditions = listOf(
        Event.Kind.MESSAGE to "i (?:get|receive) (?:a |an |another )?(?:new )?(?:text|message|e-?mail|notification)(?: message)? from (.{1,40}?)$APP",
        Event.Kind.MESSAGE to "(?!i\\b|you\\b|we\\b)(.{1,40}?) (?:texts|messages|e-?mails|writes|replies|answers)(?: to)?(?: me)?(?: back)?$APP",
        Event.Kind.ARRIVE to "i(?:'m| am| get| arrive| come| reach)(?: back)?(?: at| to| in)? $AT",
        Event.Kind.LEAVE to "i(?:'m leaving| leave| get off| head out of) $AT",
        Event.Kind.PLUGGED to "(?:i (?:plug in|charge|start charging) (?:my|the) phone|(?:my|the) phone (?:is|starts) charging)",
        Event.Kind.LOW to "(?:my |the )?(?:phone(?:'s)? )?battery (?:is|gets|runs|is running) low",
    )
    private val first = conditions.map { (kind, words) -> kind to Regex("^$WHEN $words(?:, ?(?:then )?| (?:then )?(?=(?:$VERBS)\\b))(.{3,300})$", any) }
    private val after = conditions.map { (kind, words) -> kind to Regex("^(.{3,300}?),? $WHEN $words$", any) }
    private val now = Regex("^(?:please )?(?:(?:reply|respond|write|note|remember|e-?mail)\\b|(?:take|make|save|add) (?:a |down a )?(?:quick )?note\\b|(?:tell|message) (?!me\\b)|text .{1,40}? (?:that|saying)\\b)", any)
    private val question = Regex("^(?:what|how|why|who|where|which|should|do|does|did|is|are|am|can|could|will|would)\\b", any)
    private val reads = Regex("^(?:please )?(?:read (?:it|that|them|the (?:message|text|email))(?: to me| out| aloud| out loud)*|(?:tell|notify|alert) me(?: (?:about it|what (?:it|they|he|she) (?:says?|said|wrote)))?|let me know(?: about it)?|say it)$", any)

    /** Null unless it plainly says when and what. */
    fun parse(said: String): Timed? {
        val text = said.trim().trimEnd('.', '!', '?').replace('’', '\'').replace(Regex("\\s+"), " ")
        for ((kind, words) in first) words.matchEntire(text)?.groupValues?.let { return make(kind, it[1], it.subList(2, it.size - 1), it.last()) }
        // "Text Mom that I'll call when I get home" is a message to send now, and the ending belongs to it.
        if (Rules.understand(text) is Spoken.Text || now.containsMatchIn(text)) return null
        for ((kind, words) in after) words.matchEntire(text)?.groupValues?.let { return make(kind, it[2], it.drop(3), it[1]) }
        return null
    }

    private fun make(kind: Event.Kind, lead: String, found: List<String>, action: String): Timed? {
        val ask = action.trim(' ', ',').replaceFirstChar(Char::uppercase); if (question.containsMatchIn(ask) || ' ' !in ask) return null
        val place = found.firstOrNull().orEmpty().lowercase().let { if (it == "home") "home" else "work" }
        val moving = kind == Event.Kind.ARRIVE || kind == Event.Kind.LEAVE; val repeats = lead.lowercase() in listOf("every time", "whenever")
        // "When I get home, remind me to call Mom" is about today. "When Sam texts, read it to me" is a standing wish.
        val once = !repeats && (moving || "next" in lead.lowercase())
        val event = if (kind == Event.Kind.MESSAGE) Event(kind, who = found[0].replace(Regex("^(?:somebody|someone|anybody|anyone)$", any), "").trim(), app = found.getOrElse(1) { "" }.trim(), once = once) else Event(kind, place = if (moving) place else "", once = once)
        val read = reads.matches(ask)
        if (read && kind != Event.Kind.MESSAGE) return null
        return Timed(0, if (read) READ else ask, LocalTime.MIDNIGHT, emptySet(), null, event = event)
    }

    /** What still has to be set up before this can work, or nothing. */
    fun trouble(context: Context, event: Event): String = when (event.kind) {
        Event.Kind.MESSAGE -> if (!Notices.allowed(context) || Store.noticeApps.isEmpty()) " To notice messages, I need notifications turned on in Settings, and the messaging app picked there." else ""
        Event.Kind.ARRIVE, Event.Kind.LEAVE -> (if (event.place !in Memory.places) " When you're there, say \"this is ${event.place}\" so I know where it is." else "") + if (Places.allowed(context)) "" else " I also need location allowed all the time. It's in Settings, under Location."
        else -> ""
    }

    fun noticed(context: Context, notice: Notice) { if (notice.message) main.post { waiting(Event.Kind.MESSAGE).filter { fits(it.event!!, notice) }.forEach { start(context, it, notice) } } }
    /** Call on the main thread. */
    fun happened(context: Context, kind: Event.Kind, place: String = "") = waiting(kind).filter { it.event!!.place == place }.forEach { start(context, it, null) }
    private fun waiting(kind: Event.Kind) = Tasks.all.filter { it.on && it.event?.kind == kind }

    /** Whole words only, so "Sam" isn't "Samantha". */
    fun fits(event: Event, notice: Notice): Boolean {
        val has = { all: String, part: String -> " ${Rules.simple(part)} " in " ${Rules.simple(all)} " }
        return (event.who.isEmpty() || has(notice.from, event.who)) && (event.app.isEmpty() || has(notice.app, event.app))
    }

    private fun start(context: Context, task: Timed, notice: Notice?) {
        if (Store.paused) return
        if (task.ask == READ && notice != null) {
            val open = !context.getSystemService(KeyguardManager::class.java).isDeviceLocked || Lookup.Kind.NOTICES in Store.whileLocked
            val said = Notices.aloud(notice); Notices.told(notice); Chat.add(false, said); Tasks.fired(task)
            return Speaker.say(context, if (open) said else "You have a new message.")
        }
        val now = SystemClock.elapsedRealtime()
        if (now - (ran[task.id] ?: -PAUSE_MS) < PAUSE_MS) return
        ran[task.id] = now; Tasks.fired(task); Tasks.go(context, task)
    }

    /** Several messages in a row start the task once. */
    private const val PAUSE_MS = 60_000L
}

/** Home and work, kept with the encrypted memory. Android itself watches for them, so the app doesn't track the phone. */
object Places {
    private const val NEAR_M = 200f
    private var watched = emptySet<String>()
    private var since = 0L

    fun fine(context: Context) = Setup.has(context, Manifest.permission.ACCESS_FINE_LOCATION)
    fun always(context: Context) = Setup.has(context, Manifest.permission.ACCESS_BACKGROUND_LOCATION)
    fun allowed(context: Context) = fine(context) && always(context)
    private fun manager(context: Context) = context.getSystemService(LocationManager::class.java)

    /** Blocks for a few seconds. */
    @SuppressLint("MissingPermission")
    fun save(context: Context, name: String): String {
        if (!fine(context)) throw Refused("I need your exact location for that. Allow it in my Settings, under Location.")
        val found = CompletableFuture<Location?>(); val cancel = CancellationSignal()
        val from = listOf(LocationManager.FUSED_PROVIDER, LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER).firstOrNull { try { manager(context).isProviderEnabled(it) } catch (_: Exception) { false } } ?: throw Refused("Location is off on this phone.")
        val at = try { manager(context).getCurrentLocation(from, cancel, { it.run() }) { found.complete(it) }; found.get(12, TimeUnit.SECONDS) } catch (_: Exception) { cancel.cancel(); null }
        if (at == null || at.accuracy > NEAR_M) throw Refused("I couldn't get an exact enough location. Try again near a window.")
        Memory.place(name, at.latitude, at.longitude)
        Handler(Looper.getMainLooper()).post { watched = emptySet(); watch(context) }
        return "OK, I'll remember this as $name." + if (always(context)) "" else " To notice when you arrive or leave, also allow location all the time in my Settings."
    }

    private fun intent(context: Context, name: String) = PendingIntent.getBroadcast(context, if (name == "home") 91 else 92, Intent(context, TaskReceiver::class.java).setAction(MOVED).putExtra("place", name),
        // Android adds whether the phone came or went, so this one has to be changeable. It can only reach this app.
        PendingIntent.FLAG_MUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)

    /** Watches only the places a task needs. Call on the main thread. */
    @SuppressLint("MissingPermission")
    fun watch(context: Context, again: Boolean = false) {
        val known = Memory.places
        val wanted = if (!allowed(context)) emptySet() else Tasks.all.filter { it.on }.mapNotNull { it.event?.place?.ifEmpty { null } }.filter { it in known }.toSet()
        if (wanted == watched && !again) return
        for (name in listOf("home", "work")) manager(context).removeProximityAlert(intent(context, name))
        since = SystemClock.elapsedRealtime()
        val last = listOf(LocationManager.FUSED_PROVIDER, LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER).mapNotNull { if (!fine(context)) null else try { manager(context).getLastKnownLocation(it) } catch (_: Exception) { null } }.maxByOrNull { it.elapsedRealtimeNanos }
        Store.inside = wanted.filter { name -> val (latitude, longitude) = known.getValue(name); last != null && FloatArray(1).also { Location.distanceBetween(last.latitude, last.longitude, latitude, longitude, it) }[0] < NEAR_M }.toSet()
        wanted.forEach { name -> val (latitude, longitude) = known.getValue(name); manager(context).addProximityAlert(latitude, longitude, NEAR_M, -1, intent(context, name)) }
        watched = wanted
    }

    fun moved(context: Context, name: String, came: Boolean) {
        val was = name in Store.inside
        Store.inside = if (came) Store.inside + name else Store.inside - name
        // Right after the watch starts, Android reports a phone that's already there. That isn't arriving.
        if (came && !was && SystemClock.elapsedRealtime() - since > 90_000) Events.happened(context, Event.Kind.ARRIVE, name)
        if (!came && was) Events.happened(context, Event.Kind.LEAVE, name)
    }

    const val MOVED = "moved"
}
