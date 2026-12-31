package app.york

import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.util.Locale
import org.json.JSONArray
import org.json.JSONObject

/** Something to do at a set time. No days means it runs once, on date. */
data class Timed(val id: Int, val ask: String, val time: LocalTime, val days: Set<DayOfWeek>, val date: LocalDate?, val on: Boolean = true, val last: String = "", val event: Event? = null) {
    /** The first time after now that this should run, or null if there isn't one. */
    fun next(now: ZonedDateTime): ZonedDateTime? =
        if (event != null) null
        else if (days.isEmpty()) moments(now.zone).firstOrNull { it > now }
        else (0L..7L).map { now.toLocalDate().plusDays(it) }.filter { it.dayOfWeek in days }.map { it.atTime(time).atZone(now.zone) }.firstOrNull { it > now }

    /** When a one-time task is due. There are two answers for a time that happens twice as the clocks go back. */
    fun moments(zone: java.time.ZoneId): List<ZonedDateTime> = date?.atTime(time)?.atZone(zone)?.let { listOf(it.withEarlierOffsetAtOverlap(), it.withLaterOffsetAtOverlap()) }.orEmpty()

    fun whenText(): String {
        if (event != null) return event.text()
        val at = "at ${Timing.clock(time)}"
        val short = { day: DayOfWeek -> day.getDisplayName(TextStyle.SHORT, Locale.ENGLISH) }
        return when {
            days.isEmpty() -> "Once, ${date?.format(DateTimeFormatter.ofPattern(if (date.isAfter(LocalDate.now().plusDays(180))) "EEE, MMM d, yyyy" else "EEE, MMM d", Locale.ENGLISH))} $at"
            days.size == 7 -> "Every day $at"
            days == Timing.WEEKDAYS -> "Weekdays $at"
            days == Timing.WEEKEND -> "Weekends $at"
            else -> "${days.sorted().joinToString { short(it) }} $at"
        }
    }

    /** What will happen when it runs, so a request that can't work is clear before the time comes. */
    fun effect(): String = Timing.tidy(ask).let { ask -> when (val does = Rules.understand(ask)) {
        is Spoken.Play -> "Plays ${does.song}${does.artist?.let { " by $it" }.orEmpty()} in Spotify."
        is Spoken.Text -> "Texts ${does.to}. It asks you before the first one."
        is Spoken.Music, Spoken.Stop -> "Controls the music, even while the phone is locked."
        is Spoken.Ask -> if (Timing.reminder(ask) != null) "Sends you a reminder." else problem().trim().ifEmpty { "Passed to the AI model or agent when it's time." }
    } }

    /** Empty unless this needs a model and there isn't one. */
    fun problem(): String = if (ask == Events.READ) "" else if (Rules.understand(ask) is Spoken.Ask && Timing.reminder(ask) == null && Rules.song(ask) == null && !Status.canThink) " This one needs an AI model, and none is ready. Choose one in Settings under Runs on." else ""

    fun json(): JSONObject = JSONObject().put("id", id).put("ask", ask).put("time", time.toString()).put("days", JSONArray(days.sorted().map { it.value })).put("date", date?.toString() ?: "").put("on", on).put("last", last).put("event", event?.json())

    companion object {
        fun from(json: JSONObject) = Timed(json.getInt("id"), json.getString("ask"), LocalTime.parse(json.getString("time")), json.getJSONArray("days").let { list -> (0 until list.length()).map { DayOfWeek.of(list.getInt(it)) }.toSet() },
            json.optString("date").ifEmpty { null }?.let(LocalDate::parse), json.optBoolean("on"), json.optString("last"), json.optJSONObject("event")?.let(Event::from))
    }
}

/** Understands times said in plain English, on the phone and without a model. */
object Timing {
    val WEEKDAYS = DayOfWeek.entries.take(5).toSet()
    val WEEKEND = DayOfWeek.entries.drop(5).toSet()
    fun clock(time: LocalTime): String = time.format(DateTimeFormatter.ofPattern("h:mm a", Locale.ENGLISH))

    /** What to do when the time has come but the owner only asked to be told. */
    private val reminder = Regex("^remind me (?:to |that |about )?(.+)$", RegexOption.IGNORE_CASE)
    fun reminder(ask: String): String? = reminder.matchEntire(ask.trim())?.groupValues?.get(1)

    /** Adds the missing "Play" to a song, so "Redbone by Childish Gambino" plays it. */
    fun tidy(ask: String): String = if (reminder(ask) == null && Rules.songBy(ask) != null) "Play $ask" else ask

    /**
     * Finds a time at the start ("every weekday at 8 play jazz") or, when it can't be mistaken for a part of the
     * request, at the end ("play jazz every day at 8"). "Text Sam saying dinner at 8" is a text, not a timed task.
     */
    fun parse(said: String, now: ZonedDateTime): Timed? {
        val words = said.trim().trimEnd('.', '!', '?', ' ').split(Regex("\\s+"))
        for (count in minOf(words.size - 1, LONGEST) downTo 2) {
            val found = read(words.take(count).joinToString(" "), now) ?: continue
            if (found === PAST) throw Refused(GONE)
            return task(words.drop(count).joinToString(" "), found)
        }
        val whole = words.joinToString(" ")
        if (Rules.understand(whole) is Spoken.Text) return null
        for (count in minOf(words.size - 1, LONGEST) downTo 2) {
            val found = read(words.takeLast(count).joinToString(" "), now) ?: continue
            val rest = words.dropLast(count).joinToString(" ")
            // Without this, "Play Redbone by Childish Gambino at 8 PM" would play now.
            val clear = found.days.isNotEmpty() || reminder(rest) != null || Rules.understand(rest).let { it is Spoken.Play || it is Spoken.Music } || Rules.songBy(rest) != null
            if (!clear) return null
            if (found === PAST) throw Refused(GONE)
            return task(rest, found)
        }
        return null
    }

    private const val GONE = "That time has already passed, so I didn't do anything."
    private class Found(val time: LocalTime, val days: Set<DayOfWeek>, val date: LocalDate?)

    /** A complete time that has already gone, so a shorter reading of the same words would be wrong. */
    private val PAST = Found(LocalTime.MIN, emptySet(), null)

    private fun task(rest: String, found: Found): Timed? {
        val ask = rest.trim(' ', ',', '.').replace(Regex("^(?:then |please |to )+", RegexOption.IGNORE_CASE), "").take(MAX_ASK)
        return if (ask.length < 3 && !ask.equals("play", true)) null else Timed(0, ask, found.time, found.days, found.date)
    }

    private const val DAY = "monday|tuesday|wednesday|thursday|friday|saturday|sunday"
    private val time = Regex("^(?:at )?(noon|midnight|(\\d{1,2})(?:[:.](\\d{2}))?(?: ?(am|pm)\\b| ?o'?clock\\b|(?![\\d:.])))(?: |$)")
    private val part = Regex("^(?:in the |at |this )?(morning|afternoon|evening|night)(?: |$)")
    private val each = Regex("^(?:every ?day|daily)(?: |$)")
    private val eachPart = Regex("^(?:every|each) (morning|afternoon|evening|night)(?: |$)")
    private val weekdays = Regex("^(?:(?:every|each) weekday|(?:on |every )?weekdays)(?: |$)")
    private val weekends = Regex("^(?:(?:every|each) weekend|(?:on |every )?weekends|on the weekend)(?: |$)")
    private val named = Regex("^(every |each |on |next |this )?((?:$DAY)s?(?:(?: and | )(?:$DAY)s?)*)(?: |$)")
    private val soon = Regex("^in (a|an|half an|\\d{1,3}) (minutes?|hours?)$")

    /** Reads a phrase that is nothing but a time, or gives null. */
    private fun read(phrase: String, now: ZonedDateTime): Found? {
        var left = phrase.lowercase().replace(",", " ").replace(Regex("\\b([ap])\\.? ?m\\b\\.?"), "$1m").replace(Regex("\\s+"), " ").trim()
        soon.matchEntire(left)?.let { match ->
            val (count, unit) = match.destructured
            val minutes = (if (count.startsWith("half")) 30 else (count.toIntOrNull() ?: 1) * if (unit.startsWith("hour")) 60 else 1).toLong()
            if (minutes < 1 || minutes > 24 * 60) return null
            // Rounded up to a whole minute, so it's never early.
            val at = now.plusMinutes(minutes).let { if (it.second > 0 || it.nano > 0) it.plusMinutes(1) else it }.withSecond(0).withNano(0)
            return Found(at.toLocalTime(), emptySet(), at.toLocalDate())
        }
        var hour: Int? = null; var minute = 0; var half: String? = null; var days = emptySet<DayOfWeek>(); var date: LocalDate? = null; var daypart: String? = null; var saidDay = false
        val today = now.toLocalDate()
        fun day(set: Set<DayOfWeek>, on: LocalDate?): Boolean { if (saidDay) return false; saidDay = true; days = set; date = on; return true }
        while (left.isNotEmpty()) {
            val match = eachPart.find(left)?.also { if (!day(DayOfWeek.entries.toSet(), null)) return null; daypart = it.groupValues[1] }
                ?: each.find(left)?.also { if (!day(DayOfWeek.entries.toSet(), null)) return null }
                ?: weekdays.find(left)?.also { if (!day(WEEKDAYS, null)) return null }
                ?: weekends.find(left)?.also { if (!day(WEEKEND, null)) return null }
                ?: Regex("^(today|tonight|tomorrow)(?: |$)").find(left)?.also {
                    if (!day(emptySet(), if (it.groupValues[1] == "tomorrow") today.plusDays(1) else today)) return null
                    if (it.groupValues[1] == "tonight") daypart = "night"
                }
                ?: named.find(left)?.also { found ->
                    val lead = found.groupValues[1].trim(); val list = found.groupValues[2]
                    val set = Regex(DAY).findAll(list).map { DayOfWeek.valueOf(it.value.uppercase()) }.toSet()
                    val repeats = lead in listOf("every", "each") || Regex("(?:$DAY)s\\b").containsMatchIn(list)
                    if (!repeats && set.size > 1) return null
                    if (!day(if (repeats) set else emptySet(), if (repeats) null else (if (lead == "next") 1L..7L else 0L..6L).map { today.plusDays(it) }.first { it.dayOfWeek in set })) return null
                }
                ?: part.find(left)?.also { if (daypart != null) return null; daypart = it.groupValues[1] }
                ?: time.find(left)?.also {
                    if (hour != null) return null
                    // A bare number is only a time after "at": "every day 8 songs" isn't one.
                    if (!it.value.startsWith("at ") && it.groupValues[2].isNotEmpty() && it.groupValues[3].isEmpty() && it.groupValues[4].isEmpty()) return null
                    when (it.groupValues[1]) { "noon" -> { hour = 12; half = "pm" }; "midnight" -> { hour = 12; half = "am" }; else -> { hour = it.groupValues[2].toInt(); minute = it.groupValues[3].toIntOrNull() ?: 0; half = it.groupValues[4].ifEmpty { null } } }
                } ?: return null
            left = left.substring(match.value.length).trim()
        }
        val said = hour ?: return null
        if (said > 23 || minute > 59 || (half != null && said !in 1..12)) return null
        if (daypart == null || said > 12 || said == 0) {
            if (half == null && said in 1..12 && !saidDay) {
                // "At 8" with nothing else means whichever 8 comes next.
                val soonest = listOf(said % 12, said % 12 + 12).map { LocalTime.of(it, minute) }.flatMap { at -> listOf(today, today.plusDays(1)).map { it.atTime(at).atZone(now.zone) } }.filter { it > now }.min()
                return Found(soonest.toLocalTime(), emptySet(), soonest.toLocalDate())
            }
        }
        val afternoon = when {
            half != null -> half == "pm"
            said > 12 || said == 0 -> null
            daypart == "morning" -> false
            daypart == "night" -> said in 5..11
            daypart != null -> true
            date == today -> now.toLocalTime() >= LocalTime.of(said % 12, minute) || said !in 7..11
            else -> said !in 7..11
        }
        val at = LocalTime.of(if (afternoon == null) said else said % 12 + if (afternoon) 12 else 0, minute)
        if (days.isNotEmpty()) return Found(at, days, null)
        // "Tonight at 1" is after midnight, so it falls on the next day.
        if (date == today && daypart == "night" && at.hour < 5) date = today.plusDays(1)
        var on = date ?: today
        if (!on.atTime(at).atZone(now.zone).isAfter(now)) on = if (date == null) today.plusDays(1) else if (named.containsMatchIn(phrase.lowercase().replace(",", " "))) on.plusDays(7) else if (Regex("\\b($DAY)\\b").containsMatchIn(phrase.lowercase())) on.plusDays(7) else return PAST
        return Found(at, emptySet(), on)
    }

    private const val LONGEST = 12
    const val MAX_ASK = 300
}
