package app.york

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.app.TimePickerDialog
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Switch
import android.widget.Toast
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZonedDateTime
import java.time.format.TextStyle
import java.util.Locale

/** Lists the timed tasks and edits one at a time. */
class TasksActivity : Activity() {
    private lateinit var ui: Ui
    private lateinit var list: LinearLayout
    private val refresh = { render() }

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        ui = Ui(this)
        list = ui.column()
        setContentView(ui.inset(ui.column().apply {
            addView(ui.header("Timed tasks"))
            addView(ScrollView(context).apply {
                addView(ui.column().apply {
                    setPadding(ui.dp(20), 0, ui.dp(20), ui.dp(32))
                    addView(ui.text("${Store.name} starts songs right away and gives you 10 seconds to skip anything else. If the phone is locked, music controls and reminders still work. Other tasks start by themselves if you unlock it within 30 minutes.", 16f, R.color.quiet), ui.wide(bottom = 16))
                    addView(ui.button("Add a task", true) { edit(null) }, ui.wide(bottom = 16))
                    addView(list)
                })
            }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))
        }))
    }

    override fun onResume() { super.onResume(); Status.watchers.add(refresh); render() }
    override fun onPause() { Status.watchers.remove(refresh); super.onPause() }
    override fun onRequestPermissionsResult(code: Int, names: Array<out String>, results: IntArray) { super.onRequestPermissionsResult(code, names, results); render() }

    private fun render() {
        list.removeAllViews()
        val tasks = Tasks.all
        if (tasks.isEmpty()) list.addView(ui.text("No timed tasks yet. You can also say or type one, such as \"Every weekday at 8 AM, play Redbone by Childish Gambino\".", 17f, R.color.quiet).apply { gravity = Gravity.CENTER; setPadding(ui.dp(12), ui.dp(32), ui.dp(12), 0) }, ui.wide())
        else if (!Setup.has(this, Manifest.permission.POST_NOTIFICATIONS)) list.addView(ui.column().apply {
            addView(ui.text("Notifications are off, so you won't see reminders or the option to skip a task.", 16f, R.color.quiet), ui.wide(bottom = 10))
            addView(ui.button("Allow notifications", false, ::allowNotices), ui.wide(bottom = 16))
        })
        tasks.sortedWith(compareBy({ !it.on }, { it.time })).forEach(::card)
    }

    private fun card(task: Timed) = list.addView(ui.column().apply {
        background = ui.shape(R.color.card, 22, R.color.line); setPadding(ui.dp(18), ui.dp(16), ui.dp(12), ui.dp(14)); filterTouchesWhenObscured = true
        addView(ui.row().apply {
            addView(ui.column().apply { addView(ui.text(task.ask, 17f, bold = true)); addView(ui.text(task.whenText(), 15f, if (task.on) R.color.good else R.color.quiet)) }, ui.rest())
            addView(Switch(context).apply {
                isChecked = task.on; contentDescription = "${task.ask}, ${task.whenText()}"; filterTouchesWhenObscured = true
                setOnClickListener { turn(task, isChecked) }
            }, ui.size(56, 48, left = 8))
        })
        val alone = Store.sendsAlone(task.id)
        if (alone) addView(ui.text("Sends this text without asking you.", 14f, R.color.quiet), ui.wide(top = 4))
        if (task.last.isNotEmpty()) addView(ui.text("Last time: ${task.last}", 14f, R.color.quiet), ui.wide(top = 4))
        addView(ui.row().apply {
            addView(ui.smallButton("Edit") { edit(task) }.apply { contentDescription = "Edit ${task.ask}" })
            addView(ui.smallButton("Run now") { Tasks.runNow(applicationContext, task.id) }.apply { contentDescription = "Run ${task.ask} now" }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { leftMargin = ui.dp(8) })
            if (alone) addView(ui.smallButton("Ask me again") { Store.endRepeats(task.id) }.apply { contentDescription = "Ask before sending: ${task.ask}" }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { leftMargin = ui.dp(8) })
        }, ui.wide(top = 12))
    }, ui.wide(bottom = 12))

    private fun turn(task: Timed, on: Boolean) {
        // A one-time task whose day has passed runs at the next such time instead.
        val ready = if (on && task.event == null && task.days.isEmpty()) task.copy(date = nextDate(task.time)) else task
        save(ready.copy(on = on))
    }

    private fun nextDate(time: LocalTime): LocalDate = ZonedDateTime.now().let { now -> now.toLocalDate().let { if (it.atTime(time).atZone(now.zone) > now) it else it.plusDays(1) } }

    private fun save(task: Timed) = try { Tasks.save(applicationContext, task); render() } catch (error: Refused) { Toast.makeText(this, error.message, Toast.LENGTH_LONG).show() }

    private fun edit(task: Timed?) {
        var time = task?.time ?: LocalTime.of(8, 0)
        val days = task?.days.orEmpty().toMutableSet()
        val asks = ui.field("Such as: play Redbone by Childish Gambino").apply { setText(task?.ask.orEmpty()); maxLines = 4; filters = arrayOf(android.text.InputFilter.LengthFilter(Timing.MAX_ASK)); inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_FLAG_CAP_SENTENCES or android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE }
        val sum = ui.text("", 15f, R.color.quiet)
        fun build(): Timed {
            if (task?.event != null) return task.copy(ask = asks.text.toString().replace(Regex("\\s+"), " ").trim())
            // Editing only the wording keeps the day that was chosen.
            val date = if (days.isNotEmpty()) null else task?.date?.takeIf { task.time == time && it.atTime(time).atZone(ZonedDateTime.now().zone) > ZonedDateTime.now() } ?: nextDate(time)
            // Fixing the wording of a task that's off leaves it off. Choosing a new time turns it on.
            val on = task == null || task.on || task.time != time || task.days != days
            return Timed(task?.id ?: 0, asks.text.toString().replace(Regex("\\s+"), " ").trim(), time, days.toSet(), date, on, task?.last.orEmpty())
        }
        val show = { sum.text = build().let { made -> made.whenText() + if (made.ask.length < 3) "" else "\n" + made.effect() } }
        asks.addTextChangedListener(object : android.text.TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: android.text.Editable?) { show() }
        })
        val clock = ui.button("", false) {}
        fun label() { clock.text = "Time: ${Timing.clock(time)}"; show() }
        clock.setOnClickListener { TimePickerDialog(this, { _, hour, minute -> time = LocalTime.of(hour, minute); label() }, time.hour, time.minute, android.text.format.DateFormat.is24HourFormat(this)).show() }
        val week = ui.row()
        DayOfWeek.entries.forEach { day ->
            val full = day.getDisplayName(TextStyle.FULL, Locale.ENGLISH)
            week.addView(Button(this).apply {
                text = full.take(1); isAllCaps = false; textSize = 15f; stateListAnimator = null; minWidth = 0; minimumWidth = 0; minHeight = 0; minimumHeight = 0; setPadding(0, 0, 0, 0)
                fun draw() { val on = day in days; background = ui.shape(if (on) R.color.accent else R.color.soft, 21); setTextColor(ui.color(if (on) R.color.on_accent else R.color.accent)); contentDescription = "$full, ${if (on) "on" else "off"}" }
                draw(); setOnClickListener { if (!days.remove(day)) days.add(day); draw(); show() }
            }, LinearLayout.LayoutParams(0, ui.dp(42), 1f).apply { marginStart = ui.dp(2); marginEnd = ui.dp(2) })
        }
        label()
        val body = ui.column().apply {
            setPadding(ui.dp(20), ui.dp(12), ui.dp(20), 0)
            addView(asks, ui.wide(bottom = 12)); if (task?.event != null) return@apply addView(sum); addView(clock, ui.wide(bottom = 12))
            addView(ui.text("Repeat on (leave empty to run once)", 15f, R.color.quiet), ui.wide(bottom = 8)); addView(week, ui.wide(bottom = 10)); addView(sum)
        }
        val dialog = AlertDialog.Builder(this).setTitle(if (task == null) "New timed task" else "Edit timed task").setView(ScrollView(this).apply { addView(body) })
            .setPositiveButton("Save", null).setNegativeButton("Cancel", null)
        if (task != null) dialog.setNeutralButton("Delete") { _, _ -> Tasks.delete(applicationContext, task.id); render() }
        dialog.show().let { shown ->
            shown.window?.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
            shown.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val made = build()
                if (made.ask.length < 3) return@setOnClickListener Toast.makeText(this, "Say what it should do first.", Toast.LENGTH_LONG).show()
                shown.dismiss(); save(made)
                if (!Setup.has(this, Manifest.permission.POST_NOTIFICATIONS)) allowNotices()
            }
        }
    }

    private fun allowNotices() {
        if (android.os.Build.VERSION.SDK_INT >= 33 && shouldAsk) { asked = true; requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1) }
        else startActivity(android.content.Intent(android.provider.Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(android.provider.Settings.EXTRA_APP_PACKAGE, packageName))
    }
    /** Android ignores the question after two refusals, so later taps open its settings instead. */
    private var asked = false
    private val shouldAsk get() = !asked || shouldShowRequestPermissionRationale(Manifest.permission.POST_NOTIFICATIONS)
}
