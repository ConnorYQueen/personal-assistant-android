package app.york

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.content.pm.ResolveInfo
import android.os.Build
import android.os.Bundle
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.BaseAdapter
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.Switch
import android.widget.TextView
import kotlin.concurrent.thread

/** Every change saves at once. */
class AppsActivity : Activity() {
    class Entry(val packageName: String, val name: String, val info: ResolveInfo)

    private lateinit var ui: Ui
    private lateinit var search: EditText
    private lateinit var count: TextView
    private lateinit var all: Button
    private lateinit var trustOn: Button
    private lateinit var trustAll: Button
    private lateinit var empty: TextView
    private lateinit var clear: View
    private var apps = emptyList<Entry>()
    private var shown = emptyList<Entry>()
    private val icons = HashMap<String, android.graphics.drawable.Drawable>()

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        ui = Ui(this)
        search = ui.field("Search apps").apply {
            isSingleLine = true; inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS; setPadding(ui.dp(50), ui.dp(12), ui.dp(50), ui.dp(12))
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
                override fun afterTextChanged(s: Editable?) = filter()
            })
        }
        clear = ui.icon(R.drawable.ic_close, "Clear search", R.color.quiet, R.color.card) { search.setText("") }
        val bar = FrameLayout(this).apply {
            addView(search, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
            addView(ui.picture(R.drawable.ic_search, R.color.quiet), FrameLayout.LayoutParams(ui.dp(22), ui.dp(22), Gravity.CENTER_VERTICAL).apply { leftMargin = ui.dp(18) })
            addView(clear, FrameLayout.LayoutParams(ui.dp(44), ui.dp(44), Gravity.CENTER_VERTICAL or Gravity.END).apply { rightMargin = ui.dp(4) })
        }
        count = ui.text("", 16f, R.color.quiet)
        all = ui.smallButton("Select all") { toggleAll() }
        trustOn = ui.smallButton("Trust selected") { trustMany(apps.filter { it.packageName in Store.apps }) }
        trustAll = ui.smallButton("Trust all") { trustMany(shown) }
        empty = ui.text("Loading your apps…", 17f, R.color.quiet).apply { gravity = Gravity.CENTER; setPadding(ui.dp(32), ui.dp(48), ui.dp(32), 0) }
        val list = ListView(this).apply { id = android.R.id.list; divider = null; adapter = rows; setOnItemClickListener { _, _, index, _ -> toggle(shown[index]) }; clipToPadding = false; setPadding(0, 0, 0, ui.dp(24)) }
        setContentView(ui.inset(ui.column().apply {
            addView(ui.header("Apps ${Store.name} may use"))
            addView(ui.column().apply {
                setPadding(ui.dp(20), 0, ui.dp(20), ui.dp(8))
                addView(ui.text("${Store.name} asks before almost every tap, and in most apps you can tell it not to ask again. In apps you trust, it asks only before taps that look like sending, buying, posting or deleting.", 16f, R.color.quiet), ui.wide(bottom = 14))
                addView(bar, ui.wide(bottom = 12))
                addView(count, ui.wide(bottom = 10))
                addView(ui.row().apply { listOf(all, trustOn, trustAll).forEachIndexed { index, button -> button.setPadding(ui.dp(6), 0, ui.dp(6), 0); button.textSize = 14f; addView(button, ui.rest().apply { leftMargin = if (index == 0) 0 else ui.dp(8) }) } })
            })
            addView(empty, ui.wide())
            addView(list, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        }))
        filter()
        thread {
            val found = packageManager.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0)
                .filterNot { Rules.neverUse(it.activityInfo.packageName) }.distinctBy { it.activityInfo.packageName }
                .map { Entry(it.activityInfo.packageName, it.loadLabel(packageManager).toString(), it) }.sortedBy { it.name.lowercase() }
            runOnUiThread { apps = found; empty.text = "No apps match that search."; filter() }
        }
    }

    private val refresh = { render() }
    override fun onResume() { super.onResume(); Status.watchers.add(refresh); render() }
    override fun onPause() { Status.watchers.remove(refresh); super.onPause() }

    private fun filter() { shown = Rules.searchApps(apps, search.text.toString(), { it.name }, { it.packageName }); render() }

    private fun render() {
        val chosen = Store.apps
        count.text = "${apps.count { it.packageName in chosen }} of ${apps.size} on, ${Store.trusted.size} trusted"
        val searching = search.text.isNotBlank()
        val on = shown.isNotEmpty() && shown.all { it.packageName in chosen }
        all.text = if (on) (if (searching) "Clear these ${shown.size}" else "Clear all") else if (searching) "Select these ${shown.size}" else "Select all"
        all.visibility = if (shown.isEmpty()) View.INVISIBLE else View.VISIBLE
        val chosenHere = apps.filter { it.packageName in chosen }
        trustOn.text = if (chosenHere.isNotEmpty() && chosenHere.all { it.packageName in Store.trusted }) "Untrust selected" else "Trust selected"
        trustOn.visibility = if (chosenHere.isEmpty()) View.INVISIBLE else View.VISIBLE
        val trusted = shown.isNotEmpty() && shown.all { it.packageName in Store.trusted }
        trustAll.text = "${if (trusted) "Untrust" else "Trust"} ${if (searching) "these ${shown.size}" else "all"}"
        trustAll.visibility = all.visibility
        clear.visibility = if (search.text.isEmpty()) View.GONE else View.VISIBLE
        empty.visibility = if (shown.isEmpty()) View.VISIBLE else View.GONE
        rows.notifyDataSetChanged()
    }

    private fun toggle(app: Entry) { Store.apps = Store.apps.let { if (app.packageName in it) it - app.packageName else it + app.packageName }; render() }

    private fun toggleAll() {
        val these = shown.map { it.packageName }.toSet()
        if (Store.apps.containsAll(these)) { Store.apps -= these; return render() }
        if (these.size < 2) { Store.apps += these; return render() }
        confirm("Turn on ${these.size} apps?", "${Store.name} and the AI model running it will be able to read what's on screen in all of them, including any banking, email or password apps. ${Store.name} still asks before almost every tap.", "Turn on") { Store.apps += these; render() }
    }

    /** Turns these apps on as well, because only an app that's on can be trusted. */
    private fun trustMany(these: List<Entry>) {
        val names = these.map { it.packageName }.toSet()
        if (names.isEmpty()) return
        if (Store.trusted.containsAll(names)) { Store.trusted -= names; return render() }
        val risky = these.filter { it.packageName !in Store.trusted && Rules.sensitive(it.packageName, it.name) }.map { it.name }
        val more = names.count { it !in Store.apps }
        confirm("Trust ${Store.name} in ${if (names.size == 1) these[0].name else "${names.size} apps"}?",
            (if (more > 0) "This also turns on $more ${if (more == 1) "app" else "apps"} that ${if (more == 1) "is" else "are"} off now. " else "") +
            "${Store.name} will read, type, scroll and move around in them without asking. It still asks when a button looks like sending, buying, posting or deleting, but it can misjudge an oddly named button." +
            (if (risky.isEmpty()) "" else "\n\nThese look sensitive: ${risky.take(12).joinToString()}${if (risky.size > 12) " and ${risky.size - 12} more" else ""}. You can untrust them one by one afterwards."), "Trust") { Store.apps += names; Store.trusted += names; render() }
    }

    private fun trust(app: Entry) {
        if (app.packageName in Store.trusted) { Store.trusted -= app.packageName; return render() }
        confirm("Trust ${Store.name} in ${app.name}?", "${Store.name} will open, scroll and move around ${app.name} without asking. It still asks when a button looks like sending, buying, posting or deleting, but it can misjudge an oddly named button.\n\nLeave banking, shopping, messaging, email and social apps untrusted for now.", "Trust") { Store.trusted += app.packageName; render() }
    }

    private fun confirm(title: String, body: String, yes: String, action: () -> Unit) {
        AlertDialog.Builder(this).setTitle(title).setMessage(body).setPositiveButton(yes) { _, _ -> action() }.setNegativeButton("Cancel", null)
            .show().getButton(AlertDialog.BUTTON_POSITIVE).apply {
                filterTouchesWhenObscured = true
                if (Build.VERSION.SDK_INT >= 34) setAccessibilityDataSensitive(View.ACCESSIBILITY_DATA_SENSITIVE_YES)
            }
    }

    private class Holder(val icon: ImageView, val name: TextView, val note: TextView, val trust: Button, val switch: Switch)

    private val rows = object : BaseAdapter() {
        override fun getCount() = shown.size
        override fun getItem(index: Int) = shown[index]
        override fun getItemId(index: Int) = shown[index].packageName.hashCode().toLong()
        override fun getView(index: Int, old: View?, parent: ViewGroup): View {
            val view = old ?: ui.row().apply {
                setPadding(ui.dp(20), ui.dp(10), ui.dp(20), ui.dp(10)); minimumHeight = ui.dp(68); filterTouchesWhenObscured = true
                val holder = Holder(ImageView(context), ui.text("", 17f), ui.text("", 14f, R.color.quiet), ui.smallButton("Trust") {}.apply { isFocusable = false }, Switch(context).apply { isClickable = false; isFocusable = false })
                addView(holder.icon, ui.size(44, 44, right = 16)); addView(ui.column().apply { addView(holder.name); addView(holder.note) }, ui.rest()); addView(holder.trust); addView(holder.switch, ui.size(56, 48, left = 8))
                tag = holder
            }
            val app = shown[index]; val holder = view.tag as Holder
            holder.icon.setImageDrawable(icons.getOrPut(app.packageName) { app.info.loadIcon(packageManager) })
            holder.name.text = app.name
            val on = app.packageName in Store.apps; val trusted = app.packageName in Store.trusted
            holder.note.text = if (trusted) "Trusted" else "Asks before each tap"
            holder.note.setTextColor(ui.color(if (trusted) R.color.good else R.color.quiet))
            holder.note.visibility = if (on) View.VISIBLE else View.GONE
            holder.trust.visibility = holder.note.visibility
            holder.trust.text = if (trusted) "Untrust" else "Trust"
            holder.trust.contentDescription = "${holder.trust.text} ${app.name}"
            holder.trust.setOnClickListener { trust(app) }
            holder.switch.isChecked = on
            return view
        }
    }
}
