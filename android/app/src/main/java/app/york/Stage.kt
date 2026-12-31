package app.york

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.RectF
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.View
import android.view.WindowManager
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/** Decides what the character does from moment to moment. Distances are in pixels, times in seconds. */
class Actor(private val dice: kotlin.random.Random = kotlin.random.Random.Default) {
    enum class Mood { IDLE, LISTEN, WORK, ASK, LEAVE }

    val pose = Pose()
    var x = 0f; var y = 0f; var size = 100f
    var mood = Mood.IDLE
    /** Where it may run about by itself. Empty keeps it in place. */
    val yard = RectF()
    /** False when the owner has turned animations off in Android: it then stands still. */
    var lively = true
    /** 0 is gone, 1 is fully there. */
    var shown = 0f
        private set
    var talking = false

    private var goalX = 0f; private var goalY = 0f; private var hurry = false; private var arriving = false
    private var pop = 0f; private var rest = 0f; private var gaze = 0f; private var nextGaze = 2f; private var nextBlink = 2.5f
    private var waving = 0f; private var cheering = 0f; private var pointing = 0f; private var hop = 0f

    fun enter(atX: Float, atY: Float) { x = atX; y = atY; goalX = atX; goalY = atY; shown = 0f; pop = 0f; waving = 1.4f; hop = HOP; pose.turn = 0f }
    /** Already here: no jumping out of nothing. */
    fun settle(atX: Float, atY: Float) { x = atX; y = atY; goalX = atX; goalY = atY; shown = 1f; pop = 1f; hurry = false; arriving = false; pose.speed = 0f; if (mood == Mood.LEAVE) mood = Mood.IDLE }
    fun stroll(toX: Float, toY: Float) { goalX = toX; goalY = toY; hurry = false; arriving = false; if (!lively) { x = toX; y = toY } }
    val there get() = abs(goalX - x) + abs(goalY - y) <= size * 0.06f
    fun wave() { waving = 1.4f }
    fun cheer() { cheering = 1.3f; sighing = 0f }
    /** Something didn't work out. */
    fun sigh() { sighing = 1.6f; cheering = 0f }
    /** Late at night it nods off whenever there's nothing to do. */
    var drowsy = false
    private var sighing = 0f
    fun go(toX: Float, toY: Float, point: Boolean) { goalX = toX; goalY = toY; hurry = true; arriving = point; rest = 1.4f; if (!lively) { x = toX; y = toY; arriving = false } }

    fun tick(seconds: Float) {
        val dt = seconds.coerceIn(0f, 0.05f); val p = pose
        p.time += dt
        // It grows past its full size and settles, like something that just jumped out.
        if (mood == Mood.LEAVE) shown = max(0f, shown - dt * 5) else { pop = min(1f, pop + dt * 3); shown = if (!lively) 1f else if (pop >= 1f) 1f else 1 + sin(pop * PI.toFloat() * 2.2f) * -0.28f * (1 - pop) - (1 - pop) * (1 - pop) * (1 - pop) }
        p.listening = mood == Mood.LISTEN && !talking; p.talk = if (talking && lively) abs(sin(p.time * 10f)) * (0.6f + 0.4f * sin(p.time * 3.7f)) else 0f
        nextBlink -= dt; if (nextBlink < -0.13f) nextBlink = 2f + dice.nextFloat() * 3
        val dozing = drowsy && mood == Mood.IDLE && !talking && cheering <= 0 && waving <= 0 && shown >= 1f; p.dozing = dozing
        p.blink = if (nextBlink < 0 && lively || dozing && sin(p.time * 0.35f) > -0.6f) 1f else if (dozing) 0.5f else 0f
        if (!lively) { p.lookUp = if (mood == Mood.IDLE) 0.3f else 0.7f; p.turn = 0f; p.headTurn = 0f; p.speed = 0f; return }

        val dx = goalX - x; val dy = goalY - y; val far = sqrt(dx * dx + dy * dy); val moving = far > size * 0.04f
        if (moving) {
            // A tap doesn't wait for the character, so it runs faster the farther behind it is.
            val pace = if (hurry) max(size * 9, far * 5) else size * 3.4f; val step = min(far, pace * dt)
            x += dx / far * step; y += dy / far * step; p.step += dt * if (hurry) 19f else 13f
        } else if (arriving) { arriving = false; pointing = 0.7f; hop = HOP }
        else if (hurry) hurry = false
        p.speed = ease(p.speed, if (moving) 1f else 0f, dt, 14f)

        if (!moving && mood == Mood.WORK && !yard.isEmpty) { rest -= dt; if (rest < 0) { goalX = yard.left + dice.nextFloat() * yard.width(); goalY = yard.top + dice.nextFloat() * yard.height(); rest = 0.9f + dice.nextFloat() * 1.8f } }

        val attentive = mood == Mood.LISTEN || mood == Mood.ASK || talking || cheering > 0 || waving > 0
        nextGaze -= dt; if (nextGaze < 0) { gaze = 0.9f + dice.nextFloat() * 0.8f; nextGaze = gaze + 1.8f + dice.nextFloat() * 3 }
        gaze -= dt
        sighing -= dt; val up = !dozing && sighing <= 0 && (attentive || gaze > 0)
        val toward = if (moving) atan2(dx, dy) else if (pointing > 0) p.turn else if (mood == Mood.IDLE && !attentive) sin(p.time * 0.5f) * 0.5f else 0f
        val turn = wrap(toward - p.turn); p.turn = wrap(p.turn + turn * (1 - exp(-dt * 13)))
        p.lookUp = ease(p.lookUp, if (up) 0.78f else if (sighing > 0) -0.35f else if (dozing) -0.15f + sin(p.time * 0.7f) * 0.2f else if (moving) 0.05f else 0.22f, dt, 9f)
        // While it runs it can glance at the owner over its shoulder.
        p.headTurn = ease(p.headTurn, if (up) wrap(-p.turn).coerceIn(-1.25f, 1.25f) + (if (mood == Mood.LISTEN) sin(p.time * 1.6f) * 0.16f else 0f) else if (!moving) sin(p.time * 0.9f) * 0.3f else 0f, dt, 9f)

        waving -= dt; cheering -= dt; pointing -= dt; hop -= dt
        p.wave = ease(p.wave, if (waving > 0 || (mood == Mood.ASK && sin(p.time * 0.8f) > 0.3f)) 1f else 0f, dt, 12f); p.cheer = ease(p.cheer, if (cheering > 0) 1f else 0f, dt, 14f); p.point = ease(p.point, if (pointing > 0) 1f else 0f, dt, 16f)
        val air = if (cheering > 0) abs(sin(p.time * 9)) * 0.45f else if (hop > 0) sin((1 - hop / HOP) * PI.toFloat()) * 0.42f else 0f
        p.squash = ease(p.squash, if (p.lift > 0.04f && air < 0.04f) 0.7f else if (sighing > 0) 0.3f else 0f, dt, if (sighing > 0) 6f else 20f); p.lift = air
    }

    private fun ease(now: Float, to: Float, dt: Float, rate: Float) = now + (to - now) * (1 - exp(-dt * rate))
    private fun wrap(angle: Float): Float { var a = angle; val whole = 2 * PI.toFloat(); while (a > PI) a -= whole; while (a < -PI) a += whole; return a }
    private companion object { const val HOP = 0.38f }
}

private fun hour() = java.time.LocalTime.now().hour
private fun night(hour: Int = hour()) = hour >= 21 || hour < 5
/** What it wears at this hour. */
internal fun Look.dressed(hour: Int = hour()) = copy(robe = Store.robe && night(hour))

/** The character standing in one of the app's own pages. */
class Stage(context: Context) : View(context) {
    val actor = Actor().apply { lively = ValueAnimator.areAnimatorsEnabled() }
    private val figure = Figure(Store.look)
    private var plain = Store.look
    private var last = 0L
    var look: Look
        get() = plain
        set(value) { if (plain != value) { plain = value; invalidate() } }

    init { importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO }

    override fun onSizeChanged(wide: Int, high: Int, oldWide: Int, oldHigh: Int) { actor.size = min(high * 0.4f, wide * 0.5f); actor.enter(wide / 2f, high * 0.86f) }
    override fun onVisibilityAggregated(visible: Boolean) { super.onVisibilityAggregated(visible); if (visible) { last = 0; postInvalidateOnAnimation() } }

    override fun onDraw(canvas: Canvas) {
        figure.look = plain.dressed()
        val now = SystemClock.uptimeMillis(); val gone = if (last == 0L) 0f else (now - last) / 1000f; last = now
        actor.talking = Speaker.speaking; actor.mood = if (ListenService.attending) Actor.Mood.LISTEN else Actor.Mood.IDLE
        actor.drowsy = night()
        actor.tick(gone)
        if (actor.shown > 0.02f) figure.draw(canvas, actor.x, actor.y, actor.size * actor.shown, actor.pose)
        if (actor.lively && isShown) postInvalidateOnAnimation() else if (!actor.lively && isShown) postInvalidateDelayed(300)
    }
}

/**
 * The character over other apps. It appears when the owner calls, runs to what's being used, and leaves when the work is done. If the owner turned that on, it also lives on the home screen.
 * Its window takes no touches at all. Only a small one right on the character does, so the owner can drag it off whatever is under it. That one is gone while the assistant works.
 */
class Buddy(private val service: YorkService) {
    private inner class Yard(context: Context) : View(context) {
        val figure = Figure(Store.look); var last = 0L; val at = IntArray(2)
        init { importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS }
        override fun onDraw(canvas: Canvas) {
            val night = night(); figure.look = Store.look.dressed(); val now = SystemClock.uptimeMillis(); val gone = if (last == 0L) 0f else (now - last) / 1000f; last = now
            val density = resources.displayMetrics.density; actor.size = SIZES[Store.buddySize] * density / 2
            actor.yard.set(width * 0.14f, height * 0.4f, width * 0.86f, height * 0.88f); actor.talking = Speaker.speaking; actor.drowsy = night && !living
            life.width = width.toFloat(); life.height = height.toFloat(); life.spirit = Store.spirit; life.night = night
            // The pictures of its antics are asked for early, so they're ready by the time it needs them.
            if (alive) { Sprites.acts(figure.look); Sprites.props() }
            val ready = !entrance || Sprites.acts(figure.look) != null && Sprites.props() != null
            // Reading the pictures takes a moment. It's not worth waiting long for: it's already listening.
            if (fresh && !ready && now - added < READY_MS) { postInvalidateDelayed(30); return }
            if (fresh) { fresh = false; if (entrance && ready) life.enter(width * 0.5f, height * 0.78f) else actor.enter(width / 2f, height * 0.8f); entrance = false }
            life.tick(gone); actor.tick(gone.coerceAtMost(0.3f)); if (living) idle(gone, night)
            // The spot is in screen terms, and this window may start lower than the screen does.
            getLocationOnScreen(at)
            canvas.save(); canvas.translate(-at[0].toFloat(), -at[1].toFloat()); life.draw(canvas, figure); canvas.restore(); follow()
            if (life.away || actor.mood == Actor.Mood.LEAVE && (actor.shown <= 0.02f || !actor.lively)) post(::remove)
            else if (!actor.lively) postInvalidateDelayed(120) else if (living) postInvalidateDelayed(if (life.calm) 120 else 25) else postInvalidateOnAnimation()
        }
    }

    /** The part that can be touched. It holds nothing and shows nothing. */
    private inner class Grip(context: Context) : View(context) {
        val slop = android.view.ViewConfiguration.get(context).scaledTouchSlop; var fromX = 0f; var fromY = 0f; var offX = 0f; var offY = 0f; var moved = false; var at = 0L
        init { importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS }
        @android.annotation.SuppressLint("ClickableViewAccessibility")
        override fun onTouchEvent(event: android.view.MotionEvent): Boolean {
            if (view == null || leaving) return false
            when (event.actionMasked) {
                android.view.MotionEvent.ACTION_DOWN -> { fromX = event.rawX; fromY = event.rawY; offX = actor.x - fromX; offY = actor.y - fromY; moved = false }
                android.view.MotionEvent.ACTION_MOVE -> {
                    if (!moved && kotlin.math.hypot(event.rawX - fromX, event.rawY - fromY) > slop) { moved = true; life.lift() }
                    if (moved) { life.carry(event.rawX + offX, event.rawY + offY); view?.invalidate() }
                }
                android.view.MotionEvent.ACTION_UP -> if (moved) drop() else tapped()
                android.view.MotionEvent.ACTION_CANCEL -> if (moved) drop()
            }
            return true
        }
    }
    private fun drop() { grip?.moved = false; if (!life.held) return; life.land(); since = SystemClock.uptimeMillis(); rest = 1.5f; view?.invalidate() }
    private fun tapped() {
        since = SystemClock.uptimeMillis(); rest = 2.5f; if (needed) return
        if (life.playing) life.stop(); actor.settle(actor.x, actor.y); actor.wave(); life.words = "Drag me anywhere!"; main.removeCallbacks(hush); main.postDelayed(hush, 1_800); view?.invalidate()
    }
    private val hush = Runnable { if (!needed) life.words = null }

    /** Keeps the part that can be touched on the character, and only while it's fully there and the assistant isn't using the screen. */
    private fun follow() {
        val grip = grip ?: return; if (life.held) return
        val on = life.seen && !life.arriving && !leaving && !hidden && !paused && !fresh && actor.shown > 0.5f && life.name != "slide" && !service.busy && actor.mood != Actor.Mood.WORK && actor.mood != Actor.Mood.LEAVE
        grip.visibility = if (on) View.VISIBLE else View.GONE; if (!on) return
        val now = SystemClock.uptimeMillis(); val s = actor.size; val place = spot(actor.x, actor.y, s); val old = grip.layoutParams as? WindowManager.LayoutParams ?: return
        if (now - grip.at < 90 || abs(old.x - place.left) + abs(old.y - place.top) < s * 0.08f && old.width == place.width()) return
        grip.at = now; old.x = place.left; old.y = place.top; old.width = place.width(); old.height = place.height()
        try { service.getSystemService(WindowManager::class.java).updateViewLayout(grip, old) } catch (_: RuntimeException) { }
    }

    private var grip: Grip? = null
    /** Sent off by the owner. It stays away until it's called or asked back. */
    private var sent = false
    private val away get() = sent || Store.background
    private var heard = false

    /** For checking. */
    val saying get() = life.words
    val staying get() = view != null && !leaving && !paused
    /** On the home screen for its own sake, so a swipe there matters to it. */
    val settled get() = living && !away && view != null
    /** The owner told it to go or to come back. Gives what to say. Main thread. */
    fun errand(go: Boolean, background: Boolean = false): String = told(go, background).also { YorkService.stateChanged() }
    private fun told(go: Boolean, background: Boolean): String {
        val wasAway = away; if (!go || background) Store.background = go
        if (!Store.buddy) return "My character is turned off. You can turn on \"Pop up over other apps\" in Settings."
        if (go) { sent = true; needed = false; main.removeCallbacks(leave); if (view != null && !leaving) go(grand = !background)
            if (background) return "OK, I'll work in the background. Ask where I am when you want to see me."
            return "OK, I'm off your screen. Say \"Hey ${Store.wakeWord}\" when you want me." }
        sent = false; if (!wasAway && staying) return "I'm right here!"
        // Asked for by name, it shows itself wherever the owner is, for a moment at least.
        if (!(alive() && home) && !blocked(false)) { if (view == null && !add()) return "I can't show myself on this screen."; if (paused) resume(); main.removeCallbacks(leave); main.postDelayed(leave, STAY_MS); view?.invalidate(); return "Here I am!" }
        if (!alive()) return "I'll pop up when you call me. To keep me on your home screen, turn on \"Live on the home screen\" in Settings."
        if (home) settle(); return if (home) "I'm back!" else "I'll be on your home screen."
    }

    private val main = Handler(Looper.getMainLooper())
    private val actor = Actor()
    private val life = Life(actor).apply { tell = ::remember }
    private val did = ArrayDeque<Pair<Long, String>>()
    private fun remember(what: String) = synchronized(did) { did.addLast(SystemClock.elapsedRealtime() to what.filter { it.isLetterOrDigit() || it in " ,.'&+-" }.take(90)); while (did.size > 4) did.removeFirst() }
    /** What the character did lately, newest first, for when the owner asks about it. Kept in memory only. */
    fun lately(): List<String> = synchronized(did) { val now = SystemClock.elapsedRealtime(); did.filter { now - it.first < 20 * 60_000 }.asReversed().map { (at, what) -> val ago = (now - at) / 60_000; "$what (${if (ago < 1) "just now" else "$ago min ago"})" } }
    private var called = 0L; private var talking = false; private var toil = false; private var spoke = false; private var began = false; private var paused = false; private var gone = 0L
    private var view: Yard? = null
    private var fresh = false
    private var added = 0L
    private var entrance = false
    private var hidden = false
    private var leaving = false
    /** Whether the assistant needs it here: called, working or waiting. */
    private var needed = false
    private var home = false
    private var since = 0L
    private var rest = 0f
    private var finding = false
    private val alive get() = Store.alive && actor.lively
    private val living get() = alive && home && !needed && !leaving
    private val leave = object : Runnable { override fun run() { if (Speaker.speaking || life.held) { spoke = true; main.postDelayed(this, 400) } else if (spoke) { spoke = false; main.postDelayed(this, STAY_MS) } else if (view != null && !leaving) go() } }

    /** grand: with a rope or through a door, when the owner sends it off. Otherwise it slips away quietly. */
    private fun go(grand: Boolean = false) { if (fresh || paused) return remove(); life.words = null; leaving = true; if (grand && alive && Sprites.props() != null) life.exit() else { life.stop(); actor.mood = Actor.Mood.LEAVE }; view?.invalidate() }
    private fun blocked(waiting: Boolean) = !Store.buddy || Games.front || (waiting && Approvals.inFront) || Store.paused

    /** Call on the main thread whenever what the assistant is doing changes. */
    fun update(listening: Boolean, busy: Boolean, waiting: Boolean, answering: Boolean = false) {
        // With this off it leaves as soon as the work starts, and the work goes on without it.
        val working = busy && Store.buddyInApps; needed = false
        val calledNow = listening && !heard && !ListenService.following; if (!answering) began = false else if (working) began = true
        // Being called again brings it back.
        if (listening && !heard && !ListenService.following) sent = false; heard = listening
        if (away) { life.words = null; if (blocked(waiting)) remove(); return }
        if (blocked(waiting)) { main.removeCallbacks(leave); return remove() }
        // A typed or timed request counts from when it starts, not from the last time it listened.
        if (listening || (answering && !talking)) called = SystemClock.uptimeMillis(); talking = answering
        if (listening || answering) toil = false else if (working) toil = true
        // Asked something, it stays for the answer. Not for a long job, and not where it was told to keep out of the way.
        val chatting = view != null && !leaving && answering && (!busy || Store.buddyInApps) && SystemClock.uptimeMillis() - called < JOB_MS
        needed = listening || working || waiting || chatting
        if (!needed) {
            life.words = null; if (alive && home) return settle()
            if (view != null && !leaving && !paused) { actor.mood = Actor.Mood.IDLE; main.removeCallbacks(leave); main.postDelayed(leave, if (toil) TOIL_MS else STAY_MS) }; return
        }
        main.removeCallbacks(leave); if (paused) resume()
        // Something short, such as skipping a song by touch, isn't worth an entrance. Being called is.
        if (view == null) { if (!add()) return; entrance = alive && !working && longGone() } else if (leaving) { leaving = false; life.stop(); fresh = true; added = SystemClock.uptimeMillis(); entrance = false } else if (life.playing && !life.arriving && !life.held && life.name != "land" && (listening || waiting || !home)) { life.stop(); view?.let { actor.go(it.width / 2f, it.height * 0.78f, false) } }
        actor.mood = if (waiting) Actor.Mood.ASK else if (listening) Actor.Mood.LISTEN else if (working || began) Actor.Mood.WORK else Actor.Mood.IDLE
        // It says hello once, when it's called. Not while it works or listens for what comes next.
        life.words = if (!listening || !alive || busy || answering) null else if (calledNow) Life.hello(Store.spirit, night()) else life.words
        view?.let { if (waiting && !life.arriving) actor.go(it.width / 2f, it.height * 0.3f, false); it.invalidate() }
    }

    // ---- Living on the home screen

    /** The home screen came to the front, or something else did. Main thread. */
    fun atHome(now: Boolean) {
        if (now == home) return; home = now; since = SystemClock.uptimeMillis()
        if (needed) return; if (now) settle() else if (view != null && !paused) { main.removeCallbacks(leave); if (leaving) remove() else if (alive) pause() else leave.run() }
    }

    /** Another app is in front. It's put away with the home screen, scene and all, and carries on when the owner is back. */
    private fun pause() {
        // A borrowed icon may be somewhere else by then.
        if (life.name == Life.Act.KICK.name || life.held || life.name == "slide") { life.stop(); actor.settle(actor.x, actor.y) }
        paused = true; gone = SystemClock.uptimeMillis(); show(); main.postDelayed(tidy, AWAY_MS)
    }
    private fun resume() { paused = false; main.removeCallbacks(tidy); show(); view?.invalidate() }
    private fun show() { view?.visibility = if (hidden || paused) View.INVISIBLE else View.VISIBLE; if (hidden || paused) grip?.visibility = View.GONE }
    private val tidy = Runnable { if (paused) remove() }
    private fun longGone() = gone == 0L || SystemClock.uptimeMillis() - gone > AWAY_MS

    private fun settle() {
        if (!alive() || !home || away || blocked(false)) return; main.removeCallbacks(leave); since = SystemClock.uptimeMillis()
        if (paused) resume(); val stays = view != null && !leaving
        if (view == null) { if (!add()) return; entrance = longGone() } else if (leaving) { leaving = false; life.stop(); fresh = true; added = SystemClock.uptimeMillis(); entrance = false }
        life.words = null; actor.mood = Actor.Mood.IDLE; if (!stays || rest < 1.5f) rest = 1.5f; Sprites.want(Store.look); view?.invalidate()
    }
    private fun alive(): Boolean { actor.lively = ValueAnimator.areAnimatorsEnabled(); return alive }

    private fun idle(gone: Float, night: Boolean) {
        if (life.playing || Speaker.speaking || finding) return; rest -= gone; if (rest > 0 || Sprites.acts(figure() ?: return) == null || Sprites.props() == null) return
        rest = 5f + kotlin.random.Random.nextFloat() * 9
        if (SystemClock.uptimeMillis() - since > AWAKE_MS) return life.doze()
        val audio = service.getSystemService(android.media.AudioManager::class.java)
        val now = Life.Now(java.time.LocalTime.now().hour, audio.isMusicActive, service.batteryLow(), Lookup.wet, Store.kicks && Icons.able)
        val what = life.choose(now); if (what != Life.Act.KICK) return life.act(what)
        finding = true; Icons.find(service, service.homeApp ?: "") { icon -> main.post { finding = false; if (living && !life.playing && view != null) life.act(if (icon == null) Life.Act.STROLL else what, icon) } }
    }
    private fun figure() = view?.figure?.look

    /** The owner slid between pages. way is where the page went: 1 is right, -1 is left. */
    fun slid(way: Float) { if (!living || view == null || fresh || life.name in setOf("enter", "exit", "slide", "held") || Sprites.acts(figure() ?: return) == null) return; since = SystemClock.uptimeMillis()
        // In the middle of a scene everything sways with the page, and the scene goes on.
        if (life.playing && life.name != "doze" && life.name != Life.Act.KICK.name) { life.sway(way); view?.invalidate(); return }
        rest = 1.5f; life.slide(way); view?.invalidate() }
    fun plugged() { if (living && view != null && (life.name == "CHARGE" || life.name == "doze" || !life.playing)) { since = SystemClock.uptimeMillis(); life.perk() } }

    /** Runs over to something that's being used. Any thread; it never holds up the tap itself. */
    fun visit(what: Rect, point: Boolean = true) { if (!Store.buddyInApps) return; val x = what.exactCenterX(); val y = what.bottom + 0f; main.post { if (view != null && !leaving && !life.held) { if (life.playing) { life.stop(); actor.settle(actor.x, actor.y); actor.mood = Actor.Mood.WORK }; actor.go(x, y + actor.size * 0.5f, point) } } }
    fun cheer() { main.post { if (view != null) actor.cheer() } }
    fun sigh() { main.post { if (view != null) actor.sigh() } }

    /** Out of the way while a picture of the screen is taken. Call on the main thread. */
    fun hide(on: Boolean) { hidden = on; show() }

    private fun add(): Boolean {
        actor.lively = ValueAnimator.areAnimatorsEnabled(); fresh = true; added = SystemClock.uptimeMillis(); leaving = false; life.stop()
        val made = Yard(service)
        val params = WindowManager.LayoutParams(WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY, FLAGS, PixelFormat.TRANSLUCENT)
        params.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS; params.title = "Character"
        // Photographed ahead of the evening, so the robe is ready when it's late.
        if (Store.robe && (hour() >= 15 || night())) Store.look.copy(robe = true).let { if (Sprites.has(Store.look)) Sprites.want(it) }
        return try { service.getSystemService(WindowManager::class.java).addView(made, params); if (hidden) made.visibility = View.INVISIBLE; view = made; grab(); true } catch (_: RuntimeException) { false }
    }
    private fun grab() {
        val made = Grip(service).apply { visibility = View.GONE }
        val params = WindowManager.LayoutParams(1, 1, WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY, FLAGS and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE.inv() or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL, PixelFormat.TRANSLUCENT)
        params.gravity = android.view.Gravity.TOP or android.view.Gravity.LEFT; params.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS; params.title = "Character handle"; params.fitInsetsTypes = 0
        try { service.getSystemService(WindowManager::class.java).addView(made, params); grip = made } catch (_: RuntimeException) { }
    }

    fun remove() { main.removeCallbacks(leave); main.removeCallbacks(tidy); if (view != null && !paused) gone = SystemClock.uptimeMillis(); paused = false; grip?.let { try { service.getSystemService(WindowManager::class.java).removeView(it) } catch (_: RuntimeException) { } }; grip = null; leaving = false; entrance = false; life.stop(); life.words = null; view?.let { try { service.getSystemService(WindowManager::class.java).removeView(it) } catch (_: RuntimeException) { } }; view = null }

    companion object {
        const val FLAGS = WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED
        /** Where it can be touched, for a character of this size standing at x, y. */
        fun spot(x: Float, y: Float, s: Float) = Rect((x - s * 0.6f).toInt(), (y - s * 1.95f).toInt(), (x + s * 0.6f).toInt(), (y + s * 0.12f).toInt())
        /** Heights in dp. */
        val SIZES = intArrayOf(84, 116, 156)
        private const val READY_MS = 1_200L
        private const val STAY_MS = 3_000L
        /** Work that comes from the agent arrives as separate steps, with some thinking in between. */
        private const val TOIL_MS = 15_000L
        private const val JOB_MS = 10 * 60_000L
        /** Away for less than this, it just carries on, without a grand entrance. */
        private const val AWAY_MS = 5 * 60_000L
        /** After this long on an untouched home screen it goes to sleep. */
        private const val AWAKE_MS = 4 * 60_000L
    }
}
