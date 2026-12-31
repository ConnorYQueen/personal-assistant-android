package app.york

import android.app.Activity
import android.app.ActivityManager
import android.app.AlertDialog
import android.app.ApplicationExitInfo
import android.content.ClipData
import android.content.ClipboardManager
import android.os.Bundle
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.ScrollView
import app.york.Stats.End
import app.york.Stats.Kind

/** How the assistant is doing: what worked, how fast, and how often it needed the owner. */
class DiagnosticsActivity : Activity() {
    private lateinit var ui: Ui
    private lateinit var body: LinearLayout
    private var days = 7
    private var shown = 15
    private val refresh: () -> Unit = { render() }

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE); ui = Ui(this)
        body = ui.column().apply { setPadding(ui.dp(20), 0, ui.dp(20), ui.dp(28)) }
        setContentView(ui.inset(ui.column().apply { addView(ui.header("Diagnostics")); addView(ScrollView(context).apply { addView(body) }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)) }))
    }
    override fun onResume() { super.onResume(); Status.watchers.add(refresh); render() }
    override fun onPause() { Status.watchers.remove(refresh); super.onPause() }

    private class Part(val title: String, val rows: List<Pair<String, String>>)

    private fun time(ms: Long?) = ms?.let { Trial.seconds(it / 1000.0) } ?: "Not yet"
    private fun usual(values: List<Long>) = time(Stats.at(0.5, values)) + if (values.size >= 10) ", slowest 1 in 10 over ${time(Stats.at(0.9, values))}" else ""

    /** Everything but the requests themselves, so it can also be copied and shared. */
    private fun parts(list: List<Stats.One>): List<Part> {
        val tasks = list.filter { it.kind == Kind.TASK && it.by != Stats.PHONE && it.result != End.STOPPED }; val voices = list.mapNotNull(Stats::reply); val costs = list.map { it.cost }.filter { it >= 0 }
        fun middle(of: (Stats.One) -> Long) = time(Stats.at(0.5, tasks.map(of)))
        val exits = try { getSystemService(ActivityManager::class.java).getHistoricalProcessExitReasons(packageName, 0, 0) } catch (_: RuntimeException) { emptyList() }
            .filter { it.timestamp >= java.time.LocalDate.now().minusDays(days - 1L).atStartOfDay(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli() }
        return listOfNotNull(
            Part("Speed", listOfNotNull(
                "You stop talking until you hear something back" to usual(voices),
                "Requests for the model, start to finish" to usual(tasks.map { it.total }),
                "Quick answers from the phone" to usual(list.filter { it.kind == Kind.QUICK && it.result != End.STOPPED }.map { it.total }))),
            if (tasks.isEmpty()) null else Part("Where the time goes", listOf(
                "Noticing you're done talking" to time(Stats.at(0.5, list.map { it.heard }.filter { it >= 0 })),
                "Thinking and the connection" to middle { maxOf(0, it.total - it.phone) },
                "Using your phone" to middle { it.phone },
                "Starting to speak" to time(Stats.at(0.5, list.map { it.voice }.filter { it >= 0 })))),
            Part("Needing you", listOf(
                "Approvals you gave" to "${list.sumOf { it.yes }}", "Approvals you turned down" to "${list.sumOf { it.no }}", "Approvals nobody answered" to "${list.sumOf { it.silent }}",
                "Questions you answered" to "${list.sumOf { it.replies }}")),
            Part("Reliability", listOf(
                "Phone steps that didn't work" to list.sumOf { it.slips }.let { slips -> "$slips of ${list.sumOf { it.actions }}" },
                "Heard its name, then nothing" to "${Stats.counted(Stats.SILENT, days)} of ${Stats.counted(Stats.WOKE, days)}",
                "Lost the connection to your server" to "${Stats.counted(Stats.LOST, days)}",
                "App crashed or froze" to "${exits.count { it.reason in setOf(ApplicationExitInfo.REASON_CRASH, ApplicationExitInfo.REASON_CRASH_NATIVE, ApplicationExitInfo.REASON_ANR) }}",
                "Android closed it to free memory" to "${exits.count { it.reason == ApplicationExitInfo.REASON_LOW_MEMORY }}")),
            Part("What did the work", list.groupBy { it.by }.entries.sortedByDescending { it.value.size }.map { (by, some) ->
                Trial.shown(by) to listOfNotNull("${some.size}", Stats.rate(some)?.let { "$it% worked" }, "usually ${time(Stats.at(0.5, some.map { it.total }))}").joinToString(", ") } + ("Model cost" to if (costs.isEmpty()) "Not reported" else "${Trial.money(costs.sum())} for ${costs.size}")))
    }

    private fun headline(list: List<Stats.One>): String {
        val now = Stats.rate(list) ?: return "Not enough to tell yet"; val before = Stats.list(days, skip = days).takeIf { it.size >= 10 && list.size >= 10 }?.let(Stats::rate)
        return "$now% worked" + when { before == null -> ""; now > before -> ", up from $before%"; now < before -> ", down from $before%"; else -> ", same as before" }
    }

    private fun render() {
        body.removeAllViews(); val list = Stats.list(days)
        body.addView(ui.row().apply { for ((label, count) in RANGES) addView(ui.button(label, count == days) { days = count; shown = 15; render() }.apply { textSize = 15f; isSelected = count == days }, ui.rest().apply { if (count != 30) rightMargin = ui.dp(8) }) }, ui.wide(bottom = 14))
        if (Stats.unreadable) card { addView(ui.text("The saved numbers can't be opened. Restart the phone first. If that doesn't help, erase them below and start again.", 16f)) }
        if (list.isEmpty()) body.addView(ui.text("Nothing to show for this time yet. Use ${Store.name} as usual and come back.", 16f, R.color.quiet), ui.wide(bottom = 6))
        else {
            card { addView(ui.text(headline(list), 24f, bold = true)); addView(ui.text(if (list.size == 1) "1 request" else "${list.size} requests", 15f, R.color.quiet), ui.wide(bottom = 12))
                val by = End.entries.associateWith { end -> list.count { it.result == end } }.filterValues { it > 0 }
                addView(ui.row().apply { background = ui.shape(R.color.card, 7); clipToOutline = true; importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
                    by.forEach { (end, count) -> addView(View(context).apply { setBackgroundColor(ui.color(tint(end))) }, LinearLayout.LayoutParams(0, ui.dp(14), count.toFloat())) } }, ui.wide(bottom = 8))
                by.forEach { (end, count) -> addView(row(end.label, "$count", tint(end))) } }
            parts(list).forEach { part -> heading(part.title); card { part.rows.forEach { (name, value) -> addView(row(name, value)) } } }
            heading("Recent requests")
            body.addView(ui.text("The app can only tell that something ran, not that it was right. Tap one to say so.", 15f, R.color.quiet), ui.wide(bottom = 10))
            list.take(shown).forEach { one -> card { background = ui.shape(R.color.card, 22, R.color.line); minimumHeight = ui.dp(56); isClickable = true; setOnClickListener { judge(one) }
                addView(ui.text(one.words.ifEmpty { "A request" }, 16f, bold = true).apply { maxLines = 2; ellipsize = android.text.TextUtils.TruncateAt.END })
                addView(ui.text(listOf(if (one.worked == true) "You said it worked" else if (one.worked == false) "You said it didn't work" else one.end.label, time(one.total), DAY.format(java.util.Date(one.at))).joinToString("  ·  "), 15f, if (one.result == End.STOPPED) R.color.quiet else tint(one.result)))
                (one.note.ifEmpty { if (one.worked == null) one.why else "" }).takeIf { it.isNotEmpty() }?.let { addView(ui.text(it, 15f, R.color.quiet)) } } }
            if (list.size > shown) body.addView(ui.button("Show more", false) { shown += 30; render() }, ui.wide(bottom = 10))
            body.addView(ui.button("Copy these numbers", false) { copy(list) }, ui.wide(top = 10))
        }
        body.addView(ui.button("Erase diagnostics", false) { AlertDialog.Builder(this).setTitle("Erase diagnostics?").setMessage("This deletes every count, time and note on this screen. It can't be undone.").setPositiveButton("Erase") { _, _ -> Stats.erase() }.setNegativeButton("Cancel", null).show() }, ui.wide(top = 10, bottom = 12))
        body.addView(ui.text("Kept for 60 days, encrypted on this phone.${if (Store.remembers) "" else " Memory is off, so new requests are saved without your words."} A request that waits for your answer and then goes on counts once. Time spent waiting for you isn't counted.", 15f, R.color.quiet))
    }

    private fun judge(one: Stats.One) {
        val note = ui.field("What should it do next time? (optional)").apply { setText(one.note); maxLines = 4; filters = arrayOf(android.text.InputFilter.LengthFilter(300)) }
        val space = ui.column().apply { setPadding(ui.dp(20), ui.dp(8), ui.dp(20), 0); addView(note, ui.wide()) }
        val shown = AlertDialog.Builder(this).setTitle("Did this work?").setMessage(one.words.ifEmpty { null }).setView(space)
            .setPositiveButton("It worked") { _, _ -> Stats.mark(one, true) }.setNegativeButton("It didn't") { _, _ -> Stats.mark(one, false, note.text.toString()); teach(one, note.text.toString()) }.setNeutralButton("Clear") { _, _ -> Stats.mark(one, null) }.show()
        shown.window?.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
    }

    /** Saved with the other notes in Memory, where the owner can see and remove it, and sent along with requests like it. */
    private fun teach(one: Stats.One, note: String) {
        if (note.isBlank() || one.words.isEmpty() || !Store.remembers) return
        val said = try { Memory.remember("When I asked \u201c${one.words.take(100)}\u201d, you got it wrong. ${note.trim()}", "fix ${one.words.take(50)}"); "I'll use that next time. You can change it in Memory." } catch (error: Refused) { error.message!! }
        android.widget.Toast.makeText(this, said, android.widget.Toast.LENGTH_LONG).show()
    }

    private fun copy(list: List<Stats.One>) {
        val text = buildString { appendLine("${Store.name} ${packageManager.getPackageInfo(packageName, 0).versionName}, ${RANGES.first { it.second == days }.first.lowercase()}"); appendLine("${headline(list)}, ${list.size} requests")
            End.entries.forEach { end -> appendLine("${end.label}: ${list.count { it.result == end }}") }
            parts(list).forEach { part -> appendLine(); appendLine(part.title); part.rows.forEach { (name, value) -> appendLine("$name: $value") } } }
        getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("Diagnostics", text.trim()))
        android.widget.Toast.makeText(this, "Copied, without anything you said", android.widget.Toast.LENGTH_SHORT).show()
    }

    private fun tint(end: End) = when (end) { End.OWN -> R.color.good; End.HELPED -> R.color.accent; End.COULDNT -> R.color.warn; End.ASKED -> R.color.quiet; End.STOPPED -> R.color.line }
    private fun heading(name: String) = body.addView(ui.text(name, 15f, R.color.quiet, bold = true).apply { isAccessibilityHeading = true }, ui.wide(top = 14, bottom = 8))
    private fun card(fill: LinearLayout.() -> Unit) = body.addView(ui.column().apply { background = ui.shape(R.color.card, 22, R.color.line); setPadding(ui.dp(18), ui.dp(14), ui.dp(18), ui.dp(14)); fill() }, ui.wide(bottom = 10))
    private fun row(name: String, value: String, dot: Int? = null) = ui.row().apply { setPadding(0, ui.dp(5), 0, ui.dp(5))
        dot?.let { addView(View(context).apply { background = ui.shape(it, 6) }, ui.size(12, 12, right = 10)) }
        addView(ui.text(name, 15f, R.color.quiet), ui.rest().apply { rightMargin = ui.dp(12) }); addView(ui.text(value, 15f, bold = true).apply { gravity = android.view.Gravity.END; maxWidth = ui.dp(170) }) }

    private companion object { val RANGES = listOf("Today" to 1, "7 days" to 7, "30 days" to 30); val DAY = java.text.SimpleDateFormat("MMM d, h:mm a", java.util.Locale.US) }
}
