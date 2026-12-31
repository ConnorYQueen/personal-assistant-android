package app.york

import android.app.Activity
import android.content.res.ColorStateList
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.WindowInsets
import android.widget.Button
import android.widget.EditText
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView

/** York's look in one place: colours come from res/values and res/values-night. */
class Ui(private val activity: Activity) {
    fun dp(value: Int) = (value * activity.resources.displayMetrics.density).toInt()
    fun color(id: Int) = activity.getColor(id)

    fun shape(fill: Int, radius: Int, border: Int? = null) = GradientDrawable().apply {
        setColor(color(fill)); cornerRadius = dp(radius).toFloat(); border?.let { setStroke(dp(1), color(it)) }
    }
    private fun pressable(shape: GradientDrawable) = RippleDrawable(ColorStateList.valueOf(color(R.color.ink) and 0x00FFFFFF or 0x22000000), shape, shape)

    fun wide(top: Int = 0, bottom: Int = 0) = LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(top); bottomMargin = dp(bottom) }
    fun rest() = LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f)
    fun size(width: Int, height: Int, left: Int = 0, right: Int = 0, bottom: Int = 0) =
        LinearLayout.LayoutParams(dp(width), dp(height)).apply { leftMargin = dp(left); rightMargin = dp(right); bottomMargin = dp(bottom) }

    fun column() = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
    fun row() = LinearLayout(activity).apply { gravity = Gravity.CENTER_VERTICAL }

    fun text(value: String, size: Float, tint: Int = R.color.ink, bold: Boolean = false) = TextView(activity).apply {
        text = value; textSize = size; setTextColor(color(tint)); setLineSpacing(0f, 1.12f)
        if (bold) { typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL); letterSpacing = -0.01f }
    }

    fun button(label: String, main: Boolean, action: () -> Unit) = Button(activity).apply {
        text = label; isAllCaps = false; textSize = 17f; minHeight = dp(56); stateListAnimator = null; filterTouchesWhenObscured = true
        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        setTextColor(color(if (main) R.color.on_accent else R.color.accent))
        background = pressable(shape(if (main) R.color.accent else R.color.soft, 18))
        setPadding(dp(20), 0, dp(20), 0)
        setOnClickListener { action() }
    }

    fun smallButton(label: String, action: () -> Unit) = button(label, false, action).apply { textSize = 15f; minHeight = dp(48); minimumHeight = dp(48); minWidth = 0; minimumWidth = 0; setPadding(dp(16), 0, dp(16), 0) }

    fun icon(drawable: Int, says: String, tint: Int = R.color.ink, fill: Int? = null, action: () -> Unit) = ImageButton(activity).apply {
        setImageResource(drawable); contentDescription = says; imageTintList = ColorStateList.valueOf(color(tint)); filterTouchesWhenObscured = true
        background = pressable(shape(fill ?: R.color.page, 40)); setOnClickListener { action() }
    }

    fun picture(drawable: Int, tint: Int) = ImageView(activity).apply { setImageResource(drawable); imageTintList = ColorStateList.valueOf(color(tint)); importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO }

    fun mark() = ImageView(activity).apply { setImageResource(R.drawable.ic_york_front); scaleType = ImageView.ScaleType.CENTER_CROP; scaleX = 1f; background = shape(R.color.brand, 16); clipToOutline = true; importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO }

    fun field(hint: String) = EditText(activity).apply {
        this.hint = hint; textSize = 17f; setTextColor(color(R.color.ink)); setHintTextColor(color(R.color.quiet)); minHeight = dp(52)
        background = shape(R.color.card, 26, R.color.line); setPadding(dp(20), dp(12), dp(20), dp(12))
    }

    fun header(title: String): LinearLayout = row().apply {
        setPadding(dp(8), dp(8), dp(20), dp(8))
        addView(icon(R.drawable.ic_back, "Back") { activity.finish() }, size(48, 48, right = 4))
        addView(text(title, 24f, bold = true).apply { isAccessibilityHeading = true }, rest())
    }

    /** Draws behind the system bars and keeps content clear of them and the keyboard. */
    fun inset(root: View): View {
        activity.window.setDecorFitsSystemWindows(false)
        root.setBackgroundColor(color(R.color.page))
        root.setOnApplyWindowInsetsListener { view, insets ->
            val edge = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout() or WindowInsets.Type.ime())
            view.setPadding(edge.left, edge.top, edge.right, edge.bottom); WindowInsets.CONSUMED
        }
        return root
    }
}
