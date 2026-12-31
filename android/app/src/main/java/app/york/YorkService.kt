package app.york

import android.accessibilityservice.AccessibilityService
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.widget.TextView

class YorkService : AccessibilityService() {
    lateinit var link: Link
        private set
    lateinit var actions: Actions
        private set
    /** Loaded on first use, so a problem in the Claude kit can't affect VPS mode. */
    private val thinking = lazy { Brain(actions::run, during = { work -> working(work) }, web = { query, live -> Web.search(this, query, live) }) }
    val brain: Brain by thinking
    private val main = Handler(Looper.getMainLooper())
    private var pill: TextView? = null
    private var active = 0
    val buddy by lazy { Buddy(this) }
    private var clear = false
    /** Takes the assistant's own things off the screen for a moment. Not on the main thread. */
    fun <T> clearly(work: () -> T): T {
        val show = { on: Boolean -> main.post { clear = !on; buddy.hide(!on); pill?.visibility = if (on) android.view.View.VISIBLE else android.view.View.INVISIBLE } }
        show(false); android.os.SystemClock.sleep(350)
        try { return work() } finally { show(true) }
    }
    /** Call on the main thread. */
    val busy: Boolean get() = active > 0

    /** Android only sends this to receivers registered while running. */
    private val unlock = object : android.content.BroadcastReceiver() { override fun onReceive(context: android.content.Context, intent: android.content.Intent) { Tasks.unlocked(applicationContext); HeadsUp.unlocked(applicationContext); look() } }
    private val dark = object : android.content.BroadcastReceiver() { override fun onReceive(context: android.content.Context, intent: android.content.Intent) { main.removeCallbacks(looking); if (intent.action != android.content.Intent.ACTION_SCREEN_OFF) { main.postDelayed(looking, 350); return }; home(false); if (!busy) buddy.remove() } }

    private val calls = Calls.Receiver()
    private val power = object : android.content.BroadcastReceiver() { override fun onReceive(context: android.content.Context, intent: android.content.Intent) { if (intent.action != android.content.Intent.ACTION_BATTERY_LOW) buddy.plugged(); Events.happened(applicationContext, if (intent.action == android.content.Intent.ACTION_BATTERY_LOW) Event.Kind.LOW else Event.Kind.PLUGGED) } }

    override fun onServiceConnected() {
        // Lets it type through the keyboard, for apps whose text boxes can't be filled in directly.
        if (android.os.Build.VERSION.SDK_INT >= 33) serviceInfo?.let { serviceInfo = it.apply { flags = flags or android.accessibilityservice.AccessibilityServiceInfo.FLAG_INPUT_METHOD_EDITOR } }
        Store.askAgain()
        actions = Actions(this)
        link = Link(this, actions::run)
        current = this
        link.start()
        Tasks.setAll(this); HeadsUp.arm(this)
        registerReceiver(unlock, android.content.IntentFilter(android.content.Intent.ACTION_USER_PRESENT), RECEIVER_NOT_EXPORTED)
        // Only Android itself can send this one.
        registerReceiver(calls, android.content.IntentFilter(android.telephony.TelephonyManager.ACTION_PHONE_STATE_CHANGED), RECEIVER_EXPORTED)
        registerReceiver(power, android.content.IntentFilter(android.content.Intent.ACTION_POWER_CONNECTED).apply { addAction(android.content.Intent.ACTION_BATTERY_LOW) }, RECEIVER_NOT_EXPORTED)
        registerReceiver(dark, android.content.IntentFilter(android.content.Intent.ACTION_SCREEN_OFF).apply { addAction(android.content.Intent.ACTION_SCREEN_ON); addAction(android.os.PowerManager.ACTION_POWER_SAVE_MODE_CHANGED) }, RECEIVER_NOT_EXPORTED)
        watch(); ListenService.update(this)
        // An update can change how the character looks, so its pictures are taken before it's called.
        main.postDelayed({ if (current === this && Store.buddy) Sprites.want(Store.look) }, 8_000)
        Status.changed()
    }

    // The character's home screen life only needs to know when the home screen is in front, and when its pages slide. Nothing on it is read or kept for that.
    private var watching = false; @Volatile private var atHome = false; private val pages = Pages(); private var slidAt = 0L; private var page = -1
    private var homeKnown: String? = null; private var homeAt = 0L
    /** The launcher in use now. Asked again now and then, because the owner can change it. */
    val homeApp: String? get() { val now = android.os.SystemClock.uptimeMillis(); if (homeKnown == null || now - homeAt > 60_000) { homeAt = now; homeKnown = findHome() }; return homeKnown }
    private fun findHome(): String? = packageManager.resolveActivity(android.content.Intent(android.content.Intent.ACTION_MAIN).addCategory(android.content.Intent.CATEGORY_HOME), android.content.pm.PackageManager.MATCH_DEFAULT_ONLY)?.activityInfo?.packageName?.takeIf { it != "android" }
    private fun watch() {
        val now = Store.alive && Store.buddy; tune(); if (now == watching) return; watching = now
        if (now) look() else home(false)
    }
    /** Launchers mark the view that slides as unimportant, and Android then keeps its scrolling to itself unless asked. It's only asked for on the home screen, and not while the assistant is reading the screen. */
    private fun tune() {
        val on = watching && atHome && active == 0 && buddy.settled; val info = serviceInfo ?: return
        val types = AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED or if (on) AccessibilityEvent.TYPE_VIEW_SCROLLED or AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED else 0
        val all = android.accessibilityservice.AccessibilityServiceInfo.FLAG_INCLUDE_NOT_IMPORTANT_VIEWS; val flags = if (on) info.flags or all else info.flags and all.inv()
        if (info.eventTypes != types || info.flags != flags) serviceInfo = info.apply { eventTypes = types; this.flags = flags }
    }
    private fun home(now: Boolean) { val new = now != atHome; atHome = now; if (new) { page = -1; tune(); main.removeCallbacks(turning); turnDue = false; turnEvery = 1_000L }; buddy.atHome(now); if (new && now) { tune(); turnSoon(500) } }
    /** The second way to notice a swipe: other icons are showing than before. */
    private val turning = Runnable {
        turnDue = false; turnedAt = android.os.SystemClock.uptimeMillis(); val home = homeApp
        if (watching && atHome && home != null && buddy.settled) Icons.page(this, home) { icons -> if (icons != null) main.post { val way = pages.turned(icons); turnEvery = if (way == 0f) minOf(turnEvery * 2, 3_000L) else 1_000L; slid(way) } }
    }
    private var turnDue = false; private var turnedAt = 0L; private var turnEvery = 1_000L
    /** A widget that never stops moving can't put this off, and costs a look every few seconds at most. */
    private fun turnSoon(wait: Long) { if (turnDue) return; turnDue = true; main.postDelayed(turning, maxOf(wait, turnedAt + turnEvery - android.os.SystemClock.uptimeMillis())) }
    private fun slid(way: Float) { val now = android.os.SystemClock.uptimeMillis(); if (way == 0f || !atHome || now - slidAt < 1_300) return; slidAt = now; buddy.slid(way) }
    private val looking = Runnable { look() }
    private fun look() {
        if (!watching) return; if (!getSystemService(android.os.PowerManager::class.java).let { it.isInteractive && !it.isPowerSaveMode } || getSystemService(android.app.KeyguardManager::class.java).isKeyguardLocked) return home(false)
        val root = rootInActiveWindow ?: return; val front = root.packageName ?: return
        // The notification shade, a small bubble or the app's own Stop button over the home screen doesn't mean the owner left it. The whole notification shade does.
        val size = android.graphics.Rect().also(root::getBoundsInScreen); if (atHome && front != homeApp && (front == "com.android.systemui" || front == packageName) && size.height() < resources.displayMetrics.heightPixels / 2) return
        home(homeApp != null && front == homeApp)
    }
    /** Low enough to complain about, and not charging. */
    fun batteryLow(): Boolean = getSystemService(android.os.BatteryManager::class.java).let { !it.isCharging && it.getIntProperty(android.os.BatteryManager.BATTERY_PROPERTY_CAPACITY) in 1..20 }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (!watching || event == null) return
        if (event.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) { look(); main.removeCallbacks(looking); main.postDelayed(looking, 350); return }
        if (event.packageName != homeApp) return
        if (event.eventType == AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED) { turnSoon(250); return }
        if (event.eventType != AccessibilityEvent.TYPE_VIEW_SCROLLED) return
        // The app drawer's list goes up and down.
        val across = event.scrollDeltaX.let { it != 0 && it != -1 }; if (!across && (event.maxScrollY > 0 || event.scrollY > 0) || event.scrollDeltaY.let { it != 0 && it != -1 }) return
        val way = slide(event.scrollDeltaX, event.scrollX, event.fromIndex, page); if (event.scrollX > 0 || event.maxScrollX > 0) page = event.scrollX else if (event.fromIndex >= 0) page = event.fromIndex
        if (way != 0f) turnEvery = 1_000L; slid(way); turnSoon(400)
    }
    override fun onInterrupt() = Unit

    override fun onDestroy() {
        if (current === this) current = null
        Calls.forget()
        main.removeCallbacks(looking); main.removeCallbacks(turning); try { unregisterReceiver(dark) } catch (_: IllegalArgumentException) { }
        try { unregisterReceiver(power) } catch (_: IllegalArgumentException) { }
        try { unregisterReceiver(calls) } catch (_: IllegalArgumentException) { }
        try { unregisterReceiver(unlock) } catch (_: IllegalArgumentException) { }
        Approvals.cancel()
        Hearing.stop()
        stopService(android.content.Intent(this, ListenService::class.java))
        if (::link.isInitialized) link.stop()
        if (thinking.isInitialized()) brain.stop()
        removePill(); buddy.remove()
        super.onDestroy()
    }

    private val learn = Runnable { if (Store.direct && Store.modelReady && Store.remembers && Store.learns && !Store.paused) brain.learn() }
    /** Looks for something worth remembering once the owner has been quiet for a while. */
    fun learnLater() { main.removeCallbacks(learn); main.postDelayed(learn, 3 * 60_000L) }

    fun forgetConversation() { if (thinking.isInitialized()) brain.forget() }

    /** Keeps the Stop button on screen for as long as York is doing anything. */
    fun <T> working(work: () -> T): T {
        val ready = java.util.concurrent.CountDownLatch(1); main.post { active += 1; drawPill(); ready.countDown() }
        // On the home screen it first stops asking for the extra detail, so the assistant reads the screen as usual.
        if (atHome && Looper.myLooper() != Looper.getMainLooper()) ready.await(200, java.util.concurrent.TimeUnit.MILLISECONDS)
        try { return work() } finally { main.post { active -= 1; drawPill() } }
    }

    fun drawPill() {
        watch()
        val waiting = Approvals.pending != null
        val hearing = ListenService.attending
        buddy.update(hearing, active > 0, waiting, Chat.busy)
        if ((active == 0 && !hearing) || (waiting && Approvals.inFront)) return removePill()
        val label = if (hearing && !waiting) "Listening…  ·  Stop" else if (waiting) "${Store.name} needs your answer  ·  Review" else "${Store.name} is working  ·  Stop"
        pill?.let { it.text = label; return }
        val density = resources.displayMetrics.density
        TextView(this).apply {
            text = label
            setTextColor(Color.WHITE); textSize = 15f
            setPadding((18 * density).toInt(), (12 * density).toInt(), (18 * density).toInt(), (12 * density).toInt())
            background = GradientDrawable().apply { setColor(getColor(R.color.brand)); cornerRadius = 28 * density }
            setOnClickListener { if (Approvals.pending != null) Approvals.open(this@YorkService) else stopEverything() }
            val params = WindowManager.LayoutParams(WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY, WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE, PixelFormat.TRANSLUCENT)
            params.gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL; params.y = (48 * density).toInt()
            if (clear) visibility = android.view.View.INVISIBLE
            getSystemService(WindowManager::class.java).addView(this, params)
            pill = this
        }
    }

    private fun removePill() { pill?.let { getSystemService(WindowManager::class.java).removeView(it) }; pill = null }

    companion object {
        @Volatile var current: YorkService? = null
            private set
        fun stopEverything() { Store.stop(); Local.drop(); ListenService.settle(); current?.let { if (it::link.isInitialized) it.link.forget(all = true) }; Hearing.stop(); Approvals.cancel(); Speaker.quiet(); current?.let { Tasks.stopped(it.applicationContext) } }
        /** Which way a page moved, from what the launcher reports: how far it scrolled, or else where it is now against before. 0 is not sideways. */
        fun slide(delta: Int, scroll: Int, index: Int, before: Int): Float { val moved = if (delta != 0 && delta != -1) delta else if (before < 0) 0 else if (scroll > 0) scroll - before else if (index >= 0) index - before else 0; return if (moved > 0) -1f else if (moved < 0) 1f else 0f }
        fun stateChanged() = approvalChanged()
        fun approvalChanged() { current?.let { it.main.post(it::drawPill) } }
    }
}
