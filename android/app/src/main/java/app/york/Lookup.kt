package app.york

import android.Manifest
import android.content.ContentUris
import android.content.Context
import android.provider.CalendarContract.Instances
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.time.temporal.TemporalAdjusters
import java.util.Locale
import java.util.concurrent.TimeUnit
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject

/**
 * Questions the phone can answer without opening an app, so they also work while it's locked.
 * Android keeps every app's screen behind the lock, and anyone nearby can talk to a locked phone. So each of these
 * is off until the owner turns it on, and a locked request never reaches the agent on the VPS or anything else.
 */
object Lookup {
    enum class Kind(val label: String, val note: String) {
        CALENDAR("Calendar", "What's coming up, from the calendars on this phone. Timed tasks can use it too"),
        WEATHER("Weather", "Now and the next week"),
        SEARCH("Web search", "General questions, looked up with your phone's browser"),
        NOTICES("Notifications", "Reads out new ones from the apps you picked. Timed tasks can use them too"),
        NOTES("Notes and reminders", "Saves new ones. Reading them needs an unlock"),
    }

    class Event(val title: String, val place: String, val start: Long, val end: Long, val allDay: Boolean)
    class Days(val from: LocalDate, val count: Int, val label: String)

    private val calendarWords = Regex("\\b(?:calendars?|agenda|schedules?|appointments?|meetings?|events?|am i (?:free|busy)|do i have (?:anything|plans|something)|my (?:day|plans|week|weekend))\\b")
    private val weatherWords = Regex("\\b(?:weather|forecast|temperature|rain(?:ing|y)?|snow(?:ing|y)?|umbrella|sunny|(?:hot|cold|warm|windy|humid) (?:outside|out|today|tonight|tomorrow|now)|how (?:hot|cold|warm|windy))\\b")
    /** Requests to do something, or about the owner's own things, are not general questions. The model couldn't answer them anyway, because it's given nothing but the question. */
    private val personal = Regex("\\b(?:my|mine|our|ours)\\b|\\b(?:where am i|(?:city|town|state|country) (?:am i|im|i am))\\b|^(?:please )?(?:text|message|email|call|buy|order|pay|send|post|delete|remind|open|unlock|turn|read|check|play|set|start|stop|take|share|log|sign)\\b")

    fun kind(text: String): Kind? {
        val said = Rules.simple(text)
        return when {
            Regex("^(?:please )?(?:add|create|make|put|move|cancel|delete|change|reschedule|book|set up|invite|accept|decline)\\b").containsMatchIn(said) -> null
            weatherWords.containsMatchIn(said) && !Regex("\\bmy calendar\\b").containsMatchIn(said) -> Kind.WEATHER
            calendarWords.containsMatchIn(said) && (Regex("\\b(?:my|i|im)\\b").containsMatchIn(said) || Regex("\\b(?:calendar|agenda|todays schedule|tomorrows schedule)\\b").containsMatchIn(said)) -> Kind.CALENDAR
            personal.containsMatchIn(said) -> null
            else -> Kind.SEARCH
        }
    }

    /** The answer for a locked phone. Blocks, so never call it on the main thread. */
    fun answer(context: Context, text: String, live: () -> Boolean, search: (String, () -> Boolean) -> String): String {
        val kind = kind(text)?.takeIf { it in Store.whileLocked } ?: throw Refused(LOCKED)
        return when (kind) {
            Kind.CALENDAR -> agenda(context, text)
            Kind.WEATHER -> weather(context, text)
            Kind.SEARCH -> search(text, live)
            Kind.NOTICES, Kind.NOTES -> throw Refused(LOCKED)
        }
    }

    const val LOCKED = "Unlock the phone first, then ask again."

    /** The days a question is about. */
    fun days(text: String, today: LocalDate): Days {
        val said = Rules.simple(text)
        val weekday = DayOfWeek.entries.firstOrNull { Regex("\\b${it.name.lowercase()}s?\\b").containsMatchIn(said) }
        return when {
            Regex("\\bday after tomorrow\\b").containsMatchIn(said) -> Days(today.plusDays(2), 1, "the day after tomorrow")
            Regex("\\btomorrow\\b").containsMatchIn(said) -> Days(today.plusDays(1), 1, "tomorrow")
            weekday != null -> Days(today.with(TemporalAdjusters.nextOrSame(weekday)), 1, "on ${weekday.getDisplayName(TextStyle.FULL, Locale.US)}")
            Regex("\\bnext week\\b").containsMatchIn(said) -> Days(today.with(TemporalAdjusters.next(DayOfWeek.MONDAY)), 7, "next week")
            Regex("\\bweekend\\b").containsMatchIn(said) -> if (today.dayOfWeek == DayOfWeek.SUNDAY) Days(today, 1, "this weekend") else Days(today.with(TemporalAdjusters.nextOrSame(DayOfWeek.SATURDAY)), 2, "this weekend")
            Regex("\\bweek\\b").containsMatchIn(said) -> Days(today, 7, "in the next 7 days")
            Regex("\\b(?:next|coming up|upcoming)\\b").containsMatchIn(said) -> Days(today, 30, "coming up")
            else -> Days(today, 1, "today")
        }
    }

    fun events(context: Context, from: LocalDate, count: Int, zone: ZoneId = ZoneId.systemDefault()): List<Event> {
        if (!Setup.has(context, Manifest.permission.READ_CALENDAR)) throw Refused("${Store.name} can't see the calendar yet. The owner can allow it in Settings under Apps.")
        val begin = from.atStartOfDay(zone).toInstant().toEpochMilli(); val end = from.plusDays(count.toLong()).atStartOfDay(zone).toInstant().toEpochMilli()
        // All-day events are kept in UTC, so look a day wider and then compare dates.
        val day = TimeUnit.DAYS.toMillis(1)
        val address = Instances.CONTENT_URI.buildUpon().also { ContentUris.appendId(it, begin - day); ContentUris.appendId(it, end + day) }.build()
        val found = ArrayList<Event>()
        context.contentResolver.query(address, arrayOf(Instances.TITLE, Instances.EVENT_LOCATION, Instances.BEGIN, Instances.END, Instances.ALL_DAY), "${Instances.VISIBLE} = 1 AND (${Instances.SELF_ATTENDEE_STATUS} IS NULL OR ${Instances.SELF_ATTENDEE_STATUS} != ${android.provider.CalendarContract.Attendees.ATTENDEE_STATUS_DECLINED})", null, "${Instances.BEGIN} ASC")?.use {
            while (it.moveToNext()) found += Event(it.getString(0).orEmpty().ifBlank { "Untitled event" }.take(120), it.getString(1).orEmpty().take(120), it.getLong(2), it.getLong(3), it.getInt(4) == 1)
        } ?: throw Refused("The phone's calendar didn't answer.")
        return found.filter { event ->
            val own = if (event.allDay) ZoneOffset.UTC else zone
            val first = Instant.ofEpochMilli(event.start).atZone(own).toLocalDate(); val last = Instant.ofEpochMilli(maxOf(event.start, event.end - 1)).atZone(own).toLocalDate()
            first < from.plusDays(count.toLong()) && last >= from
        }.distinctBy { Triple(it.title, it.start, it.end) }
    }

    fun agenda(context: Context, text: String): String {
        val zone = ZoneId.systemDefault(); val days = days(text, LocalDate.now(zone))
        val now = System.currentTimeMillis()
        return say(events(context, days.from, days.count, zone).filter { it.allDay || it.end > now }, days, zone)
    }

    fun say(events: List<Event>, days: Days, zone: ZoneId): String {
        if (events.isEmpty()) return "Nothing on your calendar ${days.label}."
        val shown = events.take(if (days.count == 30) 3 else 6)
        val list = shown.joinToString("; ") { event ->
            val at = Instant.ofEpochMilli(event.start).atZone(if (event.allDay) ZoneOffset.UTC else zone)
            val on = if (days.count == 1) "" else if (days.count > 7) at.format(DateTimeFormatter.ofPattern("EEEE, MMMM d", Locale.US)) + ", " else at.format(DateTimeFormatter.ofPattern("EEEE", Locale.US)) + ", "
            on + (if (event.allDay) "all day" else at.format(DateTimeFormatter.ofPattern(if (at.minute == 0) "h a" else "h:mm a", Locale.US))) + ", " + event.title
        }
        return "You have ${events.size} ${if (events.size == 1) "event" else "events"} ${days.label}: $list." + if (events.size > shown.size) " And ${events.size - shown.size} more." else ""
    }

    /** For the agent, which gets the events themselves. */
    fun list(context: Context, params: JSONObject): JSONObject {
        val zone = ZoneId.systemDefault()
        val from = try { params.optString("from").ifBlank { null }?.let(LocalDate::parse) ?: LocalDate.now(zone) } catch (_: java.time.DateTimeException) { throw Refused("The date must be YYYY-MM-DD.") }
        val query = Rules.simple(params.optString("query"))
        val all = events(context, from, params.optInt("days", 7).coerceIn(1, 60), zone).filter { query.isEmpty() || query in Rules.simple(it.title) || query in Rules.simple(it.place) }
        return JSONObject().put("events", JSONArray(all.take(80).map { event ->
            val own = if (event.allDay) ZoneOffset.UTC else zone; val time = { at: Long -> Instant.ofEpochMilli(at).atZone(own).let { if (event.allDay) it.toLocalDate().toString() else it.toLocalDateTime().withNano(0).toString() } }
            JSONObject().put("title", event.title).put("start", time(event.start)).put("end", time(event.end)).put("allDay", event.allDay).apply { if (event.place.isNotBlank()) put("place", event.place) }
        })).put("timeZone", zone.id).put("more", maxOf(0, all.size - 80))
    }

    /** Where the weather is for. The name is empty if only the position is known. */
    class Place(val name: String, val latitude: Double, val longitude: Double, val country: String = "")

    fun places(name: String): List<Place> = get("https://geocoding-api.open-meteo.com/v1/search", "name" to name.trim().take(80), "count" to "6", "language" to "en").optJSONArray("results")?.let { all ->
        (0 until all.length()).map { all.getJSONObject(it) }.map { Place(listOf(it.optString("name"), it.optString("admin1"), it.optString("country_code")).filter(String::isNotBlank).distinct().joinToString(", "), it.getDouble("latitude"), it.getDouble("longitude"), it.optString("country")) }
    }.orEmpty()

    fun nowhere(context: Context) = if (Here.allowed(context)) "I couldn't find out where this phone is. Check that Location is turned on." else "I don't know where you are yet. Allow it in my Settings, under Location."

    /** "miami florida" is searched as "miami", and Florida picks which one. */
    fun named(name: String, search: (String) -> List<Place> = ::places): Place {
        val words = name.split(' ')
        for (count in words.size downTo 1) {
            val rest = words.drop(count).joinToString(" "); val found = search(words.take(count).joinToString(" "))
            found.firstOrNull { rest.isEmpty() || rest in Rules.simple(it.name.substringAfter(',', "") + " " + it.country) }?.let { return it }
        }
        throw Refused("I couldn't find a place called $name.")
    }

    /** For the place in the question, else where the phone is, else the city chosen in Settings. */
    /** When it was last raining in an answer the owner got. Nothing is looked up just for the character. */
    @Volatile private var wetAt = 0L
    val wet get() = System.currentTimeMillis() - wetAt in 0..2 * 3_600_000L
    fun weather(context: Context, text: String): String {
        val place = Quick.place(text)?.let { named(it) }
            // Anyone nearby can ask a locked phone, so it gives away where it is only if the owner agreed to that.
            ?: (if (context.getSystemService(android.app.KeyguardManager::class.java).isDeviceLocked && !Store.lockedHere) Store.place ?: throw Refused("Unlock the phone, or choose a place for the weather in Settings, under While locked.") else null)
            ?: Here.place(context) ?: Store.place ?: throw Refused(nowhere(context))
        val fahrenheit = Locale.getDefault().country in setOf("US", "BS", "BZ", "KY", "LR", "PW", "FM", "MH")
        val said = get("https://api.open-meteo.com/v1/forecast", "latitude" to "${place.latitude}", "longitude" to "${place.longitude}", "current" to "temperature_2m,weather_code",
            "daily" to "weather_code,temperature_2m_max,temperature_2m_min,precipitation_probability_max", "forecast_days" to "14", "timezone" to "auto", "temperature_unit" to if (fahrenheit) "fahrenheit" else "celsius")
        return forecast(said, days(text, LocalDate.parse(said.getJSONObject("current").getString("time").take(10))), place.name.substringBefore(',').ifEmpty { "your area" })
    }

    fun forecast(answer: JSONObject, days: Days, place: String): String {
        val now = answer.getJSONObject("current"); val daily = answer.getJSONObject("daily"); val dates = daily.getJSONArray("time")
        val first = (0 until dates.length()).firstOrNull { dates.getString(it) == days.from.toString() } ?: throw Refused("The forecast doesn't reach that far.")
        fun degrees(from: JSONObject, name: String) = Math.round(from.getDouble(name))
        fun day(at: Int): String {
            val rain = daily.getJSONArray("precipitation_probability_max").optInt(at, 0)
            return "${sky(daily.getJSONArray("weather_code").optInt(at, -1))}, high ${Math.round(daily.getJSONArray("temperature_2m_max").getDouble(at))}, low ${Math.round(daily.getJSONArray("temperature_2m_min").getDouble(at))}" + if (rain >= 20) ", $rain percent chance of rain or snow" else ""
        }
        if (days.label == "today") wetAt = if (now.optInt("weather_code", -1).let { it in 51..67 || it in 80..82 || it in 95..99 }) System.currentTimeMillis() else 0L
        if (days.count == 1) return (if (days.label == "today") "It's ${degrees(now, "temperature_2m")} degrees and ${sky(now.optInt("weather_code", -1))} in $place. Today: " else "In $place ${days.label}: ") + day(first) + "."
        return "In $place: " + (first until minOf(first + minOf(days.count, 7), dates.length())).joinToString("; ") { LocalDate.parse(dates.getString(it)).dayOfWeek.getDisplayName(TextStyle.FULL, Locale.US) + ", " + day(it) } + "."
    }

    private fun sky(code: Int) = when (code) {
        0 -> "clear"; 1 -> "mostly clear"; 2 -> "partly cloudy"; 3 -> "cloudy"; 45, 48 -> "foggy"; in 51..57 -> "drizzle"; in 61..67 -> "rain"
        in 71..77 -> "snow"; in 80..82 -> "rain showers"; 85, 86 -> "snow showers"; in 95..99 -> "thunderstorms"; else -> "mixed"
    }

    private fun get(address: String, vararg query: Pair<String, String>): JSONObject {
        val url = address.toHttpUrl().newBuilder().apply { query.forEach { (name, value) -> addQueryParameter(name, value) } }.build()
        val call = OpenApi.client.newCall(Request.Builder().url(url).build()); call.timeout().timeout(12, TimeUnit.SECONDS)
        try { call.execute().use { if (!it.isSuccessful) throw java.io.IOException("${it.code}"); return JSONObject(it.body!!.string()) } }
        catch (_: java.io.IOException) { throw Refused("The weather service didn't answer. Check the internet connection.") }
        catch (_: org.json.JSONException) { throw Refused("The weather service sent something unreadable.") }
    }
}
