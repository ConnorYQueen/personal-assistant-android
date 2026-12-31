package app.york

import android.accessibilityservice.AccessibilityService
import android.os.Bundle
import android.os.SystemClock
import android.view.accessibility.AccessibilityNodeInfo

/** Tree flattening is adapted from MobileMCP (MIT, Copyright (c) 2026 Deepak Silaych). See THIRD_PARTY.md. */
class Screen(private val service: AccessibilityService) {
    /** raw stays on the phone, for comparing screens and showing the owner. Everything the agent sees or searches uses label. */
    class Item(val node: AccessibilityNodeInfo, val raw: String, val kind: String, val state: String) {
        var label = raw
        val clickable = node.isClickable
        fun line(ref: Int) = "$ref $kind \"${label.replace('\n', ' ').take(160)}\"${if (label.isBlank() && node.isClickable) node.viewIdResourceName?.substringAfter('/')?.let { id -> id.filter { it in 'a'..'z' || it in 'A'..'Z' || it == '_' }.take(40).takeIf { it.isNotEmpty() } }?.let { " called $it" }.orEmpty() else ""}$state"
    }

    class Reading(val packageName: String, val items: List<Item>)

    fun packageName(): String? = service.rootInActiveWindow?.packageName?.toString()

    fun read(allowed: Set<String>): Reading {
        val root = service.rootInActiveWindow ?: throw Refused("${Store.name} can't read this screen.")
        val name = root.packageName?.toString().orEmpty()
        val google = name == Rules.GOOGLE
        if ((!google && name !in allowed) || Rules.neverUse(name)) throw Refused("The open app isn't one the owner lets ${Store.name} use.")
        val items = ArrayList<Item>()
        walk(root, false, items, 0)
        if (google && !Rules.paySheet(items.map { it.raw })) throw Refused(if (items.all { it.raw.isBlank() }) "A Google screen is open, maybe Google Pay, and it hides what it shows. Tell the owner it's up and that they need to finish it there. Nothing was paid as far as you know."
            else "A Google screen is open that ${Store.name} can't use. Tell the owner it's up and that they need to finish it there.")
        val sensitive = Rules.mentionsCodes(items.joinToString("\n") { it.raw })
        items.forEach { it.label = Rules.hideKeys(Rules.hideCodes(it.raw, sensitive)) }
        return Reading(name, items)
    }

    /**
     * The phone's own settings, for reading: one line for each row with its switch, and the list to scroll. Nothing here becomes something that can be tapped.
     * Only plain lists scroll, because the same action changes the value of a slider or a number picker.
     */
    fun settings(name: String): Pair<List<String>, AccessibilityNodeInfo?>? {
        val root = service.rootInActiveWindow?.takeIf { it.packageName?.toString() == name } ?: return null
        val rows = ArrayList<String>(); val lists = ArrayList<AccessibilityNodeInfo>()
        fun named(node: AccessibilityNodeInfo): Int = (if (node.isClickable && label(node).isNotEmpty()) 1 else 0) + (0 until node.childCount).sumOf { index -> node.getChild(index)?.let(::named) ?: 0 }
        fun holdsList(node: AccessibilityNodeInfo): Boolean = node.isScrollable || (0 until node.childCount).any { index -> node.getChild(index)?.let(::holdsList) == true }
        fun states(node: AccessibilityNodeInfo): List<String> = listOfNotNull(node.stateDescription?.toString()?.trim()?.takeIf { it.isNotEmpty() } ?: if (node.isCheckable) (if (node.isChecked) "on" else "off") else null) +
            (0 until node.childCount).flatMap { index -> node.getChild(index)?.let(::states).orEmpty() }
        fun add(text: String, states: List<String>) { if (text.isNotEmpty() || states.isNotEmpty()) rows += text.ifEmpty { "A switch with no name" } + if (states.isEmpty()) "" else states.distinct().joinToString(", ", " (", ")") }
        fun walk(node: AccessibilityNodeInfo, inList: Boolean, depth: Int) {
            if (rows.size >= MAX || depth > 60 || !node.isVisibleToUser) return
            val list = PLAIN_LISTS.any { node.className?.endsWith(it) == true }
            if (list && node.isScrollable && node.rangeInfo == null) lists += node
            if ((node.isClickable || node.isCheckable || (inList && named(node) <= 1)) && !holdsList(node)) return add(label(node), states(node))
            own(node).takeIf { it.isNotEmpty() }?.let { add(it, emptyList()) }
            for (index in 0 until node.childCount) node.getChild(index)?.let { walk(it, list, depth + 1) }
        }
        walk(root, false, 0)
        return rows to lists.maxByOrNull { node -> android.graphics.Rect().also(node::getBoundsInScreen).let { it.width() * it.height() } }
    }

    private fun walk(node: AccessibilityNodeInfo, covered: Boolean, items: MutableList<Item>, depth: Int) {
        if (items.size >= MAX || depth > 60 || !node.isVisibleToUser) return
        val acts = node.isClickable || node.isEditable || node.isScrollable || node.isCheckable
        val own = own(node)
        val label = if (node.isClickable && !node.isEditable) label(node) else own
        if (acts || (own.isNotEmpty() && !covered)) items.add(Item(node, label, kind(node), state(node)))
        for (index in 0 until node.childCount) node.getChild(index)?.let { walk(it, covered || (node.isClickable && !node.isScrollable), items, depth + 1) }
    }

    private fun own(node: AccessibilityNodeInfo): String =
        if (node.isPassword) "password field"
        else listOfNotNull(node.text, node.contentDescription, node.hintText.takeIf { node.isEditable }).map { it.toString().trim() }.filter { it.isNotEmpty() }.distinct().joinToString(" · ")

    fun label(node: AccessibilityNodeInfo): String {
        val parts = LinkedHashSet<String>()
        fun gather(from: AccessibilityNodeInfo, depth: Int) {
            own(from).takeIf { it.isNotEmpty() }?.let(parts::add)
            if (depth < 8 && parts.size < 12) for (index in 0 until from.childCount) from.getChild(index)?.let { gather(it, depth + 1) }
        }
        gather(node, 0)
        return parts.joinToString(" · ")
    }

    /** The node's own words, leaving out any buttons nested inside it, since tapping it doesn't press those. */
    fun pieces(node: AccessibilityNodeInfo): List<String> {
        val parts = LinkedHashSet<String>()
        fun gather(from: AccessibilityNodeInfo, depth: Int) {
            own(from).takeIf { it.isNotEmpty() }?.let(parts::add)
            if (depth < 8) for (index in 0 until from.childCount) from.getChild(index)?.takeIf { !it.isClickable }?.let { gather(it, depth + 1) }
        }
        gather(node, 0)
        return parts.toList()
    }

    /** True if the node or anything inside it that isn't its own button can be switched on and off. */
    fun toggles(node: AccessibilityNodeInfo): Boolean = node.isCheckable || (0 until node.childCount).any { index -> node.getChild(index)?.let { !it.isClickable && toggles(it) } == true }

    fun viewName(node: AccessibilityNodeInfo) = node.viewIdResourceName?.substringAfter('/').orEmpty()

    private fun kind(node: AccessibilityNodeInfo) = when {
        node.isPassword -> "password"
        node.isEditable -> "field"
        node.isCheckable -> "switch"
        node.isClickable -> "button"
        node.isScrollable -> "list"
        else -> "text"
    }

    private fun state(node: AccessibilityNodeInfo) = buildString {
        if (node.isCheckable) append(if (node.isChecked) " (on)" else " (off)")
        if (node.isSelected) append(" (selected)")
        if (node.isEditable && node.isFocused) append(" (typing here)")
        if (!node.isEnabled) append(" (disabled)")
    }

    fun clickTarget(node: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        var at: AccessibilityNodeInfo? = node
        repeat(6) { if (at?.isClickable == true) return at; at = at?.parent }
        return null
    }

    /** Some apps accept the text and then ignore it. If so, it goes in through the keyboard, as when a person types. */
    fun type(node: AccessibilityNodeInfo, text: String, blind: () -> Unit = {}): Boolean {
        val took = node.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, Bundle().apply { putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text) })
        if (took) { SystemClock.sleep(150); if (!node.refresh() || text.isEmpty() || node.text?.toString()?.contains(text.take(20)) == true) return true }
        // The words can't be seen on the screen, so they're kept for the question before anything is sent.
        if (!(node.isFocused && keyboard(text)) && !took) return false
        blind(); return true
    }

    /** A card, code or PIN box, going by its own words, the label beside it and the keyboard it asks for. */
    fun forOwner(node: AccessibilityNodeInfo): Boolean = node.isPassword || secret(node.inputType) || Rules.ownersOnly("${node.hintText ?: ""} ${node.contentDescription ?: ""} ${viewName(node)}") ||
        node.labeledBy?.let { Rules.ownersOnly(label(it)) } == true || (node.isFocused && asks()?.let { secret(it.inputType) || Rules.ownersOnly("${it.hintText ?: ""} ${it.label ?: ""} ${it.fieldName ?: ""}") } == true)

    private fun asks() = if (android.os.Build.VERSION.SDK_INT < 33) null else service.inputMethod?.takeIf { it.currentInputStarted }?.currentInputEditorInfo?.takeIf { it.packageName == packageName() }

    /** The box the cursor is in, if the app describes it. */
    fun cursor(): AccessibilityNodeInfo? {
        fun look(node: AccessibilityNodeInfo, depth: Int): AccessibilityNodeInfo? = if (node.isFocused && (node.isEditable || node.isPassword)) node
            else if (depth > 60) null else (0 until node.childCount).firstNotNullOfOrNull { index -> node.getChild(index)?.let { look(it, depth + 1) } }
        return service.rootInActiveWindow?.let { look(it, 0) }
    }

    /** What the keyboard is typing into. Null for another app than the open one, and for every kind of password. */
    private fun editor(): android.view.inputmethod.EditorInfo? {
        if (android.os.Build.VERSION.SDK_INT < 33) return null
        val keys = service.inputMethod?.takeIf { it.currentInputStarted } ?: return null
        return keys.currentInputEditorInfo?.takeIf { it.packageName == packageName() && !secret(it.inputType) && !Rules.ownersOnly("${it.hintText ?: ""} ${it.label ?: ""} ${it.fieldName ?: ""}") }
    }

    /** Tells one box from another. Null if the app doesn't number them. */
    fun box(): String? = asks()?.fieldId?.takeIf { it > 0 }?.toString()

    /** True for something whose scrolling changes a value: a slider, a wheel or a number picker. */
    fun dial(node: AccessibilityNodeInfo): Boolean = node.rangeInfo != null || node.className?.let { kind -> listOf("Picker", "Spinner", "SeekBar", "Slider", "Wheel").any { it in kind } } == true

    fun typing(): Boolean = cursor() != null || editor()?.let { it.inputType != 0 } == true

    /** The keyboard itself has to offer a search key. Only if it says nothing about its key does the box's own name decide. */
    fun searches(): Boolean {
        val box = cursor(); if (box?.isPassword == true) return false
        val hint = "${box?.hintText ?: ""} ${box?.contentDescription ?: ""} ${box?.let(::viewName) ?: ""}"
        val key = editor()?.let { it.imeOptions and android.view.inputmethod.EditorInfo.IME_MASK_ACTION }
        return if (key != null && key != android.view.inputmethod.EditorInfo.IME_ACTION_UNSPECIFIED) key == android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH && (box == null || !Regex("(?i)message|chat|comment|reply|address|url|omnibox|location").containsMatchIn(hint)) else Rules.searchBox(hint)
    }

    /** Replaces what's in the box the keyboard is open for. */
    fun keyboard(text: String): Boolean {
        if (android.os.Build.VERSION.SDK_INT < 33 || editor()?.let { it.inputType != 0 } != true) return false
        val line = service.inputMethod?.currentInputConnection ?: return false
        line.getSurroundingText(4_000, 4_000, 0)?.let { line.deleteSurroundingText(it.selectionStart, it.text.length - it.selectionEnd) }
        line.commitText(text, 1, null); return true
    }

    fun enter(): Boolean {
        if (cursor()?.takeIf { !it.isPassword }?.performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_IME_ENTER.id) == true) return true
        if (android.os.Build.VERSION.SDK_INT < 33 || editor() == null) return false
        service.inputMethod?.currentInputConnection?.performEditorAction(android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH) ?: return false
        return true
    }

    fun settle() {
        var last = -1; val end = SystemClock.elapsedRealtime() + 1_200
        while (SystemClock.elapsedRealtime() < end) {
            SystemClock.sleep(120)
            val now = service.rootInActiveWindow?.let { fingerprint(it, 0) } ?: 0
            if (now == last) return
            last = now
        }
    }

    private fun fingerprint(node: AccessibilityNodeInfo, depth: Int): Int {
        var hash = 31 * (node.text?.hashCode() ?: 7) + node.childCount
        if (depth < 14) for (index in 0 until node.childCount) node.getChild(index)?.let { hash = 31 * hash + fingerprint(it, depth + 1) }
        return hash
    }

    companion object {
        fun secret(type: Int): Boolean { val kind = type and android.text.InputType.TYPE_MASK_CLASS; val sort = type and android.text.InputType.TYPE_MASK_VARIATION
            return (kind == android.text.InputType.TYPE_CLASS_TEXT && sort in setOf(android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD, android.text.InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD, android.text.InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD)) ||
                (kind == android.text.InputType.TYPE_CLASS_NUMBER && sort == android.text.InputType.TYPE_NUMBER_VARIATION_PASSWORD) }
        private val PLAIN_LISTS = listOf("RecyclerView", "ListView", ".ScrollView", "NestedScrollView")
const val MAX = 500 }
}
