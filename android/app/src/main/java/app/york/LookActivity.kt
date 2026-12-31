package app.york

import android.app.Activity
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.view.View
import android.view.inputmethod.EditorInfo
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Switch
import android.widget.Toast

/** Where the owner makes the character: by describing it, by picking each part, or by chance. */
class LookActivity : Activity() {
    private lateinit var ui: Ui
    private lateinit var stage: Stage
    private lateinit var scene: Scene
    private lateinit var parts: LinearLayout

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        ui = Ui(this); stage = Stage(this); scene = Scene(this, stage); parts = ui.column()
        val words = ui.field("An orange cat with a purple cape").apply { isSingleLine = true; imeOptions = EditorInfo.IME_ACTION_DONE; contentDescription = "Describe the character" }
        val create = { val old = Store.look; val new = Look.describe(words.text.toString(), old)
            if (new == old) Toast.makeText(this, "Try an animal or person, a color, or something to wear, such as \"a green frog with a crown\".", Toast.LENGTH_LONG).show() else { set(new); cheer() } }
        words.setOnEditorActionListener { _, _, _ -> create(); true }
        setContentView(ui.inset(ui.column().apply {
            addView(ui.header("Character"))
            addView(scene, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, ui.dp(270)).apply { leftMargin = ui.dp(20); rightMargin = ui.dp(20); bottomMargin = ui.dp(12) })
            scene.background = ui.shape(R.color.soft, 28); scene.clipToOutline = true
            addView(ScrollView(context).apply { addView(ui.column().apply {
                setPadding(ui.dp(20), 0, ui.dp(20), ui.dp(32))
                addView(ui.text("Describe it", 17f, bold = true), ui.wide(top = 4, bottom = 8)); addView(words, ui.wide(bottom = 10))
                addView(ui.row().apply { addView(ui.button("Create", true) { create() }, ui.rest()); addView(ui.button("Surprise me", false) { set(Look.random()); cheer() }, ui.rest().apply { leftMargin = ui.dp(10) }) }, ui.wide(bottom = 8))
                addView(parts)
            }) }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))
        }))
        scene.look(Store.look); scene.alone(); render(); parts.postDelayed(picture, 900)
    }

    override fun onResume() { super.onResume(); scene.resume() }
    override fun onPause() { scene.pause(); super.onPause() }
    override fun onDestroy() { parts.removeCallbacks(picture); scene.close(); Sprites.want(Store.look); super.onDestroy() }
    private fun cheer() { stage.actor.cheer(); scene.mood("wave") }

    private fun set(look: Look) { Store.look = look; stage.look = look; scene.look(look); render(); parts.removeCallbacks(picture); parts.postDelayed(picture, 900) }
    /** Once the owner stops choosing, the character is photographed for use over other apps. */
    private val picture = Runnable { scene.photograph(Store.look) }

    private fun render() {
        val now = Store.look; parts.removeAllViews()
        words("Kind", Look.Kind.entries, now.kind, { it.label }) { set(now.copy(kind = it)) }
        if (now.kind == Look.Kind.PERSON) {
            colors("Skin", Look.SKINS, Look.SKIN_NAMES, now.skin, Look.SKIN_ORDER) { set(now.copy(skin = it)) }
            words("Eye shape", Look.Shape.entries, now.shape, { it.label }) { set(now.copy(shape = it)) }
            words("Face", Look.Face.entries, now.face, { it.label }) { set(now.copy(face = it)) }
            words("Beard", Look.Beard.entries, now.beard, { it.label }) { set(now.copy(beard = it)) }
            words("Hair", Look.Style.entries, now.style, { it.label }) { set(now.copy(style = it)) }
        }
        colors(if (now.kind == Look.Kind.PERSON) "Hair color" else "Main color", Look.COLORS, Look.NAMES, now.hair) { set(now.copy(hair = it)) }
        colors("Outfit", Look.COLORS, Look.NAMES, now.outfit) { set(now.copy(outfit = it)) }
        val robot = now.kind == Look.Kind.ROBOT
        words("Clothes", Look.Wear.entries.filter { robot || it != Look.Wear.PLAIN }, if (robot || now.wear != Look.Wear.PLAIN) now.wear else Look.Wear.HOODIE, { it.label }) { set(now.copy(wear = it)) }
        words("Hat or head covering", Look.Hat.entries, now.hat, { it.label }) { set(now.copy(hat = it)) }
        words("On its back", Look.Gear.entries, now.gear, { it.label }) { set(now.copy(gear = it)) }
        colors("Hat, bag and shoes", Look.COLORS, Look.NAMES, now.extra) { set(now.copy(extra = it)) }
        words("Eyes", Look.Eyes.entries, now.eyes, { it.label }) { set(now.copy(eyes = it)) }
        words("Size on screen", listOf(0, 1, 2), Store.buddySize, { listOf("Small", "Medium", "Large")[it] }) { Store.buddySize = it; render() }
        parts.addView(ui.row().apply {
            addView(ui.column().apply { addView(ui.text("Bathrobe at night", 17f, bold = true)); addView(ui.text("From 9 PM to 5 AM it wears a bathrobe instead of the clothes you picked.", 15f, R.color.quiet)) }, ui.rest())
            addView(Switch(context).apply { isChecked = Store.robe; contentDescription = "Bathrobe at night"; setOnClickListener { Store.robe = isChecked } }, ui.size(56, 48, left = 8))
        }, ui.wide(top = 22))
        parts.addView(ui.row().apply {
            addView(ui.column().apply { addView(ui.text("Show it over other apps", 17f, bold = true)); addView(ui.text("It appears when you say \"Hey ${Store.wakeWord}\" and while ${Store.name} works. Touch and drag it to move it out of the way.", 15f, R.color.quiet)) }, ui.rest())
            addView(Switch(context).apply { isChecked = Store.buddy; contentDescription = "Show it over other apps"; setOnClickListener { Store.buddy = isChecked } }, ui.size(56, 48, left = 8))
        }, ui.wide(top = 22))
    }

    private fun strip(title: String, items: List<View>) {
        parts.addView(ui.text(title, 17f, bold = true).apply { isAccessibilityHeading = true }, ui.wide(top = 18, bottom = 8))
        // The chosen one may be off to the side, so bring it into view.
        parts.addView(HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false; addView(ui.row().apply { items.forEach { addView(it, (it.layoutParams as? LinearLayout.LayoutParams ?: LinearLayout.LayoutParams(-2, -2)).apply { rightMargin = ui.dp(8) }) } }); post { items.firstOrNull { it.isSelected }?.let { scrollTo(maxOf(0, it.left - ui.dp(80)), 0) } } })
    }

    private fun <T> words(title: String, all: List<T>, chosen: T, name: (T) -> String, pick: (T) -> Unit) = strip(title, all.map { one ->
        ui.smallButton(name(one)) { pick(one) }.apply { isSelected = one == chosen; if (isSelected) { background = ui.shape(R.color.accent, 18); setTextColor(ui.color(R.color.on_accent)) } }
    })

    private fun colors(title: String, all: IntArray, names: List<String>, chosen: Int, order: List<Int> = all.indices.toList(), pick: (Int) -> Unit) = strip(title, order.map { index -> val color = all[index]
        View(this).apply {
            contentDescription = "$title: ${names[index]}"; isSelected = index == chosen; isClickable = true; isFocusable = true; layoutParams = ui.size(48, 48)
            background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(color); setStroke(ui.dp(if (index == chosen) 4 else 1), ui.color(if (index == chosen) R.color.accent else R.color.line)) }
            setOnClickListener { pick(index) }
        }
    })
}
