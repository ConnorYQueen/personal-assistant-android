package app.york

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.BaseAdapter
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.Switch
import android.widget.TextView

/** Which apps' notifications may be read. None until the owner picks some. */
class NoticeAppsActivity : Activity() {
    private class Entry(val packageName: String, val name: String)
    private lateinit var ui: Ui
    private lateinit var search: EditText
    private lateinit var all: TextView
    private var apps = emptyList<Entry>()
    private var shown = emptyList<Entry>()

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        ui = Ui(this)
        search = ui.field("Search apps").apply { isSingleLine = true; addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: Editable?) = render()
        }) }
        all = ui.smallButton("Select all") {
            val these = shown.map { it.packageName }.toSet()
            Store.noticeApps = if (Store.noticeApps.containsAll(these)) Store.noticeApps - these else Store.noticeApps + these; render()
        }
        setContentView(ui.inset(ui.column().apply {
            addView(ui.header("Notifications to read"))
            addView(ui.column().apply {
                setPadding(ui.dp(20), 0, ui.dp(20), ui.dp(8))
                addView(ui.text("What these apps send you goes to your model or agent when you ask about it. Security codes are hidden.", 16f, R.color.quiet), ui.wide(bottom = 12))
                addView(search, ui.wide(bottom = 10)); addView(all, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT))
            })
            addView(ListView(context).apply { divider = null; adapter = rows; setOnItemClickListener { _, _, index, _ -> val name = shown[index].packageName; Store.noticeApps = Store.noticeApps.let { if (name in it) it - name else it + name }; render() } }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))
        }))
        kotlin.concurrent.thread(name = "york-apps") {
            val found = packageManager.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0).filterNot { Rules.neverUse(it.activityInfo.packageName) }.distinctBy { it.activityInfo.packageName }
                .map { Entry(it.activityInfo.packageName, it.loadLabel(packageManager).toString()) }.sortedWith(compareBy({ it.packageName !in Store.noticeApps }, { it.name.lowercase() }))
            runOnUiThread { apps = found; render() }
        }
    }

    private fun render() {
        shown = Rules.searchApps(apps, search.text.toString(), { it.name }, { it.packageName })
        all.visibility = if (shown.isEmpty()) View.INVISIBLE else View.VISIBLE
        all.text = (if (shown.all { it.packageName in Store.noticeApps }) "Clear" else "Select") + if (search.text.isBlank()) " all" else " these ${shown.size}"
        rows.notifyDataSetChanged()
    }

    private val rows = object : BaseAdapter() {
        override fun getCount() = shown.size
        override fun getItem(index: Int) = shown[index]
        override fun getItemId(index: Int) = shown[index].packageName.hashCode().toLong()
        override fun getView(index: Int, old: View?, parent: ViewGroup): View {
            val row = (old as? LinearLayout) ?: ui.row().apply {
                setPadding(ui.dp(20), ui.dp(10), ui.dp(20), ui.dp(10)); minimumHeight = ui.dp(60); filterTouchesWhenObscured = true
                addView(ui.text("", 17f), ui.rest()); addView(Switch(context).apply { isClickable = false; isFocusable = false }, ui.size(56, 48, left = 8))
            }
            (row.getChildAt(0) as TextView).text = shown[index].name; (row.getChildAt(1) as Switch).isChecked = shown[index].packageName in Store.noticeApps
            return row
        }
    }
}
