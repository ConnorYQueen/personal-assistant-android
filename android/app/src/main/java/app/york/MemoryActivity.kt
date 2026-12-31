package app.york

import android.app.Activity
import android.app.AlertDialog
import android.os.Bundle
import android.text.Editable
import android.text.InputFilter
import android.text.TextWatcher
import android.view.WindowManager
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Switch
import android.widget.Toast

/** Everything the assistant remembers, where the owner can read, fix and delete it. */
class MemoryActivity : Activity() {
    private lateinit var ui: Ui
    private lateinit var head: LinearLayout
    private lateinit var list: LinearLayout
    private lateinit var search: EditText
    private var showOld = false
    private val refresh = { render() }

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        ui = Ui(this); head = ui.column(); list = ui.column()
        search = ui.field("Search memory").apply { isSingleLine = true; addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: Editable?) = render()
        }) }
        setContentView(ui.inset(ui.column().apply {
            addView(ui.header("Memory"))
            addView(ScrollView(context).apply { addView(ui.column().apply {
                setPadding(ui.dp(20), 0, ui.dp(20), ui.dp(32))
                addView(head); addView(search, ui.wide(top = 8, bottom = 12)); addView(list)
            }) }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))
        }))
    }

    override fun onResume() { super.onResume(); Status.watchers.add(refresh); render() }
    override fun onPause() { Status.watchers.remove(refresh); super.onPause() }

    private fun tryTo(work: () -> Unit) { try { work() } catch (error: Refused) { Toast.makeText(this, error.message, Toast.LENGTH_LONG).show() }; render() }

    private fun choice(title: String, note: String, on: Boolean, change: (Boolean) -> Unit): LinearLayout = ui.row().apply {
        addView(ui.column().apply { addView(ui.text(title, 17f, bold = true)); addView(ui.text(note, 15f, R.color.quiet)) }, ui.rest())
        addView(Switch(context).apply { isChecked = on; contentDescription = title; filterTouchesWhenObscured = true; setOnClickListener { change(isChecked) } }, ui.size(56, 48, left = 8))
    }

    private fun card(vararg views: android.view.View): LinearLayout = ui.column().apply {
        background = ui.shape(R.color.card, 22, R.color.line); setPadding(ui.dp(18), ui.dp(16), ui.dp(14), ui.dp(14)); filterTouchesWhenObscured = true
        views.forEachIndexed { index, view -> addView(view, ui.wide(top = if (index == 0) 0 else 12)) }
    }

    private fun render() {
        head.removeAllViews(); list.removeAllViews()
        head.addView(ui.text("This is kept encrypted on your phone. Notes that fit a request, and the personality, go to your model or agent along with it.", 16f, R.color.quiet), ui.wide(bottom = 14))
        if (Memory.unreadable) head.addView(card(ui.text("The memory can't be opened. Restart the phone first. If that doesn't help, erase it below and start again.", 16f, R.color.ink)), ui.wide(bottom = 14))
        head.addView(card(
            choice("Use memory", "Sends fitting notes and the personality with each request", Store.remembers) { Store.remembers = it },
            choice("Learn from what I ask", "Your model picks out lasting facts from your requests, never from your screen or messages. It costs a little and needs your own API key.", Store.learns) { Store.learns = it }), ui.wide(bottom = 14))
        head.addView(card(ui.text("Personality", 17f, bold = true), ui.text(Memory.style.ifEmpty { "Plain and to the point. You can say \"be more playful\" or \"keep your answers short\"." }, 16f, R.color.quiet),
            ui.row().apply {
                addView(ui.smallButton("Edit", ::editStyle).apply { contentDescription = "Edit personality" })
                if (Memory.canUndoStyle) addView(ui.smallButton("Undo") { tryTo { Memory.styleBack() } }.apply { contentDescription = "Undo the last personality change" }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { leftMargin = ui.dp(10) })
            }), ui.wide(bottom = 14))
        head.addView(ui.button("Add a note", true) { add() }, ui.wide(bottom = 4))
        val all = if (showOld) Memory.replaced else Memory.current
        val shown = Rules.searchApps(all, search.text.toString(), { it.text }, { it.topic }).let { if (search.text.isBlank()) all else it }
        if (shown.isEmpty()) list.addView(ui.text(if (search.text.isNotBlank()) "No notes match that search." else if (showOld) "No replaced notes." else "Nothing yet. Say \"remember that my sister's name is Ana\" to add something.", 16f, R.color.quiet), ui.wide(top = 8, bottom = 16))
        shown.forEach { fact -> list.addView(card(ui.text(fact.text, 17f), ui.text((if (fact.old) "Replaced. Saved " else "Saved ") + Memory.day(fact.at), 14f, R.color.quiet), ui.row().apply {
            addView(ui.smallButton("Forget") { tryTo { Memory.forget(fact.id) } }.apply { contentDescription = "Forget: ${fact.text}" })
            if (fact.old) addView(ui.smallButton("Use again") { tryTo { Memory.restore(fact.id) } }.apply { contentDescription = "Use again: ${fact.text}" }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { leftMargin = ui.dp(10) })
        }), ui.wide(bottom = 12)) }
        val jotted = Memory.notes.let { all -> if (search.text.isBlank()) all else Rules.searchApps(all, search.text.toString(), { it.text }, { "" }) }
        if (jotted.isNotEmpty()) list.addView(ui.text("Your notes to self", 15f, R.color.quiet, bold = true), ui.wide(top = 12, bottom = 10))
        jotted.forEach { note -> list.addView(card(ui.text(note.text, 17f), ui.text("Saved " + Memory.day(note.at), 14f, R.color.quiet), ui.row().apply { addView(ui.smallButton("Delete") { tryTo { Memory.tear(note.id) } }.apply { contentDescription = "Delete: ${note.text}" }) }), ui.wide(bottom = 12)) }
        list.addView(ui.button(if (showOld) "Show current notes" else "Show replaced notes", false) { showOld = !showOld; render() }, ui.wide(bottom = 12))
        list.addView(ui.button("Erase everything", false) { AlertDialog.Builder(this).setTitle("Erase everything?").setMessage("This deletes every note, the personality, your saved places and the saved requests from this phone. It can't be undone.")
            .setPositiveButton("Erase") { _, _ -> tryTo { Memory.erase() } }.setNegativeButton("Keep", null).show() }, ui.wide())
    }

    private fun write(title: String, hint: String, now: String, most: Int, save: (String) -> Unit) {
        val field = ui.field(hint).apply { setText(now); maxLines = 6; filters = arrayOf(InputFilter.LengthFilter(most)) }
        val box = ui.column().apply { setPadding(ui.dp(20), ui.dp(12), ui.dp(20), 0); addView(field) }
        AlertDialog.Builder(this).setTitle(title).setView(box).setPositiveButton("Save") { _, _ -> tryTo { save(field.text.toString()) } }.setNegativeButton("Cancel", null).show()
    }
    private fun editStyle() = write("Personality", "Such as: warm, a little funny, short answers", Memory.style, Memory.MAX_STYLE) { Memory.style(it) }
    private fun add() = write("Add a note", "Such as: my sister's name is Ana", "", 300) { Memory.remember(it) }
}
