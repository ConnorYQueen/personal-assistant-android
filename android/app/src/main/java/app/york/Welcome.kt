package app.york

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.widget.LinearLayout
import android.widget.ScrollView

/** Everything the assistant needs from Android, in the order it asks. Whatever is already allowed is skipped. */
enum class Need(val label: String, val why: String) {
    BASICS("Microphone, contacts, texts, calls, calendar, location and notifications", "Android asks about each one. Say no to any you don't want. With calendar and location you also get a morning rundown and a heads-up when it's time to leave. You can turn those off in Settings."),
    AWAKE("Stay awake in the background", "So it hears you with the screen off."),
    APPS("Use your apps", "Under Downloaded apps, choose Personal Assistant and turn it on."),
    NOTICES("Read notifications", "Reads messages only from the apps you pick later. Also lets it see and control what's playing."),
    NUMBER("Know your phone number", "So it can tell you your number, or fill it in when you ask."),
    SETTINGS("Read your phone's settings", "To answer things like how much storage is left. It can only look, never change anything."),
    ALWAYS("Location all the time", "For \"when I get home\" requests. Choose Allow all the time.");

    fun met(context: Context) = when (this) {
        BASICS -> Welcome.basics.all { Setup.has(context, it) }; AWAKE -> Setup.awake(context); APPS -> YorkService.current != null || Welcome.serviceOn(context)
        NOTICES -> Notices.allowed(context); NUMBER -> Store.knowsNumber; SETTINGS -> Store.readsSettings; ALWAYS -> Places.always(context)
    }
}

object Welcome {
    /** The app's own yes or no, for the two things Android doesn't ask about clearly. */
    fun ask(page: Activity, need: Need, then: () -> Unit) {
        val number = need == Need.NUMBER
        android.app.AlertDialog.Builder(page).setTitle(if (number) "Let ${Store.name} know your phone number?" else "Let ${Store.name} read your phone's settings?")
            .setMessage(if (number) "It can tell you your number and type it where you ask. The number goes to the AI model you use, but never into a web search." else "It can open pages such as Battery, Storage and Wi-Fi and read them to answer you. It can't tap, type or change anything there. What it reads goes to the AI model you use.")
            .setPositiveButton("Allow") { _, _ -> if (number) Store.knowsNumber = true else Store.readsSettings = true; then() }.setNegativeButton("Don't allow") { _, _ -> then() }.setOnCancelListener { then() }.show()
    }
    val basics = arrayOf(Manifest.permission.RECORD_AUDIO, Manifest.permission.POST_NOTIFICATIONS, Manifest.permission.READ_CONTACTS, Manifest.permission.READ_SMS, Manifest.permission.SEND_SMS, Manifest.permission.READ_PHONE_STATE, Device.NUMBER, Manifest.permission.READ_CALL_LOG,
        Manifest.permission.READ_CALENDAR, Manifest.permission.ACCESS_COARSE_LOCATION, Manifest.permission.ACCESS_FINE_LOCATION).filter { android.os.Build.VERSION.SDK_INT >= 33 || it != Manifest.permission.POST_NOTIFICATIONS }
    fun missing(context: Context) = Need.entries.filter { !it.met(context) }
    /** Once for each version, and only if something is missing. */
    fun due(context: Context) = Store.asked < version(context) && missing(context).isNotEmpty()
    fun version(context: Context) = context.packageManager.getPackageInfo(context.packageName, 0).longVersionCode.toInt()
    /** Right after an update the service may still be starting, though it's turned on. */
    fun serviceOn(context: Context) = Settings.Secure.getString(context.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES).orEmpty().split(':').any { android.content.ComponentName.unflattenFromString(it) == android.content.ComponentName(context, YorkService::class.java) }
}

/** The first thing after installing or updating: one tap, and it asks for everything that's missing, one after another. */
class WelcomeActivity : Activity() {
    private lateinit var ui: Ui
    private lateinit var list: LinearLayout
    private val queue = ArrayDeque<Need>()
    private var asking: Need? = null
    private var started = false

    override fun onCreate(state: Bundle?) {
        super.onCreate(state); ui = Ui(this); list = ui.column(); Store.asked = Welcome.version(this)
        state?.let { started = it.getBoolean("started"); it.getString("asking")?.let { name -> asking = Need.valueOf(name) }; it.getStringArrayList("left")?.mapTo(queue) { name -> Need.valueOf(name) } }
        setContentView(ui.inset(ui.column().apply { addView(ui.column().apply {
            setPadding(ui.dp(20), ui.dp(20), ui.dp(20), ui.dp(20))
            addView(ScrollView(context).apply { addView(list) }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))
            addView(ui.button("Continue", true) { if (Welcome.missing(this@WelcomeActivity).isEmpty()) finish() else { started = true; queue.clear(); queue += Welcome.missing(this@WelcomeActivity); next() } }, ui.wide(top = 12))
            addView(ui.button("Not now", false) { finish() }, ui.wide(top = 8))
        }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.MATCH_PARENT)) }))
    }
    override fun onSaveInstanceState(state: Bundle) { super.onSaveInstanceState(state); state.putBoolean("started", started); state.putString("asking", asking?.name); state.putStringArrayList("left", ArrayList(queue.map { it.name })) }

    override fun onResume() {
        super.onResume(); render()
        // Back from one of Android's own screens: go on to the next.
        if (asking.let { it == Need.AWAKE || it == Need.APPS || it == Need.NOTICES }) { asking = null; list.postDelayed({ if (!isFinishing && asking == null) next() }, 400) }
    }
    override fun onRequestPermissionsResult(code: Int, names: Array<out String>, results: IntArray) { super.onRequestPermissionsResult(code, names, results); asking = null; ListenService.update(this); render(); next() }

    private fun next() {
        while (queue.isNotEmpty() && queue.first().met(this)) queue.removeFirst()
        val need = queue.removeFirstOrNull() ?: return if (Welcome.missing(this).isEmpty()) finish() else render()
        // Android doesn't offer "all the time" until location is allowed at all.
        if (need == Need.ALWAYS && !Places.fine(this)) return next()
        asking = need
        try { when (need) {
            Need.BASICS -> requestPermissions(Welcome.basics.filter { !Setup.has(this, it) }.toTypedArray(), 1)
            Need.AWAKE -> startActivity(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:$packageName")))
            Need.APPS -> startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
            Need.NOTICES -> startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_DETAIL_SETTINGS).putExtra(Settings.EXTRA_NOTIFICATION_LISTENER_COMPONENT_NAME, Notices.component(this).flattenToString()))
            // Android has no question for these, so the app asks.
            Need.NUMBER -> Welcome.ask(this, need) { asking = null; render(); next() }
            Need.SETTINGS -> Welcome.ask(this, need) { asking = null; render(); next() }
            Need.ALWAYS -> requestPermissions(arrayOf(Manifest.permission.ACCESS_BACKGROUND_LOCATION), 2)
        } } catch (_: android.content.ActivityNotFoundException) { asking = null; next() }
    }

    private fun render() {
        list.removeAllViews(); val missing = Welcome.missing(this)
        list.addView(ui.text(if (missing.isEmpty()) "You're all set" else if (started) "Almost there" else "Let's get set up", 28f, bold = true))
        list.addView(ui.text(if (missing.isEmpty()) "${Store.name} has everything it needs." else if (started) "These are still off. Tap Continue to try again, or change them later in Settings." else "${Store.name} needs a few permissions. Tap Continue and it asks for each one in turn.", 17f, R.color.quiet), ui.wide(top = 8, bottom = 16))
        for (need in missing) list.addView(ui.column().apply { background = ui.shape(R.color.soft, 18); setPadding(ui.dp(16), ui.dp(14), ui.dp(16), ui.dp(14)); addView(ui.text(need.label, 17f, bold = true)); addView(ui.text(need.why, 15f, R.color.quiet), ui.wide(top = 2)) }, ui.wide(bottom = 10))
        val refused = started && (Need.BASICS in missing || Need.ALWAYS in missing)
        if (refused) list.addView(ui.text("If Continue doesn't ask about something again, Android has stored a no. Open App info, then Permissions, to change it.", 15f, R.color.quiet), ui.wide(top = 4, bottom = 8))
        if (Need.APPS in missing) list.addView(ui.text("If Android says the app is restricted, open App info, tap the three dots and choose Allow restricted settings.", 15f, R.color.quiet), ui.wide(top = 4, bottom = 8))
        if (refused || Need.APPS in missing) list.addView(ui.button("Open App info", false) { startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName"))) }, ui.wide())
    }
}
