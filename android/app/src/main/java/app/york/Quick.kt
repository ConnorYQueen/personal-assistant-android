package app.york

import android.content.Context
import android.os.SystemClock
import android.text.format.DateFormat
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * Everyday questions the phone answers itself, which saves the seconds a model needs.
 * Only whole, plain questions match. Anything with more to it goes to the agent or the model as before.
 */
object Quick {
    enum class What { TIME, DATE, WHERE, WEATHER, CALENDAR, CALLER, RUNDOWN, PACKAGES, BILLS }
    class Found(val what: What, val text: String)

    private const val DAY = "(?:monday|tuesday|wednesday|thursday|friday|saturday|sunday)"
    private const val WHEN = "(?: (?:outside|out|here|right now|now|currently|like|today|tonight|the day after tomorrow|tomorrow|this week|this weekend|next week|(?:on |this )?$DAY))*"
    /** Words after "in" or "for" that are not places: "hot in here", "in celsius", "in two hours", "in July". */
    private const val NOT_PLACES = "(?:the|a|an|my|our|your|this|that|these|those|next|about|around|general|here|there|celsius|fahrenheit|degrees|half|few|one|two|three|four|five|six|seven|eight|nine|ten|eleven|twelve|january|february|march|april|may|june|july|august|september|october|november|december|spring|summer|fall|autumn|winter|today|tonight|tomorrow|now|later|me|us|$DAY)"
    private const val PLACE = "(?: (?:in|for) (?!$NOT_PLACES\\b)(\\p{L}[\\p{L} ]{1,40}?))?"
    private val lead = Regex("^(?:(?:hey|ok|okay|so|and|um|uh|please|now|then|can you|could you|would you|will you|tell me|do you know|check|let me know|give me|show me) )+")
    private val time = Regex("(?:what time is it|what time it is|whats the time|what is the time|what the time is|the time)(?: here| right now| now)*")
    private val date = Regex("(?:whats|what is) (?:todays date|the date(?: today)?|today)|what (?:day|date) (?:is it|is today|it is)(?: today)?|todays date")
    private val where = Regex("where am i(?: right now| now| at)*|what (?:city|town) (?:am i in|im in|i am in)(?: right now| now)?|(?:whats|what is) my (?:current )?location")
    private val weather = listOf("(?:whats |what is |hows |how is |what will )?(?:the |todays )?(?:weather|forecast|temperature)(?: forecast| report)?(?: going to be| be)?", "how (?:hot|cold|warm) (?:is it|will it be|is it going to be)",
        "(?:is it|will it|will it be|is it going to|is it going to be) (?:rain|raining|rainy|snow|snowing|snowy|sunny|hot|cold|warm)", "(?:do|will) i need (?:an umbrella|a jacket|a coat)").map { Regex("$it$WHEN$PLACE$WHEN") }
    private val calendar = Regex("(?:(?:whats|what is|what do i have|do i have anything|is there anything) on (?:my|the) (?:calendar|schedule|agenda)|(?:whats )?my (?:schedule|agenda)|do i have (?:anything|any (?:meetings|events|appointments|plans)|plans)(?: on my (?:calendar|schedule))?)(?: for)?$WHEN")
    private val caller = Regex("(?:whos|who is|who was|who) (?:that |this |just )?(?:calling|called|phoning|ringing)(?: me| it| my phone| us)?(?: right now| now| just now)?|(?:whos|who is) (?:on the phone|this call from|that call from)|who was that call(?: from)?")
    private val rundown = Regex("(?:whats |what is )?(?:my |the |a |todays )?(?:morning |daily |day )?(?:rundown|briefing|brief)(?: (?:for|of) (?:today|the day))?|(?:brief|catch) me(?: up)?|good morning|(?:whats|what is|how does|hows) my day(?: look(?:ing)?)?(?: like)?(?: today)?|start my day")
    private val packages = Regex("(?:wheres|where is|where are|track|any news on|(?:whats|what is) the status of) my (?:packages?|parcels?|deliver(?:y|ies)|orders?)|(?:do i have |are there |am i expecting )?any (?:packages|parcels|deliveries)(?: coming| arriving)?(?: today| tomorrow| this week)?|what (?:packages|deliveries) (?:are coming|do i have coming|am i expecting)|whats (?:being delivered|arriving)(?: today)?")
    private val bills = Regex("(?:what|which|any|do i have any|are there any) bills?(?: (?:are|is|do i have|coming))?(?: up)?(?: due)?(?: soon| today| tomorrow| this week| this month)?|(?:whats|when are|when is) my (?:next )?bills?(?: due)?|(?:show|tell) me my bills")
    private val more = Regex("(?:what|how) about (.+)")
    private val inPlace = Regex(".*?$PLACE$WHEN")

    private var last: What? = null
    private var lastAt = 0L

    /** Null unless the whole question is one of these. Call on the main thread. */
    fun find(asked: String): Found? {
        val said = Rules.simple(asked).replace(lead, "")
        val what = sort(said)
        if (what != null) return Found(what, said).also { last = what; lastAt = SystemClock.elapsedRealtime() }
        // "What about tomorrow?" soon after the weather is about the weather.
        val rest = more.matchEntire(said)?.groupValues?.get(1)?.takeIf { SystemClock.elapsedRealtime() - lastAt < 120_000 } ?: return null
        val whole = when (last) { What.WEATHER -> "whats the weather $rest"; What.CALENDAR -> "whats on my calendar $rest"; else -> return null }
        return sort(whole)?.let { lastAt = SystemClock.elapsedRealtime(); Found(it, whole) }
    }

    /** Something else was asked, so "what about tomorrow" is no longer about this. */
    fun forget() { last = null }

    private fun sort(said: String): What? = when {
        time.matches(said) -> What.TIME
        date.matches(said) -> What.DATE
        where.matches(said) -> What.WHERE
        caller.matches(said) -> What.CALLER
        weather.any { it.matches(said) } -> What.WEATHER
        calendar.matches(said) -> What.CALENDAR
        rundown.matches(said) -> What.RUNDOWN
        packages.matches(said) -> What.PACKAGES
        bills.matches(said) -> What.BILLS
        else -> null
    }

    /** The place named in a question about the weather, if there is one. */
    fun place(text: String): String? = inPlace.matchEntire(Rules.simple(text))?.groupValues?.get(1)?.trim()?.ifEmpty { null }

    /** Whether this may be answered now. A locked phone gives only the time and what the owner chose, since anyone nearby can ask. */
    fun may(context: Context, what: What, locked: Boolean): Boolean = when (what) {
        What.TIME, What.DATE -> true
        What.WHERE, What.RUNDOWN -> !locked
        // With nothing kept, the agent can still look in the apps.
        What.PACKAGES -> !locked && (HeadsUp.tracked(bills = false) != null || !Status.canThink)
        What.BILLS -> !locked && (HeadsUp.tracked(packages = false) != null || !Status.canThink)
        // The lock screen already shows who is calling, but not who called before.
        What.CALLER -> !locked || Calls.number != null
        What.WEATHER -> !locked || Lookup.Kind.WEATHER in Store.whileLocked
        What.CALENDAR -> if (locked) Lookup.Kind.CALENDAR in Store.whileLocked else Setup.has(context, android.Manifest.permission.READ_CALENDAR)
    }

    /** Blocks, so never call it on the main thread. */
    fun answer(context: Context, found: Found, now: ZonedDateTime = ZonedDateTime.now()): String = when (found.what) {
        What.TIME -> "It's ${now.format(DateTimeFormatter.ofPattern(if (DateFormat.is24HourFormat(context)) "HH:mm" else "h:mm a", Locale.US))}."
        What.DATE -> "It's ${now.format(DateTimeFormatter.ofPattern("EEEE, MMMM d, yyyy", Locale.US))}."
        What.WHERE -> Here.place(context)?.let { if (it.name.isEmpty()) "I have your location, but I couldn't look up the city's name." else (if (System.currentTimeMillis() - Store.hereAt > 3_600_000) "I last saw this phone in or near " else "You're in or near ") + "${it.name.substringBeforeLast(',')}." } ?: throw Refused(Lookup.nowhere(context))
        What.CALLER -> if (!Calls.allowed(context)) throw Refused("I can't see your calls yet. Allow it in my Settings, under Alerts.") else (Calls.current(context) ?: Calls.last(context))?.let(Calls::say) ?: "Nobody has called."
        What.WEATHER -> Lookup.weather(context, found.text)
        What.RUNDOWN -> HeadsUp.rundown(context)
        What.PACKAGES -> HeadsUp.tracked(bills = false) ?: "I haven't seen any packages in your notifications."
        What.BILLS -> HeadsUp.tracked(packages = false) ?: "I haven't seen any bills in your notifications."
        What.CALENDAR -> Lookup.agenda(context, found.text)
    }
}
