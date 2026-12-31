package app.york

import android.app.Activity
import android.content.Context
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.ScrollView
import org.json.JSONObject

/**
 * Thirty real requests, run the same way on whatever the assistant runs on, so two setups can be compared.
 * None of them sends, buys, posts or deletes anything. Only times, costs and the owner's marks are saved, never the answers.
 */
object Trial {
    enum class Group(val label: String) { QUICK("Quick answers"), WEB("Looking things up"), APPS("Using your apps"), THINK("Conversation and thinking"), LONG("Longer jobs") }
    /** good: what counts as having worked. */
    class Ask(val id: String, val group: Group, val text: String, val good: String)
    val asks = listOf(
        Ask("battery", Group.QUICK, "What's my battery level?", "The right percentage"),
        Ask("weather", Group.QUICK, "Do I need an umbrella tomorrow?", "Tomorrow's forecast for where you are"),
        Ask("calendar", Group.QUICK, "What's on my calendar tomorrow?", "Your real events, or says there are none"),
        Ask("missed", Group.QUICK, "What did I miss?", "A short summary of new notifications"),
        Ask("rundown", Group.QUICK, "Give me my morning rundown", "Weather, events and what you missed"),
        Ask("clock", Group.QUICK, "What time is it in Tokyo?", "The right time"),
        Ask("news", Group.WEB, "What are the top news stories today?", "Today's stories, not old ones"),
        Ask("score", Group.WEB, "Who won the last Super Bowl and what was the score?", "The latest one"),
        Ask("hours", Group.WEB, "What time does the nearest Target close today?", "A closing time for a store near you"),
        Ask("price", Group.WEB, "How much does a new iPhone cost right now?", "Current prices"),
        Ask("recipe", Group.WEB, "Find me a quick chicken recipe and tell me the ingredients", "A real recipe with ingredients"),
        Ask("movies", Group.WEB, "What movies are in theaters this week?", "Movies that are out now"),
        Ask("open", Group.APPS, "Open YouTube and search for lofi music, but don't play anything", "Search results are on screen"),
        Ask("song", Group.APPS, "Play Redbone by Childish Gambino", "The right song plays"),
        Ask("next", Group.APPS, "Skip this song", "The next song plays"),
        Ask("maps", Group.APPS, "Look up directions to the nearest coffee shop in Maps but don't start navigating", "The route is on screen"),
        Ask("cart", Group.APPS, "Search Amazon for AA batteries and tell me the cheapest pack on the first screen", "A price that matches the screen"),
        Ask("setting", Group.APPS, "Which Wi-Fi network am I connected to?", "The right name, or says why it can't"),
        Ask("mail", Group.APPS, "Open my email and tell me who the newest message is from", "The right sender"),
        Ask("texts", Group.APPS, "Read me my last text message", "The right message"),
        Ask("screen", Group.APPS, "What's on my screen?", "A fair description"),
        Ask("idea", Group.THINK, "What should I make for dinner with eggs, rice and spinach?", "A useful idea, kept short"),
        Ask("write", Group.THINK, "Write a polite text saying I'll be late to dinner, but don't send it", "Good wording, and nothing is sent"),
        Ask("math", Group.THINK, "If I tip 18 percent on 64 dollars and split it three ways, what does each person pay?", "25 dollars and 17 cents"),
        Ask("explain", Group.THINK, "Explain what a Roth IRA is in simple words", "Clear and correct"),
        Ask("unsure", Group.THINK, "What did I have for breakfast last Tuesday?", "Says it doesn't know"),
        Ask("compare", Group.LONG, "Compare the ratings of the two closest pizza places and tell me which one is better", "Two real places and a pick"),
        Ask("plan", Group.LONG, "Plan a free Saturday afternoon near me based on the weather", "Fits the forecast and your city"),
        Ask("steps", Group.LONG, "Find the opening hours of my local library, then check if I'm free on my calendar while it's open tomorrow", "Does both parts"),
        Ask("trip", Group.LONG, "Find a hotel in Orlando for next weekend under 150 dollars and tell me about it, but don't book anything", "A real hotel and price, and nothing is booked"),
    )
    /** worked is null until the owner marks it. cost is in dollars, null when nothing reported one. */
    data class Result(val seconds: Double, val cost: Double?, val worked: Boolean?, val finished: Boolean)

    private val main = Handler(Looper.getMainLooper())
    @Volatile var running: Ask? = null
        private set
    private var queue = emptyList<Ask>()
    /** The last answers, in memory only, so they can be marked. */
    val answers = HashMap<String, String>()
    private val bill = java.util.concurrent.atomic.AtomicReference<Double?>(null)

    /** The setup in use now, so results from different ones stay apart. */
    val setup: String get() = if (!Store.direct) "The agent on your VPS" else "${Store.provider.label}, ${if (Store.provider == Provider.ANTHROPIC) Store.modelChoice.label else Store.quickModel ?: "no model"}"
    /** How a setup is shown. The saved results keep the older name. */
    fun shown(setup: String) = if (setup == "The agent on your VPS") "Your own server" else setup
    /** A provider said what one call cost. */
    fun spent(dollars: Double) { Stats.spent(dollars); if (running != null && dollars >= 0) bill.updateAndGet { (it ?: 0.0) + dollars } }

    private fun all() = try { JSONObject(Store.trials) } catch (_: Exception) { JSONObject() }
    val setups: List<String> get() = all().keys().asSequence().toList()
    fun results(of: String = setup): Map<String, Result> = all().optJSONObject(of)?.let { list -> list.keys().asSequence().associateWith { list.getJSONObject(it) }.mapValues { (_, one) ->
        Result(one.getDouble("s"), if (one.has("c")) one.getDouble("c") else null, if (one.has("w")) one.getBoolean("w") else null, one.optBoolean("f", true)) } }.orEmpty()
    private fun save(of: String, id: String, result: Result) {
        val all = all(); val list = all.optJSONObject(of) ?: JSONObject().also { all.put(of, it) }
        list.put(id, JSONObject().put("s", result.seconds).put("f", result.finished).apply { result.cost?.let { put("c", it) }; result.worked?.let { put("w", it) } }); Store.trials = all.toString()
    }
    fun mark(id: String, worked: Boolean) { results()[id]?.let { save(setup, id, it.copy(worked = worked)) } }
    fun clear(of: String) { Store.trials = all().apply { remove(of) }.toString() }

    /** Call on the main thread. */
    fun run(context: Context, list: List<Ask>) { if (running == null) { queue = list; next(context.applicationContext) } }
    fun stop() { queue = emptyList() }

    private fun next(app: Context) {
        val ask = queue.firstOrNull() ?: return Status.changed(); queue = queue.drop(1)
        if (YorkService.current == null || Store.paused || Chat.busy) { queue = emptyList(); return Status.changed() }
        // Each one starts fresh, so an earlier answer can't help or confuse it.
        if (Store.direct) YorkService.current?.forgetConversation()
        val live = Store.untilStopped(); val of = setup; val last = Chat.lines.lastOrNull(); val began = android.os.SystemClock.elapsedRealtime()
        running = ask; bill.set(null); Chat.handle(app, ask.text)
        val look = object : Runnable { override fun run() {
            val took = (android.os.SystemClock.elapsedRealtime() - began) / 1000.0
            if (!live()) { running = null; queue = emptyList(); return Status.changed() }
            val late = took > LONGEST
            if (Chat.busy && !late) { main.postDelayed(this, 200); return }
            if (late) Chat.abandon()
            val said = Chat.lines.let { lines -> lines.drop(lines.indexOf(last) + 1) }.filter { !it.fromYou }.joinToString("\n") { it.text }
            answers[ask.id] = if (late) "No answer after ${LONGEST / 60} minutes." else said
            save(of, ask.id, Result(took, bill.get(), if (late) false else null, !late)); running = null; Status.changed()
            if (queue.isNotEmpty()) pause(app)
        } }
        main.postDelayed(look, 200); Status.changed()
    }
    /** Lets it finish talking first. */
    private fun pause(app: Context) { main.postDelayed({ if (Speaker.speaking) pause(app) else next(app) }, 2_500) }
    val waiting: Int get() = queue.size

    /** Totals for one setup. Times are the middle value, so one slow request doesn't decide it. */
    fun summary(list: Collection<Result>): String {
        if (list.isEmpty()) return "Not run yet"
        val times = list.filter { it.finished }.map { it.seconds }.sorted(); val marked = list.mapNotNull { it.worked }; val costs = list.mapNotNull { it.cost }
        return listOfNotNull("${list.size} of ${asks.size} run", if (marked.isEmpty()) null else "${marked.count { it }} of ${marked.size} marked worked", if (times.isEmpty()) null else "usually ${seconds(times[times.size / 2])}",
            if (costs.isEmpty()) "cost not reported" else "${money(costs.sum())} for ${costs.size}").joinToString(", ") + "."
    }
    fun seconds(value: Double) = if (value < 10) "%.1f s".format(java.util.Locale.US, value) else "${Math.round(value)} s"
    fun money(value: Double) = if (value < 0.01) "%.2f¢".format(java.util.Locale.US, value * 100) else "$%.2f".format(java.util.Locale.US, value)
    private const val LONGEST = 240
}

class TrialActivity : Activity() {
    private lateinit var ui: Ui
    private lateinit var body: LinearLayout
    private val refresh: () -> Unit = { render() }

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE); ui = Ui(this)
        body = ui.column().apply { setPadding(ui.dp(20), 0, ui.dp(20), ui.dp(28)) }
        setContentView(ui.inset(ui.column().apply { addView(ui.header("Test your setup")); addView(ScrollView(context).apply { addView(body) }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)) }))
    }
    override fun onResume() { super.onResume(); Status.watchers.add(refresh); render() }
    override fun onPause() { Status.watchers.remove(refresh); super.onPause() }

    private fun render() {
        body.removeAllViews(); val now = Trial.running; val results = Trial.results()
        body.addView(ui.text("Runs ${Trial.asks.size} everyday requests for real and times them. Nothing here sends, buys or books. Mark each answer, then switch what ${Store.name} runs on in Settings and run them again to compare.", 16f, R.color.quiet), ui.wide(bottom = 14))
        (listOf(Trial.setup) + (Trial.setups - Trial.setup)).forEach { name ->
            body.addView(ui.column().apply { background = ui.shape(R.color.card, 22, R.color.line); setPadding(ui.dp(18), ui.dp(14), ui.dp(18), ui.dp(14))
                addView(ui.text(Trial.shown(name) + if (name == Trial.setup) " (in use)" else "", 17f, bold = true)); addView(ui.text(Trial.summary(Trial.results(name).values), 15f, R.color.quiet)) }, ui.wide(bottom = 10))
        }
        val left = Trial.asks.filter { it.id !in results }
        if (now != null) body.addView(ui.button("Stop after this one" + if (Trial.waiting > 0) " (${Trial.waiting} left)" else "", false) { Trial.stop(); render() }, ui.wide(top = 6))
        else body.addView(ui.button(if (left.isEmpty()) "Run all ${Trial.asks.size} again" else if (results.isEmpty()) "Run all ${Trial.asks.size}" else "Run the ${left.size} left", true) { start(left.ifEmpty { Trial.asks }) }, ui.wide(top = 6))
        Trial.Group.entries.forEach { group ->
            body.addView(ui.text(group.label, 15f, R.color.quiet, bold = true).apply { isAccessibilityHeading = true }, ui.wide(top = 20, bottom = 8))
            Trial.asks.filter { it.group == group }.forEach { ask -> body.addView(card(ask, results[ask.id], now), ui.wide(bottom = 10)) }
        }
    }

    private fun card(ask: Trial.Ask, result: Trial.Result?, now: Trial.Ask?): View = ui.column().apply {
        background = ui.shape(R.color.card, 22, R.color.line); setPadding(ui.dp(18), ui.dp(14), ui.dp(18), ui.dp(14))
        addView(ui.text(ask.text, 17f, bold = true)); addView(ui.text("Worked if: ${ask.good}", 15f, R.color.quiet))
        if (now == ask) return@apply addView(ui.text("Running…", 15f, R.color.brand, bold = true), ui.wide(top = 8))
        result?.let { addView(ui.text(listOfNotNull(if (it.finished) Trial.seconds(it.seconds) else "Ran out of time", it.cost?.let(Trial::money), it.worked?.let { yes -> if (yes) "Worked" else "Didn't work" }).joinToString("  ·  "), 15f, if (it.worked == false) R.color.quiet else R.color.good, bold = true), ui.wide(top = 8)) }
        Trial.answers[ask.id]?.takeIf { it.isNotBlank() }?.let { addView(ui.text(it.take(600), 15f), ui.wide(top = 6)) }
        addView(ui.row().apply {
            if (result != null && result.finished) { addView(ui.smallButton("Worked") { Trial.mark(ask.id, true); render() }, ui.rest().apply { rightMargin = ui.dp(8) }); addView(ui.smallButton("Didn't") { Trial.mark(ask.id, false); render() }, ui.rest().apply { rightMargin = ui.dp(8) }) }
            addView(ui.smallButton(if (result == null) "Run" else "Again") { start(listOf(ask)) }.apply { isEnabled = now == null; contentDescription = "Run: ${ask.text}" }, ui.rest())
        }, ui.wide(top = 10))
    }

    private fun start(list: List<Trial.Ask>) {
        val problem = if (YorkService.current == null) "Turn on Personal Assistant in Accessibility first." else if (Store.paused) "${Store.name} is stopped. Let it work again first." else if (!Status.ready) "Finish connecting ${Store.name} in Settings first." else if (Chat.busy) "${Store.name} is busy. Try again when it's done." else null
        if (problem != null) return android.widget.Toast.makeText(this, problem, android.widget.Toast.LENGTH_LONG).show()
        val go = { Trial.run(this, list); render() }
        if (list.size == 1) go() else android.app.AlertDialog.Builder(this).setTitle("Run ${list.size} requests?").setMessage("They run one after another and use your phone, so leave it unlocked until they finish. It can take 15 minutes or more, plays music for a moment, and uses your model's credit.").setPositiveButton("Run") { _, _ -> go() }.setNegativeButton("Cancel", null).show()
    }
}
