package app.york

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.random.Random

/** The character's own personality. It only changes how it arrives, leaves and plays, never what the assistant does or asks. */
enum class Spirit(val label: String, val note: String) {
    CHEERFUL("Cheerful", "Climbs in through a window, dances, chases butterflies"),
    ADVENTUROUS("Adventurous", "Swings in on a rope or rappels down, skates, camps out"),
    NERDY("Nerdy", "Reads, stargazes, inspects your icons, does experiments"),
    CLUMSY("Clumsy", "Falls through the window, trips on the way out, burns the marshmallow"),
    LAIDBACK("Laid-back", "Strolls in, sips coffee, goes fishing, naps")
}

/** Asking the character itself to go or to come back. The phone answers this by itself, so a model never has to guess what "leave the screen" means. */
object Errand {
    private val polite = Regex("^(?:(?:please|now|ok|okay|hey|just|can you|could you|will you|would you|you can|i want you to|i need you to|go ahead and|character) )+")
    private val after = Regex("(?: (?:please|now|for now|for a (?:bit|while|minute|moment)))+$")
    private val screen = "(?:(?:from |off |of |off of )?(?:the|my|this) (?:(?:phone|home|main) ?)?(?:screen|phone|display|homescreen))"
    private val go = Regex("(?:go away|leave|leave me alone|hide|hide yourself|disappear|vanish|shoo|scram|run along|(?:leave|exit|hide|disappear|vanish|go|get|step|move|walk|jump) $screen|get lost|(?:get|move|step|go) out of (?:the|my) way|(?:make|send) the character (?:go away|leave|away)|hide the character)")
    private val back = Regex("(?:come back|come out|come back out|come here|show yourself|you can come back|come (?:back )?(?:on|to|onto) (?:the|my) (?:(?:phone|home|main) ?)?screen|(?:show|bring back) the character|bring the character back)")
    private val aside = Regex("(?:(?:run|work|go|stay|keep running|keep working|keep going|move|switch|hide|be|do (?:this|that|it)|run (?:this|that|it)) (?:in|into|to|on) (?:the )?background|(?:go to |use )?background mode)")
    private val seek = Regex("(?:where are you|where are you (?:at|hiding)|where did you go|where have you gone|where you at|show up|appear|reappear|let me see you|(?:stop running in|come out of|get out of|leave) (?:the )?background|(?:stop|exit|leave|turn off) background mode)")
    private fun plain(said: String) = Rules.simple(said).replace(polite, "").replace(after, "")
    /** Told to keep working where it can't be seen, until it's asked for by name or question. */
    fun background(said: String): Boolean = aside.matches(plain(said))
    /** True to go, false to come back, null when it's about something else. */
    fun find(said: String): Boolean? { val text = plain(said); return if (go.matches(text)) true else if (back.matches(text) || seek.matches(text)) false else null }
}

/** Something drawn along with the character. cell is its picture in assets/figure/props.webp; without one it's a picture of its own, a word or a dot. Sizes are in the character's: 1 is about half its height. */
class Prop(var cell: Int, var x: Float, var y: Float, var scale: Float = 1f, var front: Boolean = false) {
    var turn = 0f; var fade = 1f; var flip = false; var gone = false
    /** Pictures it runs through by itself. */
    var loop: IntRange? = null; var rate = 10f; var age = 0f
    var picture: Bitmap? = null; var word: String? = null; var color = 0; var ring = false
    /** For things that fly by themselves, in pixels per second. They end after life seconds. */
    var vx = 0f; var vy = 0f; var life = 0f
}

/** An icon lifted off the home screen's picture, and what to cover its place with meanwhile. Nothing on the home screen really moves. */
class Icon(val picture: Bitmap, val cover: Bitmap, val place: RectF, val name: String = "")

/**
 * What the character does when it lives on the home screen. Each thing is a script that runs a little further with every frame, so any of them can be dropped at any moment.
 * Pictures are numbered as in assets/game/sheet.js (ACTS) and art/props.js.
 */
class Life(private val actor: Actor, private val dice: Random = Random.Default) {
    var width = 1f; var height = 1f; var spirit = Spirit.CHEERFUL; var night = false
    val props = ArrayList<Prop>()
    /** Which picture of the acts shows, or -1 for the usual walking and standing. */
    var cell = -1; var flip = false; var tilt = 0f; var grow = 1f; var up = 0f; var seen = true
    /** The opening it's still behind. */
    var through: RectF? = null
    /** From, and to: a rope or a fishing line. */
    var line: FloatArray? = null; var thick = 0.05f
    var words: String? = null
    /** Where the owner put it down. It keeps to that place until it leaves. */
    var spot: android.graphics.PointF? = null
    /** It has left the screen. */
    var away = false; private set
    var arriving = false; private set
    var name = ""; private set
    private var show: Iterator<Unit>? = null
    private var dt = 0f
    private val s get() = actor.size
    val playing get() = show != null
    /** Nearly still, so it needs few frames. */
    var calm = false; private set

    /** Told in a few words what it does, so the assistant can talk about it. */
    var tell: (String) -> Unit = {}
    private fun about(what: Act): String? = when (what) {
        Act.STROLL -> null; Act.KICK -> null; Act.CAMPFIRE -> if (spirit == Spirit.CLUMSY) "burned a marshmallow at its campfire" else "roasted a marshmallow at its campfire"; Act.BUTTERFLY -> "chased a butterfly"; Act.BUBBLES -> "blew bubbles"; Act.DANCE -> "danced"
        Act.PLANE -> "flew a paper plane"; Act.FLOWER -> "grew a flower"; Act.SKATE -> "went skateboarding"; Act.FISH -> "went fishing"; Act.STARGAZE -> "looked at the stars through a telescope"; Act.COFFEE -> "had a cup of coffee"; Act.TEDDY -> "cuddled its teddy bear"
        Act.NAP -> "took a nap"; Act.READ -> "read a book"; Act.INSPECT -> "looked at the icons through a magnifying glass"; Act.SCIENCE -> "did a science experiment that went poof"; Act.PEEK -> "played peekaboo"; Act.CHARGE -> "plugged itself into a charger because the battery is low"
        Act.UMBRELLA -> "stood in the rain with an umbrella"; Act.STRETCH -> "stretched"; Act.FORT -> if (spirit == Spirit.CLUMSY) "read in its armchair until the chair tipped over" else "read in its armchair and dozed off"
    }

    private fun play(what: String, script: suspend SequenceScope<Unit>.() -> Unit) { stop(); name = what; away = false; show = iterator(script) }
    /** Drops whatever it was doing. It stays where it is. */
    fun stop() { show = null; name = ""; away = false; arriving = false; calm = false; props.clear(); still() }
    private fun still() { cell = -1; flip = false; tilt = 0f; grow = 1f; up = 0f; seen = true; through = null; line = null }

    private var swung = 0f; private var swing = 9f
    /** Leans with the page, with everything around it. */
    fun sway(way: Float) { swung = way; swing = 0f }
    /** How far it leans now, in degrees. */
    val leaning get() = if (swing > 1.4f) 0f else swung * 13f * sin(swing * 7f) * (1 - swing / 1.4f)

    fun tick(seconds: Float) {
        dt = seconds.coerceIn(0f, 0.12f); swing += dt
        for (p in props) { p.age += dt; p.loop?.let { p.cell = it.first + (p.age * p.rate).toInt() % (it.last - it.first + 1) }; if (p.life > 0) { p.x += p.vx * dt; p.y += p.vy * dt; if (p.age > p.life) p.gone = true else if (p.age > p.life * 0.7f) p.fade = (p.life - p.age) / (p.life * 0.3f) } }
        props.removeAll { it.gone }
        show?.let { if (it.hasNext()) it.next() else stop() }
        // In a set pose the script moves it, so its own legs stay out of it.
        if (playing && cell >= 0) actor.settle(actor.x, actor.y)
    }

    // ---- Small steps the scripts are made of

    private suspend fun SequenceScope<Unit>.over(seconds: Float, each: (Float) -> Unit = {}) { var t = 0f; while (t < seconds) { t += dt; each(min(1f, t / seconds)); yield(Unit) } }
    private suspend fun SequenceScope<Unit>.hold(picture: Int, seconds: Float) { cell = picture; over(seconds) }
    private suspend fun SequenceScope<Unit>.loop(all: IntRange, seconds: Float, rate: Float) = over(seconds) { cell = all.first + (it * seconds * rate).toInt() % (all.last - all.first + 1) }
    private suspend fun SequenceScope<Unit>.walk(x: Float, y: Float, fast: Boolean = false) { still(); if (fast) actor.go(x, y, false) else actor.stroll(x, y); var t = 0f; while (!actor.there && t < 7f) { t += dt; yield(Unit) } }
    private fun add(cell: Int, x: Float, y: Float, scale: Float = 1f, front: Boolean = false) = Prop(cell, x, y, scale, front).also { props += it }
    private suspend fun SequenceScope<Unit>.pop(vararg all: Prop, seconds: Float = 0.28f) { val full = all.map { it.scale }; over(seconds) { t -> all.forEachIndexed { i, p -> p.scale = full[i] * spring(t) } }; all.forEachIndexed { i, p -> p.scale = full[i] } }
    private suspend fun SequenceScope<Unit>.drop(vararg all: Prop, seconds: Float = 0.2f) { val full = all.map { it.scale }; over(seconds) { t -> all.forEachIndexed { i, p -> p.scale = full[i] * (1 - t) } }; all.forEach { it.gone = true } }
    private fun word(text: String, x: Float, y: Float, scale: Float = 0.42f, color: Int = WHITE) = Prop(-1, x, y, scale, true).apply { word = text; this.color = color; vy = -s * 0.5f; vx = (dice.nextFloat() - 0.5f) * s * 0.4f; life = 1.5f }.also { props += it }
    private fun dot(x: Float, y: Float, size: Float, color: Int, vx: Float, vy: Float, life: Float, ring: Boolean = false) = Prop(-1, x, y, size, true).apply { this.color = color; this.vx = vx; this.vy = vy; this.life = life; this.ring = ring }.also { props += it }
    private var beat = 0f
    /** True once every so many seconds. */
    private fun every(seconds: Float): Boolean { beat += dt; return if (beat >= seconds) { beat = 0f; true } else false }
    private fun spring(t: Float) = 1 + sin(t * PI.toFloat() * 2.2f) * -0.22f * (1 - t) - (1 - t) * (1 - t) * (1 - t)
    /** Toward the middle of the screen, where there's room. */
    private fun side() = if (actor.x < width / 2) 1f else -1f
    private suspend fun SequenceScope<Unit>.somewhere(low: Float = 0.5f) = spot?.let { walk(it.x, it.y) } ?: walk(width * (0.22f + dice.nextFloat() * 0.56f), height * (low + dice.nextFloat() * (0.84f - low)))
    private suspend fun SequenceScope<Unit>.oops() { cell = 30; over(1.1f) { up = abs(sin(it * 14)) * 0.12f; if (every(0.35f)) word("★", actor.x + (dice.nextFloat() - 0.5f) * s, actor.y - s * 1.6f, 0.34f, GOLD) }; up = 0f }

    // ---- Coming and going

    /** Comes in at a spot. It's meant to be quick: it's already listening. */
    fun enter(x: Float, y: Float) { spot = null; play("enter") { come(x, y) }; arriving = true; seen = false }
    private suspend fun SequenceScope<Unit>.come(x: Float, y: Float) {
        actor.settle(x, y); seen = false
        when (spirit) {
            Spirit.ADVENTUROUS -> if (dice.nextBoolean()) swing(x, y) else rappel(x, y)
            Spirit.NERDY -> { doorIn(x, y); hold(59, 0.7f) }
            Spirit.LAIDBACK -> { doorIn(x, y); hold(43, 0.7f) }
            Spirit.CLUMSY -> window(x, y, falls = true)
            Spirit.CHEERFUL -> window(x, y, falls = false)
        }
        if (night) { hold(48, 0.7f); hold(52, 0.6f) }
        still(); actor.wave(); arriving = false
    }

    private suspend fun SequenceScope<Unit>.window(x: Float, y: Float, falls: Boolean) {
        val z = 1.4f; val sill = 0.86f * s; val back = add(8, x, y, z); val frame = add(9, x, y, z, true); val sash = add(10, x, y, z, true)
        pop(back, frame, sash, seconds = 0.25f)
        val hole = RectF(x - 0.65f * z * s, y - sill - 0.98f * z * s, x + 0.65f * z * s, y - sill)
        if (falls) {
            over(0.16f) { sash.cell = 10 + (it * 4).toInt() }; over(0.3f) { frame.turn = sin(it * 40) * 3; sash.turn = frame.turn }; frame.turn = 0f; sash.turn = 0f
            seen = true; cell = 62; frame.front = false; sash.front = false; val way = side(); flip = way < 0
            over(0.55f) { actor.x = x + way * it * s * 0.9f; actor.y = y - sill * (1 - it) - sin(it * PI.toFloat()) * s * 0.7f + it * s * 0.3f; tilt = way * (it - 1) * 330f }
            tilt = 0f; for (i in -2..2) dot(actor.x + i * s * 0.3f, actor.y, 0.09f, DUST, i * s * 0.7f, -s * 0.5f, 0.6f)
            over(0.12f) { up = 0.12f * sin(it * PI.toFloat()) }; over(0.45f) { if (every(0.14f)) word("★", actor.x + (dice.nextFloat() - 0.5f) * s, actor.y - s * 0.8f, 0.34f, GOLD) }
            drop(back, frame, sash); hold(16, 0.2f); hold(26, 0.6f)
        } else {
            over(0.3f) { sash.cell = 10 + min(4, (it * 5).toInt()) }
            seen = true; cell = 14; through = hole; over(0.3f) { actor.y = y - sill + s * (1.55f - 1.0f * it) }; over(0.12f)
            through = null; frame.front = false; sash.front = false; cell = 15; over(0.28f) { actor.y = y - sill + s * (0.5f - 0.35f * it) }
            cell = 17; val from = actor.y; over(0.3f) { actor.y = from + (y + s * 0.35f - from) * it * it - sin(it * PI.toFloat()) * s * 0.25f }
            cell = 16; over(0.14f); still(); over(0.2f) { sash.cell = 14 - min(4, (it * 5).toInt()) }; drop(back, frame, sash)
        }
        actor.settle(actor.x, actor.y)
    }

    private fun door(x: Float, y: Float): List<Prop> { val z = 1.18f; val low = y + 0.45f * z * s; return listOf(add(0, x, low, z), add(1, x, low, z, true), add(2, x, low, z, true)) }
    private fun doorway(x: Float, y: Float) = RectF(x - 0.5f * 1.18f * s, y - 1.68f * 1.18f * s, x + 0.5f * 1.18f * s, y + 0.02f * s)
    private suspend fun SequenceScope<Unit>.leaf(p: Prop, open: Boolean, seconds: Float = 0.26f) = over(seconds) { p.cell = if (open) 2 + min(5, (it * 6).toInt()) else 7 - min(5, (it * 6).toInt()) }

    private suspend fun SequenceScope<Unit>.doorIn(x: Float, y: Float) {
        val all = door(x, y); pop(*all.toTypedArray(), seconds = 0.25f); leaf(all[2], true)
        seen = true; through = doorway(x, y); actor.settle(x, y - s * 0.1f); actor.stroll(x, y + s * 0.6f); over(0.18f) { grow = 0.86f + 0.14f * it }; through = null; grow = 1f; all[1].front = false
        var t = 0f; while (!actor.there && t < 2f) { t += dt; yield(Unit) }
        all[2].front = false; leaf(all[2], false, 0.2f); drop(*all.toTypedArray())
    }

    /** Gets out of the way: a door appears, it goes through, and the door is gone too. */
    fun exit() {
        val x = actor.x.coerceIn(width * 0.16f, width * 0.84f); val y = actor.y.coerceIn(height * 0.3f, height * 0.9f)
        play("exit") {
            if (spirit == Spirit.ADVENTUROUS && dice.nextBoolean()) {
                val top = -s; over(0.2f) { line = floatArrayOf(x, top, x, top + (y - s * 1.2f - top) * it) }; cell = 55; actor.x = x
                val from = actor.y; over(0.55f) { actor.y = from - (from + s * 2) * it * it; line = floatArrayOf(x, top, x, actor.y - s * 1.2f) }
            } else {
                val all = door(x, y - s * 0.45f); all.forEach { it.front = false }; pop(*all.toTypedArray(), seconds = 0.2f); if (spirit == Spirit.CLUMSY) actor.settle(x + side() * s * 0.9f, y + s * 0.1f)
                cell = 28; leaf(all[2], true, 0.2f)
                if (spirit == Spirit.CLUMSY) { flip = actor.x > x; cell = 63; val from = actor.x; over(0.22f) { actor.x = from + (x - from) * it * 0.7f }; cell = 62; over(0.12f) { up = 0.15f * (1 - it) }; up = 0f; over(0.35f) { if (every(0.12f)) word("★", actor.x, actor.y - s * 0.8f, 0.34f, GOLD) }; still() }
                else if (all[2].cell == 7) { cell = 29; over(0.25f) }
                walk(x, y - s * 0.45f, fast = true); all[1].front = true; all[2].front = true; through = doorway(x, y - s * 0.45f); actor.go(x, y - s * 0.75f, false); over(0.14f) { grow = 1 - 0.2f * it }
                leaf(all[2], false, 0.18f); seen = false; drop(*all.toTypedArray(), seconds = 0.18f)
            }
            seen = false; props.clear(); away = true; while (true) yield(Unit)
        }
    }

    private suspend fun SequenceScope<Unit>.swing(x: Float, y: Float) {
        val way = if (dice.nextBoolean()) 1f else -1f; val top = -height * 0.15f; val long = y - s * 1.5f - top; val hx = 0.28f; val hy = 1.3f; seen = true; cell = 56; flip = way < 0
        val hang = { a: Float -> val hx1 = x + way * sin(a) * long; val hy1 = top + cos(a) * long; val lean = -way * a * 0.7f; val ox = -way * hx * s; val oy = hy * s; actor.x = hx1 + ox * cos(lean) - oy * sin(lean); actor.y = hy1 + ox * sin(lean) + oy * cos(lean); tilt = lean * 180 / PI.toFloat(); line = floatArrayOf(x, top, hx1, hy1) }
        over(0.75f) { t -> hang(-1.15f + 1.55f * (t * t * (3 - 2 * t))) }; over(0.45f) { t -> hang(0.4f - 0.4f * (t * t * (3 - 2 * t))) }
        val fx = actor.x; val fy = actor.y; cell = 17; tilt = 0f; line = null; over(0.28f) { actor.x = fx + (x - fx) * it; actor.y = fy + (y - fy) * it * it }; hold(16, 0.14f); actor.settle(x, y)
    }

    private suspend fun SequenceScope<Unit>.rappel(x: Float, y: Float) {
        val top = -s * 0.2f; seen = true; cell = 57; actor.x = x; val hand = { line = floatArrayOf(x, top, x, actor.y - s * 0.45f) }
        for (i in 0 until 3) { val from = -s * 0.1f + (y + s * 0.1f) * i / 3f; val to = -s * 0.1f + (y + s * 0.1f) * (i + 1) / 3f; over(0.34f) { actor.y = from + (to - from) * it; grow = 1 + 0.12f * sin(it * PI.toFloat()); hand() }; if (i < 2) over(0.07f) }
        grow = 1f; actor.y = y; cell = 17; over(0.2f) { line = floatArrayOf(x, top, x, y * (1 - it)) }; line = null; actor.settle(x, y)
    }

    // ---- What it does for fun. All of it stays over the home screen and takes no touches.

    enum class Act { STROLL, CAMPFIRE, KICK, BUTTERFLY, BUBBLES, DANCE, PLANE, FLOWER, SKATE, FISH, STARGAZE, COFFEE, TEDDY, NAP, READ, INSPECT, SCIENCE, PEEK, CHARGE, UMBRELLA, STRETCH, FORT }

    /** What's true around it right now. */
    class Now(val hour: Int, val music: Boolean = false, val low: Boolean = false, val wet: Boolean = false, val kicks: Boolean = false)
    private var last: Act? = null; private var before: Act? = null

    /** How likely each thing is. A low battery comes before everything else. */
    fun chances(now: Now): Map<Act, Int> {
        if (now.low) return mapOf(Act.CHARGE to 1)
        val all = Act.entries.associateWith { 2 }.toMutableMap(); all[Act.CHARGE] = 0; all[Act.UMBRELLA] = if (now.wet) 12 else 0; all[Act.KICK] = if (now.kicks) 5 else 0; all[Act.CAMPFIRE] = 5; all[Act.STROLL] = 3
        val more = when (spirit) {
            Spirit.CHEERFUL -> listOf(Act.BUTTERFLY, Act.DANCE, Act.BUBBLES, Act.FLOWER, Act.PEEK); Spirit.ADVENTUROUS -> listOf(Act.SKATE, Act.CAMPFIRE, Act.KICK, Act.FISH, Act.STARGAZE)
            Spirit.NERDY -> listOf(Act.READ, Act.SCIENCE, Act.INSPECT, Act.STARGAZE, Act.PLANE); Spirit.CLUMSY -> listOf(Act.FORT, Act.KICK, Act.SKATE, Act.PLANE, Act.SCIENCE, Act.FISH, Act.CAMPFIRE); Spirit.LAIDBACK -> listOf(Act.FORT, Act.COFFEE, Act.FISH, Act.NAP, Act.FLOWER, Act.READ)
        }
        for (a in more) all[a] = all.getValue(a) * 4
        val late = now.hour >= 21 || now.hour < 5
        all[Act.TEDDY] = if (late) 8 else 0; all[Act.STARGAZE] = if (now.hour >= 19 || now.hour < 5) all.getValue(Act.STARGAZE) * 2 else 0; all[Act.COFFEE] = all.getValue(Act.COFFEE) * if (now.hour in 5..10) 4 else if (late) 0 else 1
        if (late) { all[Act.SKATE] = 1; all[Act.NAP] = 8; all[Act.FORT] = 10; all[Act.BUTTERFLY] = 0 }; if (now.music) all[Act.DANCE] = 30
        for (a in listOf(last, before)) if (a != null && !(a == Act.DANCE && now.music)) all[a] = 0
        // Put down somewhere, it does things that keep it there.
        if (spot != null) for (a in listOf(Act.STROLL, Act.KICK, Act.BUTTERFLY, Act.SKATE)) all[a] = 0
        return all.filterValues { it > 0 }
    }
    fun choose(now: Now): Act { val all = chances(now); var at = dice.nextInt(all.values.sum()); return all.entries.first { at -= it.value; at < 0 }.key.also { before = last; last = it } }

    fun act(what: Act, icon: Icon? = null) = play(what.name) {
        about(what)?.let(tell)
        val clumsy = spirit == Spirit.CLUMSY
        when (what) {
            Act.STROLL -> { somewhere(0.4f); if (dice.nextBoolean()) hold(26, 1f) }
            Act.KICK -> if (icon != null) kick(icon) else somewhere()
            Act.CAMPFIRE -> {
                somewhere(0.6f); val way = side(); val seat = add(26, actor.x, actor.y + s * 0.02f); val fire = add(21, actor.x + way * s * 1.32f, actor.y + s * 0.2f, 1.05f, true); pop(seat, fire); flip = way < 0; hold(0, 0.5f)
                fire.loop = 15..20; fire.rate = 9f; val sparks = { if (every(0.35f)) dot(fire.x + (dice.nextFloat() - 0.5f) * s * 0.3f, fire.y - s * 0.7f, 0.035f, EMBER, (dice.nextFloat() - 0.5f) * s * 0.5f, -s, 1.1f) }
                repeat(if (dice.nextInt(3) == 0) 2 else 1) {
                    over(4.5f) { cell = if (it * 9 % 3 > 2.8f) 5 else 4; sparks() }; cell = 6; over(2.6f) { sparks() }
                    if (clumsy) { cell = 7; over(1.6f) { sparks(); if (every(0.16f)) dot(actor.x + way * s * 1.05f, actor.y - s * 0.25f, 0.09f, SMOKE, 0f, -s * 0.8f, 1f) }; hold(31, 0.9f) } else { cell = 8; over(0.8f) { sparks() }; over(1.5f) { cell = if ((it * 8).toInt() % 2 == 0) 9 else 2; sparks() } }
                }
                cell = 1; over(1.2f) { sparks() }; still(); drop(fire, seat)
            }
            Act.BUTTERFLY -> {
                val fly = add(22, width * 0.1f, height * 0.5f, 0.75f, true).apply { loop = 22..25; rate = 14f }; var t = 0f
                val flight = { t += dt; fly.x = width * (0.5f + 0.36f * sin(t * 0.9f - 1.5f)); fly.y = height * (0.62f + 0.12f * sin(t * 2.1f)) }
                still(); over(6.5f) { flight(); if (every(0.25f)) actor.go(fly.x, (fly.y + s * 1.2f).coerceAtMost(height * 0.88f), false) }
                cell = 17; over(0.45f) { flight(); up = sin(it * PI.toFloat()) * 0.6f }; up = 0f; still(); val fx = fly.x; val fy = fly.y
                over(0.7f) { fly.x = fx + (actor.x - fx) * it; fly.y = fy + (actor.y - s * 1.45f - fy) * it }; fly.rate = 4f; cell = if (clumsy) 27 else 2; over(2f); fly.rate = 14f; val hx = fly.x; val hy = fly.y; hold(26, 0.2f); over(1.3f) { fly.x = hx + width * it; fly.y = hy - height * 0.3f * it }; fly.gone = true
            }
            Act.BUBBLES -> { somewhere(); val way = side(); flip = way < 0; repeat(3) { hold(24, 0.5f); cell = 25; over(1.1f) { if (every(0.13f)) dot(actor.x + way * s * 0.62f, actor.y - s * 0.95f, 0.07f + dice.nextFloat() * 0.13f, BUBBLE, way * s * (0.5f + dice.nextFloat()), -s * (0.5f + dice.nextFloat() * 0.6f), 2.6f, ring = true) } }; still(); actor.cheer(); over(1.2f) }
            Act.DANCE -> { somewhere(); over(5f) { cell = 18 + (it * 5f * 8.5f).toInt() % 6; if (every(0.55f)) word(if (dice.nextBoolean()) "♪" else "♫", actor.x + (dice.nextFloat() - 0.5f) * s * 1.6f, actor.y - s * 1.6f, 0.5f) }; hold(17, 0.4f) }
            Act.PLANE -> {
                somewhere(); val way = side(); flip = way < 0; hold(34, 0.8f); cell = 35; val sx = actor.x + way * s * 0.7f; val sy = actor.y - s * 1.7f; val plane = add(33, sx, sy, 0.8f, true); plane.flip = way < 0
                over(3.2f) { val a = it * 2 * PI.toFloat(); val nx = sx + way * sin(a) * width * 0.34f + way * sin(a * 2) * width * 0.06f; plane.flip = nx < plane.x; plane.y = sy - (1 - cos(a)) * height * 0.13f; plane.x = nx; plane.cell = if (sin(a * 2) > 0) 33 else 34; plane.turn = cos(a) * -9 * way; if (it > 0.12f) { cell = 26; flip = plane.x < actor.x } }
                if (clumsy) { still(); plane.gone = true; oops() } else { cell = 34; plane.gone = true; over(0.6f); still(); actor.cheer(); over(1f) }
            }
            Act.FLOWER -> { somewhere(0.6f); val way = side(); flip = way < 0; val plant = add(27, actor.x + way * s * 1.15f, actor.y + s * 0.05f, 1f); pop(plant); hold(39, 0.5f); for (i in 27..30) { cell = 40; over(0.9f); plant.cell = i; pop(plant, seconds = 0.35f) }; hold(39, 0.4f); still(); actor.cheer(); over(1.2f); hold(26, 0.9f); drop(plant) }
            Act.SKATE -> {
                val low = height * (0.6f + dice.nextFloat() * 0.24f); walk(actor.x, low); var way = side()
                repeat(2) { flip = way < 0; val from = actor.x; val to = if (way > 0) width * 0.86f else width * 0.14f; val long = 0.5f + abs(to - from) / (s * 6.5f)
                    over(long) { t -> cell = if (t < 0.12f || t in 0.3f..0.4f) 33 else 32; actor.x = from + (to - from) * (t * t * (3 - 2 * t)); up = if (t in 0.55f..0.8f) sin((t - 0.55f) * 4 * PI.toFloat()) * 0.6f else 0f; if (every(0.1f) && up == 0f) dot(actor.x - way * s * 0.4f, actor.y, 0.05f, DUST, -way * s, -s * 0.2f, 0.4f) }
                    up = 0f; if (clumsy && it == 1) { cell = 62; over(0.4f) { actor.x += way * -s * 0.4f * dt; up = sin(it * PI.toFloat()) * 0.4f }; oops() }; way = -way }
                still(); actor.settle(actor.x, actor.y); actor.cheer(); over(0.8f)
            }
            Act.FISH -> {
                somewhere(0.62f); val way = side(); flip = way < 0; val pond = add(32, actor.x + way * s * 1.75f, actor.y + s * 0.1f, 1f); pop(pond); val tip = { up: Float -> line = floatArrayOf(actor.x + way * s * 1.14f, actor.y - s * up, pond.x, pond.y - s * 0.06f) }
                cell = 36; over(4.5f) { tip(0.42f) }; line = null; cell = 37; over(0.9f) { if (every(0.12f)) dot(pond.x + (dice.nextFloat() - 0.5f) * s * 0.5f, pond.y, 0.05f, WATER, (dice.nextFloat() - 0.5f) * s, -s * 1.4f, 0.5f) }
                if (clumsy) { hold(62, 0.6f); oops() } else { flip = false; hold(38, 1.8f) }; still(); drop(pond)
            }
            Act.STARGAZE -> { somewhere(0.55f); val way = side(); flip = way < 0; val scope = add(31, actor.x + way * s * 0.98f, actor.y - s * 0.02f, 1.12f, true); scope.flip = way < 0; pop(scope); val stars = { if (every(0.28f)) word("✦", width * dice.nextFloat(), height * (0.08f + dice.nextFloat() * 0.25f), 0.25f + dice.nextFloat() * 0.25f, GOLD).apply { vx = 0f; vy = 0f } }; cell = 41; over(3f) { stars() }; cell = 42; over(1.7f) { stars() }; cell = 41; over(2f) { stars() }; still(); drop(scope) }
            Act.COFFEE -> { somewhere(); repeat(3) { cell = 43; over(1.3f) { if (every(0.3f)) dot(actor.x, actor.y - s * 0.62f, 0.05f, SMOKE, (dice.nextFloat() - 0.5f) * s * 0.2f, -s * 0.5f, 0.9f) }; hold(44, 0.9f) }; hold(51, 0.6f) }
            Act.TEDDY -> { somewhere(); hold(48, 1f); hold(52, 0.8f); repeat(3) { hold(53, 1.1f); hold(54, 0.9f) } }
            Act.NAP -> { somewhere(0.65f); hold(48, 1f); nap(7f) }
            Act.READ -> { val chair = chair(); hold(0, 0.6f); reads(7f); hold(2, 0.9f); reads(3f); up = 0f; still(); drop(*chair) }
            Act.INSPECT -> { repeat(2) { somewhere(0.35f); cell = 59; over(1.8f) { flip = it > 0.5f } }; cell = 42; flip = false; word("!", actor.x + s * 0.5f, actor.y - s * 1.6f, 0.6f, GOLD); over(1f) }
            Act.SCIENCE -> { somewhere(); cell = 60; over(3f) { if (every(0.25f)) dot(actor.x - s * 0.2f, actor.y - s * 0.75f, 0.05f, GREEN, (dice.nextFloat() - 0.5f) * s * 0.3f, -s * 0.7f, 0.9f, ring = true) }; cell = 61; for (i in 0 until 9) dot(actor.x, actor.y - s * 0.7f, 0.16f, SMOKE, cos(i * 0.7f) * s * 0.9f, sin(i * 0.7f) * s * 0.9f, 0.8f); over(1.2f); hold(31, 1.2f) }
            Act.PEEK -> { somewhere(); repeat(2) { hold(27, 0.9f); hold(17, 0.45f) }; hold(26, 0.9f) }
            Act.STRETCH -> { hold(51, 1f); hold(48, 0.8f); hold(26, 0.8f) }
            // An evening in the armchair. The clumsy one leans back too far.
            Act.FORT -> {
                val chair = chair(); hold(0, 0.6f); reads(6f)
                if (clumsy) { cell = 58; over(1.2f) { for (p in chair) p.turn = -9f * abs(sin(it * 9)); tilt = chair[0].turn }; word("!", actor.x + s * 0.4f, actor.y - s * 1.9f, 0.6f, GOLD); cell = 61; over(0.35f) { for (p in chair) p.turn = -80f * it * it; tilt = -80f * it * it; up = SEAT * (1 - it) }; tilt = 0f; up = 0f; for (i in 0 until 7) dot(actor.x, actor.y - s * 0.3f, 0.12f, SMOKE, cos(i * 0.9f) * s, -abs(sin(i * 0.9f)) * s * 0.5f, 0.7f); hold(31, 1.4f); still(); drop(*chair) }
                else { nap(6f); hold(51, 0.8f); still(); drop(*chair) }
            }
            Act.UMBRELLA -> { somewhere(); val cloud = add(41, actor.x, actor.y - s * 2.1f, 1.3f, true); pop(cloud); over(6f) { cell = if (it < 0.55f) 45 else 46; if (every(0.05f)) dot(actor.x + (dice.nextFloat() - 0.5f) * s * 1.7f, actor.y - s * 2.7f, 0.035f, WATER, 0f, s * 4.2f, 0.55f) }; cloud.cell = 40; over(0.8f); still(); drop(cloud) }
            Act.CHARGE -> {
                cell = 47; over(1.6f) { up = 0f }; hold(48, 1f); somewhere(0.62f); val way = side(); flip = way < 0; val box = add(35, actor.x + way * s * 1.5f, actor.y, 1.05f); pop(box); hold(47, 0.6f); hold(49, 0.9f); box.loop = 35..39; box.rate = 1.4f; line = floatArrayOf(actor.x + way * s * 0.25f, actor.y - s * 0.3f, box.x - way * s * 0.25f, box.y - s * 0.12f); nap(16f); still(); drop(box)
            }
        }
    }

    /** A leather armchair with a lamp beside it. The arms are drawn over whoever sits in it. */
    private suspend fun SequenceScope<Unit>.chair(): Array<Prop> { somewhere(0.62f); val all = arrayOf(add(42, actor.x, actor.y, 1.2f), add(43, actor.x, actor.y, 1.2f, true)); pop(*all, seconds = 0.4f); up = SEAT; return all }
    /** Reads quietly, looking up now and then. */
    private suspend fun SequenceScope<Unit>.reads(seconds: Float) { cell = 58; over(seconds) { up = SEAT + 0.006f * sin(it * seconds * 1.8f) } }
    private suspend fun SequenceScope<Unit>.nap(seconds: Float) { cell = 50; calm = true; over(seconds) { if (every(1.1f)) word("z", actor.x + s * 0.4f, actor.y - s * 1.2f, 0.4f) }; calm = false }
    /** When nobody has done anything for a while it sleeps, which costs next to nothing. */
    fun doze() = play("doze") { hold(48, 1f); while (true) nap(60f) }
    /** The phone was plugged in. */
    fun perk() = play("perk") { cell = 51; over(0.7f); repeat(3) { word("⚡", actor.x + (it - 1) * s * 0.6f, actor.y - s * 1.6f, 0.5f, GOLD) }; loop(18..23, 2f, 9f) }

    private suspend fun SequenceScope<Unit>.kick(icon: Icon) {
        val at = icon.place; val way = if (at.centerX() < width * 0.55f) 1f else -1f; walk(at.centerX() - way * (at.width() / 2 + s * 0.62f), at.bottom + s * 0.05f, fast = dice.nextBoolean())
        flip = way < 0; hold(10, 0.4f); cell = 11; val which = if (icon.name.isBlank()) "one of the app icons" else "the ${icon.name} icon"
        if (spirit == Spirit.CLUMSY && dice.nextInt(3) > 0) { tell("tried to kick $which and tripped"); val ball = picture(icon.picture, at); over(0.2f) { ball.turn = sin(it * 25) * 5 }; ball.gone = true; oops(); return }
        tell("kicked $which like a ball, just for show, and it flew back to its place")
        // The cover hides the icon under the one that flies.
        val cover = picture(icon.cover, at); val ball = picture(icon.picture, at); var vx = way * width * 0.95f; var vy = -height * 0.55f; val floor = height * 0.93f - at.height() / 2; val half = at.width() / 2
        for (i in 0 until 5) dot(at.centerX(), at.centerY(), 0.06f, GOLD, cos(i * 1.3f) * s * 2, sin(i * 1.3f) * s * 2, 0.4f)
        over(1.9f) { t -> if (t > 0.1f) cell = if (t < 0.2f) 12 else 26; vy += height * 1.9f * dt; ball.x += vx * dt; ball.y += vy * dt; ball.turn += vx * dt * 0.9f; if (ball.x < half || ball.x > width - half) { ball.x = ball.x.coerceIn(half, width - half); vx = -vx * 0.8f }; if (ball.y > floor) { ball.y = floor; vy = -abs(vy) * 0.62f; vx *= 0.75f } }
        val fx = ball.x; val fy = ball.y; val spin = ball.turn % 360; still(); over(0.55f) { ball.x = fx + (at.centerX() - fx) * it; ball.y = fy + (at.centerY() - fy) * it - sin(it * PI.toFloat()) * height * 0.12f; ball.turn = spin * (1 - it) }
        ball.gone = true; cover.gone = true; actor.cheer(); over(1.1f)
    }
    private fun picture(bitmap: Bitmap, at: RectF) = Prop(-1, at.centerX(), at.centerY(), at.width() / s, true).apply { picture = bitmap }.also { props += it }

    /** The owner slid to another page. way is the direction the page moved: 1 is to the right. */
    fun slide(way: Float) {
        val from = actor.x; val to = (from + way * width * 0.42f).coerceIn(width * 0.14f, width * 0.86f); val y = actor.y
        play("slide") {
            val go = { t: Float -> actor.x = from + (to - from) * (1 - (1 - t) * (1 - t)) }; flip = way < 0
            when (spirit) {
                Spirit.CHEERFUL -> { cell = 32; over(0.7f) { go(it); up = 0.12f * sin(it * PI.toFloat()); tilt = -way * 8 * (1 - it) } }
                Spirit.ADVENTUROUS -> { cell = 56; over(0.75f) { go(it); up = 1.1f * sin(it * PI.toFloat()); tilt = -way * 22 * cos(it * PI.toFloat()); line = floatArrayOf((from + to) / 2, -s, actor.x + way * s * 0.28f, actor.y - s * (1.3f + up)) }; line = null; tilt = 0f; up = 0f; hold(16, 0.15f) }
                Spirit.NERDY -> { flip = way > 0; cell = 58; over(0.6f) { go(it); tilt = way * 10 * sin(it * PI.toFloat()) }; tilt = 0f; hold(59, 0.7f) }
                Spirit.CLUMSY -> { cell = 62; over(0.75f) { go(it); up = 0.5f * sin(it * PI.toFloat()); tilt = way * 360 * it }; tilt = 0f; up = 0f; oops(); hold(26, 0.5f) }
                Spirit.LAIDBACK -> { cell = 0; over(0.8f) { go(it); tilt = -way * 7 * (1 - it); if (every(0.08f)) dot(actor.x, y, 0.05f, DUST, -way * s * 0.6f, -s * 0.2f, 0.4f) }; hold(3, 0.5f) }
            }
            actor.settle(actor.x, y); still(); spot?.let { walk(it.x, it.y, fast = true) }
        }
    }

    // ---- Picked up by the owner

    val held get() = name == "held"
    fun lift() = play("held") { cell = 17; var before = actor.x; while (true) { val pull = ((actor.x - before) / max(dt, 0.005f) / s * 5f).coerceIn(-28f, 28f); before = actor.x; tilt += (pull - tilt) * min(1f, dt * 9); up = 0.03f * sin(actor.pose.time * 9); yield(Unit) } }
    fun carry(x: Float, y: Float) { if (held) actor.settle(x.coerceIn(width * 0.08f, width * 0.92f), y.coerceIn(height * 0.14f, height * 0.96f)) }
    /** Let go: it lands and stays there. */
    fun land() { spot = android.graphics.PointF(actor.x, actor.y); play("land") { hold(16, 0.2f); if (spirit == Spirit.CLUMSY) oops(); still(); actor.wave(); over(0.9f) }; tell("was picked up and moved by the owner") }

    // ---- Drawing

    private val ink = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG); private val from = Rect(); private val to = RectF(); private val path = android.graphics.Path()

    fun draw(canvas: Canvas, figure: Figure) {
        val book = if (props.any { it.cell >= 0 }) Sprites.props() else null; val lean = leaning; canvas.save(); if (lean != 0f) canvas.rotate(lean, actor.x, actor.y)
        for (p in props) if (!p.front) draw(canvas, p, book)
        line?.let { ink.reset(); ink.isAntiAlias = true; ink.strokeCap = Paint.Cap.ROUND; val rope = name != "FISH" && name != "CHARGE"; ink.strokeWidth = s * if (rope) 0.09f else if (name == "CHARGE") 0.055f else 0.02f; ink.color = if (rope) ROPE_DARK else WHITE; if (name == "CHARGE") ink.color = CABLE; canvas.drawLine(it[0], it[1], it[2], it[3], ink); if (rope) { ink.strokeWidth = s * thick; ink.color = ROPE; canvas.drawLine(it[0], it[1], it[2], it[3], ink) } }
        if (seen && actor.shown > 0.02f) {
            canvas.save(); through?.let { canvas.clipRect(it) }
            if (cell >= 0 && Sprites.acts(figure.look) != null) figure.act(canvas, actor.x, actor.y, s * grow, cell, flip, tilt, up) else figure.draw(canvas, actor.x, actor.y, s * actor.shown * grow, actor.pose)
            canvas.restore()
        }
        for (p in props) if (p.front) draw(canvas, p, book); canvas.restore()
        words?.takeIf { seen && !arriving }?.let { say(canvas, it) }
    }

    private fun draw(canvas: Canvas, p: Prop, book: Bitmap?) {
        if (p.scale <= 0.01f) return; ink.reset(); ink.isAntiAlias = true; ink.isFilterBitmap = true; val size = p.scale * s; canvas.save(); canvas.translate(p.x, p.y); if (p.turn != 0f) canvas.rotate(p.turn); if (p.flip) canvas.scale(-1f, 1f)
        val own = p.picture; val word = p.word
        when {
            own != null -> { to.set(-size / 2, -size * own.height / own.width / 2, size / 2, size * own.height / own.width / 2); canvas.drawBitmap(own, null, to, ink) }
            word != null -> { ink.textSize = size; ink.textAlign = Paint.Align.CENTER; ink.isFakeBoldText = true; ink.setShadowLayer(size * 0.12f, 0f, size * 0.04f, 0xAA1A1430.toInt()); ink.color = p.color; ink.alpha = (255 * p.fade).toInt().coerceIn(0, 255); canvas.drawText(word, 0f, 0f, ink) }
            p.cell < 0 -> { ink.color = p.color; val full = ink.alpha; if (p.ring) { ink.alpha = (full * 0.25f * p.fade).toInt(); canvas.drawCircle(0f, 0f, size, ink); ink.style = Paint.Style.STROKE; ink.strokeWidth = max(2f, size * 0.12f) }; ink.alpha = (full * p.fade).toInt().coerceIn(0, 255); canvas.drawCircle(0f, 0f, size, ink); if (p.ring) { ink.style = Paint.Style.FILL; ink.color = WHITE; ink.alpha = (220 * p.fade).toInt(); canvas.drawCircle(-size * 0.35f, -size * 0.38f, size * 0.17f, ink) } }
            book != null -> { ink.alpha = (255 * p.fade).toInt().coerceIn(0, 255); Figure.cell(book, p.cell, 8, 6, from); Figure.spot(size, book.width / 8f / (book.height / 6f), to); canvas.drawBitmap(book, from, to, ink) }
        }
        canvas.restore()
    }

    /** What it asks when it's called, in a bubble over its head. */
    private fun say(canvas: Canvas, text: String) {
        ink.reset(); ink.isAntiAlias = true; ink.textSize = max(s * 0.3f, 13f * canvas.density.coerceAtLeast(160) / 160f).coerceAtMost(width * 0.05f); ink.isFakeBoldText = true; val wide = ink.measureText(text) / 2 + s * 0.24f; val high = ink.textSize * 0.95f
        val x = actor.x.coerceIn(wide + s * 0.1f, max(wide + s * 0.1f, width - wide - s * 0.1f)); val y = actor.y - s * 2.15f - high; ink.color = WHITE; ink.setShadowLayer(s * 0.1f, 0f, s * 0.04f, 0x551A1430)
        path.reset(); path.addRoundRect(x - wide, y - high, x + wide, y + high, high, high, android.graphics.Path.Direction.CW); path.moveTo(actor.x - s * 0.13f, y + high * 0.9f); path.lineTo(actor.x, y + high + s * 0.2f); path.lineTo(actor.x + s * 0.13f, y + high * 0.9f); path.close(); canvas.drawPath(path, ink)
        ink.clearShadowLayer(); ink.color = 0xFF2B2440.toInt(); ink.textAlign = Paint.Align.CENTER; canvas.drawText(text, x, y + ink.textSize * 0.35f, ink)
    }

    companion object {
        private const val SEAT = 0.42f
        private const val WHITE = -1; private const val GOLD = 0xFFFFD257.toInt(); private const val EMBER = 0xFFFF9A3D.toInt(); private const val SMOKE = 0x99B8BCCB.toInt(); private const val DUST = 0x99E8E2D6.toInt()
        private const val BUBBLE = 0xFFBFE9FF.toInt(); private const val WATER = 0xFF6CC8F5.toInt(); private const val GREEN = 0xFF7DF0A0.toInt(); private const val ROPE = 0xFFE0B97A.toInt(); private const val CABLE = 0xFF3A3F55.toInt(); private const val ROPE_DARK = 0xFF8A5F34.toInt()
        /** What the bubble says. */
        fun hello(spirit: Spirit, night: Boolean, dice: Random = Random.Default): String = if (night) listOf("*yawn* What's up?", "Still up? What do you need?", "Mmm? I'm awake.").random(dice) else when (spirit) {
            Spirit.CHEERFUL -> listOf("Hi! What can I do?", "You called?", "What's next?"); Spirit.ADVENTUROUS -> listOf("Where to?", "Ready! What's the mission?", "What are we doing?"); Spirit.NERDY -> listOf("What's the question?", "How can I help?", "Let's figure it out.")
            Spirit.CLUMSY -> listOf("I'm okay! What's up?", "Whoops. You called?", "Meant to do that. Yes?"); Spirit.LAIDBACK -> listOf("Hey. What's up?", "What do you need?", "I'm listening.")
        }.random(dice)
    }
}
