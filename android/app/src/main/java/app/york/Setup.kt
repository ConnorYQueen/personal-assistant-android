package app.york

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Toast

object Setup {
    val permissions = arrayOf(Manifest.permission.RECORD_AUDIO, Manifest.permission.READ_CONTACTS, Manifest.permission.READ_SMS, Manifest.permission.SEND_SMS)
    fun has(context: Context, permission: String) = context.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED
    fun allowed(context: Context) = permissions.all { has(context, it) }
    fun awake(context: Context) = context.getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(context.packageName)
    fun left(context: Context) = listOf(if (Store.direct) Store.modelReady else Store.pairing != null, YorkService.current != null, allowed(context), awake(context)).count { !it }
}

class SettingsActivity : Activity() {
    private lateinit var ui: Ui
    private lateinit var body: LinearLayout
    private lateinit var tabs: LinearLayout
    private lateinit var scroll: ScrollView
    /** Short names, so all of them fit side by side. */
    private enum class Tab(val label: String) { SETUP("Setup"), VOICE("Voice"), LOOK("Look"), APPS("Apps"), ALERTS("Alerts"), PRIVACY("Privacy") }
    private var tab = Tab.SETUP
    private val refresh = { render() }

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        ui = Ui(this); state?.getString("tab")?.let { saved -> tab = Tab.entries.firstOrNull { it.name == saved } ?: tab }
        tabs = ui.row().apply { setPadding(ui.dp(16), ui.dp(2), ui.dp(16), ui.dp(6)) }
        body = ui.column().apply { setPadding(ui.dp(20), ui.dp(4), ui.dp(20), ui.dp(32)) }
        setContentView(ui.inset(ui.column().apply {
            addView(ui.header("Settings"))
            // Scrolls sideways only if the owner's text size is too big for all of them.
            addView(HorizontalScrollView(context).apply { isFillViewport = true; isHorizontalScrollBarEnabled = false; addView(tabs) }, ui.wide())
            scroll = ScrollView(context).apply { addView(body) }
            addView(scroll, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))
        }))
    }

    override fun onSaveInstanceState(state: Bundle) { super.onSaveInstanceState(state); state.putString("tab", tab.name) }

    private fun showTabs() {
        tabs.removeAllViews()
        Tab.entries.forEach { one -> val here = one == tab
            tabs.addView(ui.text(one.label, 14f, if (here) R.color.ink else R.color.quiet, bold = true).apply {
                gravity = Gravity.CENTER; maxLines = 1; minimumHeight = ui.dp(48); setPadding(ui.dp(7), 0, ui.dp(7), 0)
                if (here) background = ui.shape(R.color.soft, 16)
                isSelected = here; accessibilityDelegate = object : View.AccessibilityDelegate() { override fun onInitializeAccessibilityNodeInfo(host: View, info: android.view.accessibility.AccessibilityNodeInfo) { super.onInitializeAccessibilityNodeInfo(host, info); info.className = "android.app.ActionBar\$Tab" } }
                setOnClickListener { if (tab != one) { tab = one; render(); scroll.scrollTo(0, 0) } }
            }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)) }
    }

    override fun onResume() { super.onResume(); Status.watchers.add(refresh); render() }
    override fun onPause() { body.removeCallbacks(refresh); Status.watchers.remove(refresh); super.onPause() }

    private fun render() {
        showTabs(); body.removeAllViews()
        body.removeCallbacks(refresh); if (Local.load(this).first in setOf(Local.Load.WAITING, Local.Load.COMING)) body.postDelayed(refresh, 2_000)
        when (tab) { Tab.SETUP -> { setup(); brain() }; Tab.VOICE -> assistant(); Tab.LOOK -> character(); Tab.APPS -> apps(); Tab.ALERTS -> alerts(); Tab.PRIVACY -> privacy() }
    }

    private fun tick(yes: Boolean) = ui.picture(R.drawable.ic_check, if (yes) R.color.good else R.color.line)

    private fun setup() {
        val on = YorkService.current != null
        section("Setup")
        card(
            if (Store.direct && !Store.providerChosen) step(false, "Add your own API key", "Choose a provider, then paste your key") { chooseProvider() }
            else if (Store.direct) step(Store.modelReady, "Add your ${Store.provider.who} API key".replace("Your provider", "provider's"), if (Store.modelReady) "Saved and encrypted on this phone" else if (Store.hasModelKey) "Now choose a model" else "Paste a key from ${Store.provider.keys.ifEmpty { "your provider" }}") { if (!Store.hasModelKey) askForKey() else if (!Store.modelReady) pickModel(false) else keyOptions() }
            else step(Store.pairing != null, "Pair with your server", if (Store.pairing == null) "Paste the code your server shows" else if (on) Status.link else "Paired") { askForCode() },
            step(on, "Turn on Personal Assistant in Accessibility", if (on) "${Store.name} can use the apps you choose" else "Find Personal Assistant under Downloaded apps") { startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) },
            step(Setup.allowed(this), "Microphone, contacts and texts", if (Setup.allowed(this)) "Allowed" else "Needed for voice and texting") { if (Setup.allowed(this)) details() else requestPermissions(Setup.permissions, 1) },
            step(Setup.awake(this), "Stay connected with the screen off", if (Setup.awake(this)) "Allowed" else "Stops Android from putting ${Store.name} to sleep") {
                if (!Setup.awake(this)) startActivity(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:$packageName")))
            },
        )
        if (!on) {
            body.addView(ui.text("If Android says ${Store.name} is restricted, open App info, tap the three dots and choose Allow restricted settings.", 15f, R.color.quiet), ui.wide(top = 14, bottom = 10))
            body.addView(ui.button("Open App info", false) { details() }, ui.wide())
        }
    }

    private fun assistant() {
        section("Assistant")
        card(
            line("Name", Store.name) { rename() },
            line("Hands-free listening", if (YorkService.current == null && Store.handsFree) "Finish the Accessibility step first" else if (!Store.handsFree) "Off. Turn on to say \"Hey ${Store.wakeWord}\" from any app" else ListenService.state.note, ui.picture(R.drawable.ic_mic, if (Store.handsFree) R.color.accent else R.color.quiet)) { handsFree() },
            line("Wake phrase", "Hey ${Store.wakeWord}") { wakeWord() },
            line("Keep listening after an answer", if (!Store.handsFree) "Needs hands-free listening" else if (Store.follow) "On. You can reply without saying \"Hey ${Store.wakeWord}\"" else "Off. Say \"Hey ${Store.wakeWord}\" before each reply") { Store.follow = !Store.follow; render() },
            line("Show questions as text", if (Store.showsApprovals) "On. Before buying, sending or deleting, the question also fills the screen" else if (!Store.handsFree) "Off, but they show while hands-free listening is off" else "Off. They're asked out loud, and you answer yes or no", ui.picture(R.drawable.ic_check, if (Store.showsApprovals) R.color.good else R.color.line)) { Store.showsApprovals = !Store.showsApprovals; render() },
            line("Voice", Store.voiceLabel) { chooseVoice() },
            line("How to say names", Store.names.size.let { if (it == 0) "Teach it names it gets wrong" else if (it == 1) "1 name" else "$it names" }) { names() },
            line("Voice licenses", "Who made the voices, and the rules for using them") { voiceLicenses() },
        )
    }

    private fun character() {
        section("Character")
        card(line("How it looks", "Design it, and choose its size") { startActivity(Intent(this, LookActivity::class.java)) },
            line("Pop up over other apps", if (Store.buddy) "On. Appears when you say \"Hey ${Store.wakeWord}\"" else "Off. It only shows inside this app", tick(Store.buddy)) { Store.buddy = !Store.buddy; YorkService.stateChanged(); render() },
            line("Interact with apps", if (!Store.buddy) "Needs \"Pop up over other apps\"" else if (Store.buddyInApps) "On. Runs around and points at what ${Store.name} is using" else "Off. Leaves when ${Store.name} starts working in an app", tick(Store.buddy && Store.buddyInApps)) { if (Store.buddy) { Store.buddyInApps = !Store.buddyInApps; render() } },
            line("Live on the home screen", if (!Store.buddy) "Needs \"Pop up over other apps\"" else if (Store.background) "Working in the background. Say \"Show yourself\" to see it again" else if (Store.alive) "On. Plays on your home screen. Drag it to move it, or say \"Leave the screen\"" else "Off. Turn on for campfires, dancing, doors and windows", tick(Store.buddy && Store.alive)) { if (Store.buddy) { Store.alive = !Store.alive; render() } },
            line("Personality", "${Store.spirit.label}. ${Store.spirit.note}") { AlertDialog.Builder(this).setTitle("Personality").setSingleChoiceItems(Spirit.entries.map { "${it.label}\n${it.note}" }.toTypedArray(), Store.spirit.ordinal) { dialog, at -> dialog.dismiss(); Store.spirit = Spirit.entries[at]; render() }.setNegativeButton("Cancel", null).show() },
            line("Kick your icons", if (!Icons.able) "Needs Android 14 or newer" else if (Store.kicks) "On. Just for show: your icons never really move" else "Off", tick(Icons.able && Store.kicks)) { if (Icons.able) { Store.kicks = !Store.kicks; render() } })
        body.addView(ui.text("This only changes the animation. ${Store.name} works in your apps the same way with it off. To kick an icon, it takes a picture of the home screen, uses it on this phone and then forgets it. If you ask what it did, ${Store.name} is told which icon it kicked. It rests in battery saver.", 15f, R.color.quiet), ui.wide(top = 10))
    }

    private fun brain() {
        section("Brain")
        card(*listOfNotNull(
            line("Runs on", if (Store.direct) "A model, with your own API key" else "Your own server") { chooseBrain() },
            if (Store.direct) line("Provider", if (!Store.providerChosen) "Choose one" else Store.provider.label + if (Store.provider == Provider.CUSTOM) Store.customBase?.let { ", ${Uri.parse(it).host}" }.orEmpty() else "") { chooseProvider() } else null,
            if (Store.direct && Store.providerChosen && Store.provider == Provider.ANTHROPIC) line("Model", "${Store.modelChoice.label}. ${Store.modelChoice.note}") { chooseModel() } else null,
            if (Store.direct && Store.provider != Provider.ANTHROPIC) line("Model", Store.quickModel ?: "Choose one") { pickModel(false) } else null,
            if (Store.direct && Store.provider != Provider.ANTHROPIC && Store.quickModel != null) line("Model for harder requests", Store.strongModel ?: "Same model") { pickModel(true) } else null,
            line("Chat using the model on this phone", Local.note(this), tick(Store.local && Store.localReady && Store.localTrouble.isEmpty())) { chatLocally() },
        ).toTypedArray())
        body.addView(View(this), ui.wide(top = 10).apply { height = 0 })
        card(line("Test your setup", "Run ${Trial.asks.size} everyday requests and compare speed, cost and results") { startActivity(Intent(this, TrialActivity::class.java)) },
            line("Diagnostics", "What worked, how fast, and how often it needed you") { startActivity(Intent(this, DiagnosticsActivity::class.java)) })
        body.addView(ui.text("${Store.name} ${packageManager.getPackageInfo(packageName, 0).versionName}", 14f, R.color.quiet).apply { gravity = Gravity.CENTER }, ui.wide(top = 28))
    }

    private fun apps() {
        section("Apps")
        val count = Store.apps.size
        card(line("Apps ${Store.name} may use", "${if (count == 1) "1 app on" else "$count apps on"}, ${Store.trusted.size} trusted") { startActivity(Intent(this, AppsActivity::class.java)) },
            line("Phone's calendar", if (Setup.has(this, Manifest.permission.READ_CALENDAR)) "Can read your events" else "Tap to let it read your events") { if (Setup.has(this, Manifest.permission.READ_CALENDAR)) details() else requestPermissions(arrayOf(Manifest.permission.READ_CALENDAR), 4) })
    }

    private fun alerts() {
        section("Timed tasks")
        card(line("Timed tasks", Tasks.all.let { all -> val on = all.filter { it.on }; if (on.isEmpty()) "None on" else "${on.size} on." + on.mapNotNull { task -> task.next(java.time.ZonedDateTime.now())?.let { it to task } }.minByOrNull { it.first }?.let { " Next: ${it.second.ask}" }.orEmpty() }) { startActivity(Intent(this, TasksActivity::class.java)) })
        section("Notifications")
        val reads = Notices.allowed(this)
        card(line("Read notifications", if (reads) "Allowed. Tap to change it in Android's settings" else "Off. Lets you ask \"what did I miss?\", reply by voice, and start things when a message comes") { allowNotices() },
            line("Which apps", if (Store.noticeApps.isEmpty()) "None picked, so nothing is read" else "${Store.noticeApps.size} picked") { startActivity(Intent(this, NoticeAppsActivity::class.java)) })
        body.addView(ui.text("Android gives this permission for all apps at once. Only the ones you pick are read. The messages are never saved. If Packages and bills is on, the sender, day and amount are kept.", 15f, R.color.quiet), ui.wide(top = 10))
        section("Heads-ups")
        card(*HeadsUp.Kind.entries.map { kind -> val on = HeadsUp.on(kind)
            line(kind.label, if (!on) "Off. ${kind.note}" else when {
                kind == HeadsUp.Kind.LEAVE && !Setup.has(this, Manifest.permission.READ_CALENDAR) -> "On, but it isn't allowed to read your calendar yet"
                (kind == HeadsUp.Kind.SCAM || kind == HeadsUp.Kind.TRACK) && (!reads || Store.noticeApps.isEmpty()) -> "On, but notifications aren't set up yet"
                kind == HeadsUp.Kind.CALLER && !Calls.allowed(this) -> "On, but it isn't allowed to see calls yet"
                kind == HeadsUp.Kind.HABIT && !(Store.remembers && Store.learns) -> "On, but learning is off under Privacy"
                else -> "On. ${kind.note}"
            }, ui.picture(R.drawable.ic_check, if (on) R.color.good else R.color.line)) { headsUp(kind, !on) } }.toTypedArray())
        body.addView(ui.text("Quiet notifications, at most 4 a day and none at night, except the ones that can't wait. What it keeps about packages, bills and your requests is encrypted on this phone.", 15f, R.color.quiet), ui.wide(top = 10))
        section("Calls")
        card(line("Who is calling", if (Calls.allowed(this)) "Allowed. Ask \"who is calling?\" while it rings, or \"who called?\" later" else "Tap to let it see incoming calls and your call history") { if (Calls.allowed(this)) details() else requestPermissions(Calls.permissions, 6) })
        body.addView(ui.text("When you ask about a number that isn't in your contacts, it's looked up on the web.", 15f, R.color.quiet), ui.wide(top = 10))
    }

    private fun privacy() {
        section("Memory")
        card(line("Memory and personality", Memory.current.size.let { if (it == 0) "Nothing saved yet" else if (it == 1) "1 note" else "$it notes" }) { startActivity(Intent(this, MemoryActivity::class.java)) })
        section("Location")
        card(line("Your city", if (!Here.allowed(this)) "Tap to allow. Used for weather, places nearby and other local answers" else Store.here?.name?.ifEmpty { null }?.let { "Allowed. Last seen near ${it.substringBeforeLast(',')}" } ?: "Allowed. Looked up when an answer needs it") { if (Here.allowed(this)) details() else requestPermissions(arrayOf(Here.PERMISSION), 5) })
        card(line("When you arrive or leave", if (Places.allowed(this)) "Allowed. ${Memory.places.keys.let { if (it.isEmpty()) "Say \"this is home\" or \"this is work\" when you're there" else "Knows ${it.sorted().joinToString(" and ")}" }}" else "Off. For requests such as \"when I get home, remind me to call Mom\"") { arriving() })
        body.addView(ui.text("Arriving and leaving uses your exact location, which stays on the phone. For everything else, only your approximate location is used. The weather service gets it for a forecast, and ${if (Store.direct) "your model" else "your own server and its model"} gets it when a request is about where you are.", 15f, R.color.quiet), ui.wide(top = 10))
        section("Your phone")
        val number = Setup.has(this, Device.NUMBER) && Setup.has(this, Manifest.permission.READ_PHONE_STATE)
        card(line("Your phone number", if (Store.knowsNumber && number) "On. Ask \"what's my phone number?\"" else "Off", tick(Store.knowsNumber && number)) {
                if (Store.knowsNumber && number) { Store.knowsNumber = false; render() } else Welcome.ask(this, Need.NUMBER) { render(); if (Store.knowsNumber && !number) requestPermissions(arrayOf(Manifest.permission.READ_PHONE_STATE, Device.NUMBER), 6) }
            },
            line("Read phone settings", if (Store.readsSettings) "On. It can look, never change anything" else "Off", tick(Store.readsSettings)) { if (Store.readsSettings) { Store.readsSettings = false; render() } else Welcome.ask(this, Need.SETTINGS) { render() } })
        section("While locked")
        val locked = Store.whileLocked
        card(*Lookup.Kind.entries.map { kind -> line(kind.label, if (kind !in locked) "Off. ${kind.note}" else when {
            kind == Lookup.Kind.CALENDAR && !Setup.has(this, Manifest.permission.READ_CALENDAR) -> "On, but it isn't allowed to read your events yet"
            kind == Lookup.Kind.WEATHER -> if (Here.allowed(this) && Store.lockedHere) "On, for where you are" else Store.place?.let { "On, for ${it.name}" } ?: "On, but no place is chosen"
            kind == Lookup.Kind.NOTICES && (!Notices.allowed(this) || Store.noticeApps.isEmpty()) -> "On, but notifications aren't set up yet"
            else -> "On. ${kind.note}"
        }, ui.picture(R.drawable.ic_check, if (kind in locked) R.color.good else R.color.line)) { whileLocked(kind) } }.toTypedArray())
        body.addView(ui.text("Music controls, timers, new alarms, the flashlight, volume and battery level always work. Everything else, such as texts, email and your other apps, waits until you unlock, because Android keeps apps behind the lock and anyone nearby could ask.", 15f, R.color.quiet), ui.wide(top = 10))
        section("Safety")
        card(ui.text("${Store.name} always asks before it sends a text. In apps you trust, it also asks before taps that look like sending, buying, posting or deleting. In other apps, it asks before almost every tap.", 16f, R.color.quiet).apply { setPadding(ui.dp(18), ui.dp(16), ui.dp(18), ui.dp(16)) })
    }

    private fun section(name: String) = body.addView(ui.text(name, 15f, R.color.quiet, bold = true).apply { isAccessibilityHeading = true }, ui.wide(top = 20, bottom = 8))

    private fun card(vararg rows: View) {
        val card = ui.column().apply { background = ui.shape(R.color.card, 22, R.color.line); clipToOutline = true }
        rows.forEachIndexed { index, row ->
            if (index > 0) card.addView(View(this).apply { setBackgroundColor(ui.color(R.color.line)) }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, ui.dp(1)).apply { leftMargin = ui.dp(18) })
            card.addView(row)
        }
        body.addView(card, ui.wide())
    }

    private fun line(title: String, note: String, lead: View? = null, action: () -> Unit) = ui.row().apply {
        setPadding(ui.dp(18), ui.dp(14), ui.dp(12), ui.dp(14)); minimumHeight = ui.dp(72); filterTouchesWhenObscured = true
        lead?.let { addView(it, ui.size(28, 28, right = 14)) }
        addView(ui.column().apply { addView(ui.text(title, 17f, bold = true)); addView(ui.text(note, 15f, R.color.quiet)) }, ui.rest())
        addView(ui.picture(R.drawable.ic_chevron, R.color.quiet), ui.size(24, 24, left = 8))
        setOnClickListener { action() }
    }

    private fun step(done: Boolean, title: String, note: String, action: () -> Unit) = line(title, note, ui.picture(R.drawable.ic_check, if (done) R.color.good else R.color.page).apply {
        val pad = ui.dp(5); setPadding(pad, pad, pad, pad); background = ui.shape(if (done) R.color.soft else R.color.page, 14, if (done) null else R.color.quiet)
    }, action).apply { contentDescription = "$title. ${if (done) "Done" else "To do"}. $note" }

    private fun allowNotices() = AlertDialog.Builder(this).setTitle("Notification access").setMessage("Android will show this app in a list. Turning it on lets ${Store.name} see your notifications, dismiss them and use their buttons. ${Store.name} reads only the apps you pick, and always asks before it sends a reply.")
        .setPositiveButton("Open Android settings") { _, _ -> startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_DETAIL_SETTINGS).putExtra(Settings.EXTRA_NOTIFICATION_LISTENER_COMPONENT_NAME, Notices.component(this).flattenToString())) }.setNegativeButton("Cancel", null).show().let { }

    /** Android asks for these one at a time, and the second only in its own settings. */
    private fun arriving() { if (Places.allowed(this)) details() else if (!Places.fine(this)) requestPermissions(arrayOf(Here.PERMISSION, Manifest.permission.ACCESS_FINE_LOCATION), 7)
        else AlertDialog.Builder(this).setTitle("Allow all the time").setMessage("To notice that you arrived or left, Android has to allow location even while the app is closed. On the next screen, choose \"Allow all the time\".").setPositiveButton("Continue") { _, _ -> requestPermissions(arrayOf(Manifest.permission.ACCESS_BACKGROUND_LOCATION), 8) }.setNegativeButton("Cancel", null).show() }

    private fun details() = startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName")))

    override fun onRequestPermissionsResult(code: Int, names: Array<out String>, results: IntArray) {
        super.onRequestPermissionsResult(code, names, results)
        if (code != 3 && names.indices.any { results[it] != PackageManager.PERMISSION_GRANTED && !shouldShowRequestPermissionRationale(names[it]) }) details()
        if (code == 5 && Here.allowed(this)) {
            // Restarted while this screen is open, because that's when Android lets it use the location later.
            ListenService.update(this)
            kotlin.concurrent.thread(name = "york-here") { Here.place(applicationContext); runOnUiThread { if (!isDestroyed) render() } }
        }
        if (code == 7 && Places.fine(this) && !Places.always(this)) arriving()
        if (code == 8) Places.watch(applicationContext, again = true)
        if (code == 2 && Setup.has(this, Manifest.permission.RECORD_AUDIO)) handsFree()
        render()
    }

    /** Turns one kind of answer on or off for a locked phone, and helps with whatever it still needs. */
    private fun headsUp(kind: HeadsUp.Kind, on: Boolean) {
        val change = { HeadsUp.set(this, kind, on); render() }
        if (on && kind == HeadsUp.Kind.CALLER) AlertDialog.Builder(this).setTitle(kind.label).setMessage("When someone who isn't in your contacts calls, their number is looked up on Bing in a hidden browser window that isn't signed in to anything.${if (Store.modelReady) " ${Store.provider.who.replaceFirstChar { it.uppercase() }} then gets the number and the results to sum them up, which can cost a little." else ""}").setPositiveButton("Turn on") { _, _ -> change() }.setNegativeButton("Cancel", null).show() else change()
    }

    private fun whileLocked(kind: Lookup.Kind) {
        val on = { Store.whileLocked += kind; render() }
        val off = { Store.whileLocked -= kind; render() }
        val dialog = AlertDialog.Builder(this).setTitle("${kind.label} while locked").setNegativeButton("Cancel", null)
        when (kind) {
            Lookup.Kind.CALENDAR -> if (kind in Store.whileLocked && Setup.has(this, Manifest.permission.READ_CALENDAR)) return off() else dialog
                .setMessage("Anyone near your locked phone could ask what's on your calendar and hear the answer, including event names. A request you made before locking can read it too.")
                .setPositiveButton("Turn on") { _, _ -> on(); if (!Setup.has(this, Manifest.permission.READ_CALENDAR)) requestPermissions(arrayOf(Manifest.permission.READ_CALENDAR), 4) }
            Lookup.Kind.NOTICES -> if (kind in Store.whileLocked) return off() else dialog.setMessage("Anyone near your locked phone could ask what you missed and hear your messages, with the sender's name.").setPositiveButton("Turn on") { _, _ -> on() }
            Lookup.Kind.NOTES -> if (kind in Store.whileLocked) return off() else dialog.setMessage("Anyone near your locked phone could add a note or a reminder. Nobody can hear them until you unlock.").setPositiveButton("Turn on") { _, _ -> on() }
            Lookup.Kind.WEATHER -> {
                if (Here.allowed(this)) return if (kind in Store.whileLocked && Store.lockedHere) { Store.lockedHere = false; off() } else dialog.setMessage("Use the weather for wherever you are? Anyone near your locked phone could ask and hear which city you're in.").setPositiveButton("Turn on") { _, _ -> Store.lockedHere = true; on() }.apply { if (kind in Store.whileLocked) setNeutralButton("Turn off") { _, _ -> off() } }.show().let {}
                val field = ui.field("City").apply { isSingleLine = true; setText(Store.place?.name?.substringBefore(',').orEmpty()) }
                dialog.setMessage("Which place should it use? To use wherever you are instead, allow Location in Settings.")
                    .setView(ui.column().apply { setPadding(ui.dp(20), ui.dp(12), ui.dp(20), 0); addView(field) })
                    .setPositiveButton("Find") { _, _ -> findPlace(field.text.toString(), on) }
                if (kind in Store.whileLocked) dialog.setNeutralButton("Turn off") { _, _ -> off() }
            }
            Lookup.Kind.SEARCH -> {
                if (kind in Store.whileLocked) return off()
                dialog.setMessage("Anyone near your locked phone could ask a question. It's looked up on Bing in a hidden browser window that isn't signed in to anything, with nothing from your phone except the question.${if (Store.modelReady) "\n\n${Store.provider.who.replaceFirstChar { it.uppercase() }} then gets the question and the results to sum them up, which is billed to your API key." else ""}")
                    .setPositiveButton("Turn on") { _, _ -> on() }
            }
        }
        dialog.show()
    }

    private fun findPlace(name: String, found: () -> Unit) {
        if (name.isBlank()) return
        kotlin.concurrent.thread(name = "york-place") {
            val places = try { Lookup.places(name) } catch (_: Exception) { null }
            runOnUiThread {
                if (isDestroyed) return@runOnUiThread
                if (places.isNullOrEmpty()) return@runOnUiThread Toast.makeText(this, if (places == null) "The weather service didn't answer. Try again." else "No place found with that name.", Toast.LENGTH_LONG).show()
                AlertDialog.Builder(this).setTitle("Which one?").setSingleChoiceItems(places.map { it.name }.toTypedArray(), -1) { dialog, which -> dialog.dismiss(); Store.place = places[which]; found() }.setNegativeButton("Cancel", null).show()
            }
        }
    }

    private fun rename() {
        val field = ui.field("Name").apply { setText(Store.name); setSelectAllOnFocus(true); isSingleLine = true; filters = arrayOf(android.text.InputFilter.LengthFilter(24)) }
        val holder = ui.column().apply { setPadding(ui.dp(20), ui.dp(12), ui.dp(20), 0); addView(field) }
        AlertDialog.Builder(this).setTitle("What should it be called?").setMessage("It will answer to \"Hey\" and this name. Android keeps ${Store.APP} under the icon.").setView(holder)
            .setPositiveButton("Save") { _, _ ->
                Store.name = field.text.toString(); render()
                if (Store.name == Store.APP) answerTo(Wake.WORDS.first()) else tryWord(Store.name)
            }.setNegativeButton("Cancel", null).show()
    }

    private fun answerTo(word: String) {
        Store.wakeWord = word; ListenService.update(this); render()
        Toast.makeText(this, "The wake phrase is now \"Hey $word\".", Toast.LENGTH_LONG).show()
    }

    private fun tryWord(name: String) = Wake.check(this, name) { word ->
        if (isDestroyed) return@check
        if (word != null) return@check answerTo(word)
        AlertDialog.Builder(this).setTitle("It can't listen for \"$name\"").setMessage("The offline listener doesn't know that word. Try a spelling that sounds the same, or pick another wake phrase. For now it still answers to \"Hey ${Store.wakeWord}\".")
            .setPositiveButton("Choose a phrase") { _, _ -> wakeWord() }.setNegativeButton("Not now", null).show()
    }

    private fun wakeWord() {
        val words = (listOf(Store.wakeWord) + Wake.WORDS).distinct()
        AlertDialog.Builder(this).setTitle("Wake phrase").setSingleChoiceItems(words.map { "Hey $it" }.toTypedArray(), 0) { dialog, which -> dialog.dismiss(); answerTo(words[which]) }
            .setPositiveButton("Type another") { _, _ -> typeWord() }.setNegativeButton("Cancel", null).show()
    }

    private fun typeWord() {
        val field = ui.field("Name, such as Luna").apply { isSingleLine = true; filters = arrayOf(android.text.InputFilter.LengthFilter(24)) }
        val holder = ui.column().apply { setPadding(ui.dp(20), ui.dp(12), ui.dp(20), 0); addView(field) }
        AlertDialog.Builder(this).setTitle("Say \"Hey\" and…").setView(holder).setPositiveButton("Save") { _, _ -> field.text.toString().trim().takeIf { it.isNotEmpty() }?.let(::tryWord) }.setNegativeButton("Cancel", null).show()
    }

    private fun handsFree() {
        if (Store.handsFree) { Store.handsFree = false; ListenService.update(this); return render() }
        if (!Setup.has(this, Manifest.permission.RECORD_AUDIO)) return requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), 2)
        AlertDialog.Builder(this).setTitle("Listen for \"Hey ${Store.wakeWord}\"?")
            .setMessage("The microphone stays on, even with the screen off, so Android shows its microphone indicator and the battery drains faster. The phone checks for the phrase itself and keeps no recordings. After the phrase, your phone's speech recognition hears your request.\n\nAnyone near the phone can say the phrase. While the phone is locked, only pause, skip and volume work.")
            .setPositiveButton("Turn on") { _, _ ->
                Store.handsFree = true; ListenService.update(this); render()
                if (android.os.Build.VERSION.SDK_INT >= 33 && !Setup.has(this, Manifest.permission.POST_NOTIFICATIONS)) requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 3)
            }.setNegativeButton("Cancel", null).show()
    }

    private fun chooseVoice() = pickVoice("Tap a voice to hear it", Own.all.map { it.id to it.label }, "Phone's voices") {
        Toast.makeText(this, "Loading voices…", Toast.LENGTH_SHORT).show()
        Speaker.voices(applicationContext) { found ->
            if (isDestroyed) return@voices
            if (found.isEmpty()) { Toast.makeText(this, "Your phone has no offline voices.", Toast.LENGTH_LONG).show(); return@voices }
            val numbers = HashMap<String, Int>()
            pickVoice("Your phone's offline voices", found.map { voice ->
                val place = voice.locale.getDisplayCountry(java.util.Locale.ENGLISH).ifEmpty { voice.locale.displayLanguage }
                voice.name to "$place voice ${numbers.merge(place, 1, Int::plus)}"
            }, "Get more voices") { try { startActivity(Intent("com.android.settings.TTS_SETTINGS")) } catch (_: android.content.ActivityNotFoundException) { Toast.makeText(this, "Look for Text-to-speech in your phone's settings.", Toast.LENGTH_LONG).show() } }
        }
    }

    private fun pickVoice(title: String, voices: List<Pair<String, String>>, other: String, more: () -> Unit) {
        var chosen = voices.indexOfFirst { it.first == Store.voice }
        AlertDialog.Builder(this).setTitle(title)
            .setSingleChoiceItems(voices.map { it.second }.toTypedArray(), chosen) { _, which -> chosen = which; Speaker.preview(applicationContext, voices[which].first) }
            .setPositiveButton("Use this voice") { _, _ -> voices.getOrNull(chosen)?.let { Store.saveVoice(it.first, it.second) }; render() }
            .setNeutralButton(other) { _, _ -> more() }
            .setNegativeButton("Cancel", null).setOnDismissListener { Speaker.quiet() }.show()
    }

    private fun names() {
        val all = Store.names.toList()
        if (all.isEmpty()) return editName(null)
        AlertDialog.Builder(this).setTitle("How to say names")
            .setSingleChoiceItems(all.map { "${it.first}, said \"${it.second}\"" }.toTypedArray(), -1) { dialog, which -> dialog.dismiss(); editName(all[which]) }
            .setPositiveButton("Add a name") { _, _ -> editName(null) }.setNegativeButton("Close", null).show()
    }

    private fun editName(old: Pair<String, String>?) {
        val written = ui.field("Name, such as Siobhan").apply { isSingleLine = true; setText(old?.first.orEmpty()) }
        val said = ui.field("How it sounds, such as Shivawn").apply { isSingleLine = true; setText(old?.second.orEmpty()) }
        val hear = ui.smallButton("Hear it") { if (said.text.isNotBlank()) Speaker.tryName(applicationContext, said.text.toString().take(40)) }
        val holder = ui.column().apply { setPadding(ui.dp(20), ui.dp(12), ui.dp(20), 0); addView(written); addView(said, ui.wide(top = 12)); addView(hear, ui.wide(top = 12)) }
        val dialog = AlertDialog.Builder(this).setTitle(if (old == null) "Add a name" else "Change a name").setView(holder)
            .setPositiveButton("Save", null).setNegativeButton("Cancel", null)
            .apply { if (old != null) setNeutralButton("Remove") { _, _ -> Store.names = Store.names - old.first; render() } }
            .setOnDismissListener { Speaker.quiet() }.show()
        // Stays open if the name can't be saved, so nothing typed is lost.
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            try { Store.names = Names.with(if (old == null) Store.names else Store.names - old.first, written.text.toString(), said.text.toString()); dialog.dismiss(); render() }
            catch (error: Refused) { Toast.makeText(this, error.message, Toast.LENGTH_LONG).show() }
        }
    }

    private fun voiceLicenses() {
        val text = listOf("fast" to "Voices 1 to 10 and Robot: Supertonic 3 by Supertone", "slow" to "Voices 11 to 14: Kokoro 82M").joinToString("\n\n\n") { (folder, title) ->
            title + "\n\n" + assets.open("voices/$folder/LICENSE.txt").bufferedReader().use { it.readText() }
        }
        AlertDialog.Builder(this).setTitle("Voice licenses").setMessage(text).setPositiveButton("Close", null).show()
    }

    private fun chatLocally() {
        if (!Local.fits(this)) return AlertDialog.Builder(this).setTitle("Not on this phone").setMessage("The model needs a phone with at least 8 GB of memory. ${Store.name} works the same as before without it.").setPositiveButton("Close", null).show().let { }
        val (state, _) = Local.load(this)
        val ask = AlertDialog.Builder(this).setTitle("Chat using the model on this phone")
        fun turnOn() { Store.localTrouble = ""; Store.localGpu = true; Store.local = true; Local.warm(this); render() }
        when {
            state == Local.Load.WAITING || state == Local.Load.COMING -> ask.setMessage("The model is downloading over Wi-Fi. You can leave this screen.").setPositiveButton("Keep going", null).setNegativeButton("Cancel download") { _, _ -> Local.delete(this); render() }
            state == Local.Load.CHECKING -> return
            state == Local.Load.NONE -> ask.setMessage("${Store.name} can answer everyday chat, like jokes and how your day went, with a model that runs on this phone. That chat stays on your phone and doesn't cost anything, unless you then ask something it can't answer. Then the last bit of the chat goes along, so the online model can follow.\n\nQuestions about facts and anything in your apps still go to your online model, because this one is small and makes facts up.\n\nIt downloads 2.5 GB once, over Wi-Fi, and needs about 6 GB free while it installs. The model is Gemma 4 E2B by Google, under the Apache License 2.0.")
                .setPositiveButton("Download") { _, _ -> try { Local.download(this); turnOn() } catch (error: Refused) { android.widget.Toast.makeText(this, error.message, android.widget.Toast.LENGTH_LONG).show() } }.setNegativeButton("Not now", null)
            !Store.local || Store.localTrouble.isNotEmpty() -> ask.setMessage("Everyday chat will be answered on this phone. Facts and app work still go to your online model.").setPositiveButton("Turn on") { _, _ -> turnOn() }.setNeutralButton("Delete the model") { _, _ -> Local.delete(this); render() }.setNegativeButton("Cancel", null)
            else -> ask.setMessage("It's on. Turning it off keeps the download. Deleting the model frees 2.5 GB.").setPositiveButton("Turn off") { _, _ -> Store.local = false; Local.close(this); render() }.setNeutralButton("Delete the model") { _, _ -> Local.delete(this); render() }.setNegativeButton("Cancel", null)
        }
        ask.show()
    }

    private fun chooseBrain() {
        val names = arrayOf("Your own server", "A model, with your own API key")
        AlertDialog.Builder(this).setTitle("What should run ${Store.name}?").setSingleChoiceItems(names, if (Store.direct) 1 else 0) { dialog, which ->
            dialog.dismiss()
            if (which == 1 && !Store.direct) chooseProvider() else if (which == 0 && Store.direct) runOn(false)
        }.setNegativeButton("Cancel", null).show()
    }

    private fun chooseProvider() {
        val all = Provider.entries
        AlertDialog.Builder(this).setTitle("Which provider?").setSingleChoiceItems(all.map { it.label }.toTypedArray(), if (Store.direct && Store.providerChosen) Store.provider.ordinal else -1) { dialog, which ->
            dialog.dismiss()
            if (!Store.direct || !Store.providerChosen || all[which] != Store.provider) explainDirect(all[which])
        }.setNegativeButton("Cancel", null).show()
    }

    private fun explainDirect(provider: Provider) {
        val who = if (provider == Provider.ANTHROPIC) "Anthropic" else if (provider == Provider.CUSTOM) "the provider you choose" else provider.who
        AlertDialog.Builder(this).setTitle("Use ${if (provider == Provider.CUSTOM) "another provider" else provider.who}?")
            .setMessage("No server is needed, and your server can't control this phone while this is on.\n\nTo do what you ask, the phone sends your request, the names of your apps, and what's on screen in the apps you allow to $who${if (provider == Provider.OPENROUTER) ", which passes them to the company behind the model you pick" else ""}. Depending on what you ask and allow, it also sends texts, notifications, calendar events, contact names, your number, your location, photos, screenshots, saved notes and recent requests.\n\nCheck how they use your data: some free plans and models train on it. They bill your account for each request.\n\nSongs, music controls and \"Text Sam saying…\" are still handled on the phone.")
            .setPositiveButton("Continue") { _, _ ->
                keyTry.incrementAndGet(); Store.provider = provider; runOn(true)
                if (!Store.hasModelKey) askForKey() else if (!Store.modelReady) pickModel(false)
            }.setNegativeButton("Cancel", null).show()
    }

    /** Shows the provider's own list, and still takes a name typed by hand if there isn't one. */
    private fun pickModel(harder: Boolean) {
        val provider = Store.provider
        val base = Store.modelBase ?: return askForKey(); val key = Store.modelKey ?: return askForKey()
        Toast.makeText(this, "Loading models…", Toast.LENGTH_SHORT).show()
        OpenApi(base, key).models().whenComplete { found, _ -> runOnUiThread { if (!isDestroyed && Store.provider == provider) showModels(found.orEmpty(), harder) } }
    }

    private fun showModels(all: List<OpenApi.Info>, harder: Boolean) {
        val search = ui.field(if (all.isEmpty()) "Exact model name" else "Search models").apply { isSingleLine = true; inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS }
        var shown = all
        val rows = object : android.widget.BaseAdapter() {
            override fun getCount() = shown.size
            override fun getItem(index: Int) = shown[index]
            override fun getItemId(index: Int) = index.toLong()
            override fun getView(index: Int, old: View?, parent: android.view.ViewGroup): View {
                val view = old as? LinearLayout ?: ui.column().apply { setPadding(ui.dp(4), ui.dp(10), ui.dp(4), ui.dp(10)); addView(ui.text("", 17f, bold = true)); addView(ui.text("", 14f, R.color.quiet)) }
                val model = shown[index]
                (view.getChildAt(0) as android.widget.TextView).text = model.name
                (view.getChildAt(1) as android.widget.TextView).text = listOf(model.id, model.note).filter { it.isNotEmpty() && it != model.name }.joinToString("\n")
                return view
            }
        }
        val list = android.widget.ListView(this).apply { adapter = rows }
        val holder = ui.column().apply { setPadding(ui.dp(20), ui.dp(12), ui.dp(20), 0); addView(search, ui.wide(bottom = 8)); if (all.isNotEmpty()) addView(list, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, ui.dp(380))) }
        val use = { id: String -> if (harder) Store.strongModel = id else Store.quickModel = id; render() }
        val dialog = AlertDialog.Builder(this).setTitle(if (harder) "Model for harder requests" else "Which model?")
            .setMessage(if (all.isEmpty()) "The provider's list couldn't be loaded, so type the model's name." else if (harder) "The first model passes hard requests to this one." else "Pick one that can use tools. Newer mid-size models usually handle a phone well.")
            .setView(holder).setNegativeButton("Cancel", null)
            .setPositiveButton("Use typed name") { _, _ -> search.text.toString().trim().let { typed -> if (Regex("[!-~]{2,200}").matches(typed)) use(typed) else Toast.makeText(this, "That isn't a model name.", Toast.LENGTH_LONG).show() } }
        if (harder) dialog.setNeutralButton("Same model") { _, _ -> Store.strongModel = null; render() }
        val open = dialog.show()
        list.setOnItemClickListener { _, _, index, _ -> open.dismiss(); use(shown[index].id) }
        search.addTextChangedListener(object : android.text.TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: android.text.Editable?) { shown = Rules.searchApps(all, s.toString(), { it.name }, { it.id }); rows.notifyDataSetChanged() }
        })
    }

    private fun runOn(direct: Boolean) { Store.direct = direct; YorkService.current?.run { forgetConversation(); link.restart() }; render() }

    private fun chooseModel() {
        val all = Brain.Choice.entries
        AlertDialog.Builder(this).setTitle("Which model?").setSingleChoiceItems(all.map { "${it.label}\n${it.note}" }.toTypedArray(), Store.modelChoice.ordinal) { dialog, which -> dialog.dismiss(); Store.modelChoice = all[which]; render() }
            .setNegativeButton("Cancel", null).show()
    }

    private fun keyOptions() = AlertDialog.Builder(this).setTitle("${Store.provider.label} API key").setMessage("The key is saved and encrypted on this phone. It can't be shown again.")
        .setPositiveButton("Replace") { _, _ -> askForKey() }.setNeutralButton("Remove") { _, _ -> keyTry.incrementAndGet(); Store.modelKey = null; render() }.setNegativeButton("Cancel", null).show()

    private fun askForKey() {
        val provider = Store.provider
        val address = ui.field("https://api.example.com/v1").apply { setText(Store.customBase.orEmpty()); isSingleLine = true; inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_URI }
        val field = ui.field("API key").apply {
            inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD
            imeOptions = android.view.inputmethod.EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING; importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO; isSaveEnabled = false
        }
        val holder = ui.column().apply { setPadding(ui.dp(20), ui.dp(12), ui.dp(20), 0); if (provider == Provider.CUSTOM) addView(address, ui.wide(bottom = 10)); addView(field) }
        AlertDialog.Builder(this).setTitle(if (provider == Provider.CUSTOM) "Add your provider" else "Paste your ${provider.who} API key")
            .setMessage(if (provider == Provider.CUSTOM) "It must support the OpenAI-style chat API. Your key and everything the assistant reads go to this address, so only use one you trust." else "Create one at ${provider.keys}. If you can set a spending limit there, it's a good idea.").setView(holder)
            .setPositiveButton("Save") { _, _ ->
                val base = if (provider == Provider.CUSTOM) Provider.address(address.text.toString()) else provider.base
                if (provider == Provider.CUSTOM && base == null) Toast.makeText(this, "That address won't work. It must start with https://", Toast.LENGTH_LONG).show()
                else saveKey(provider, field.text.toString().trim(), base)
            }.setNegativeButton("Cancel", null).show().window?.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
    }

    private fun saveKey(provider: Provider, key: String, base: String?) {
        if (!Brain.usable(key)) return Toast.makeText(this, "That doesn't look like an API key.", Toast.LENGTH_LONG).show()
        Toast.makeText(this, "Checking the key…", Toast.LENGTH_SHORT).show()
        val mine = keyTry.incrementAndGet()
        kotlin.concurrent.thread(name = "york-key") {
            val checked = Brain.check(provider, base, key)
            runOnUiThread {
                if (keyTry.get() != mine || Store.provider != provider) return@runOnUiThread
                val problem = checked ?: try { Store.saveKey(provider, key, base); YorkService.current?.forgetConversation(); null } catch (_: Exception) { "This phone couldn't encrypt the key, so it wasn't saved." }
                if (isDestroyed) return@runOnUiThread
                render()
                Toast.makeText(this, problem ?: "Key saved.", Toast.LENGTH_LONG).show()
                if (problem == null && !Store.modelReady) pickModel(false)
            }
        }
    }

    private companion object { val keyTry = java.util.concurrent.atomic.AtomicInteger() }

    private fun askForCode() {
        val field = ui.field("york://pair#…")
        val holder = ui.column().apply { setPadding(ui.dp(20), ui.dp(12), ui.dp(20), 0); addView(field) }
        AlertDialog.Builder(this).setTitle("Paste your pairing code").setView(holder).setPositiveButton("Next") { _, _ -> pair(field.text.toString()) }.setNegativeButton("Cancel", null).show()
    }

    private fun pair(code: String) {
        val pairing = Rules.pairing(code) ?: return Toast.makeText(this, "That isn't a pairing code.", Toast.LENGTH_LONG).show()
        AlertDialog.Builder(this).setTitle("Let this server control ${Store.name}?")
            .setMessage("${Uri.parse(pairing.url).authority}\n\nOnly continue if this is your own server and you just asked for this code.")
            .setPositiveButton("Pair") { _, _ -> Store.pairing = pairing; YorkService.current?.link?.restart(); render() }.setNegativeButton("Cancel", null).show()
    }
}
