package app.york

import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import kotlin.math.PI
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.math.sin
import org.json.JSONObject

/** How the owner's character looks. */
data class Look(val kind: Kind = Kind.ROBOT, val skin: Int = 2, val hair: Int = 2, val outfit: Int = 7, val extra: Int = 8, val style: Style = Style.MESSY, val hat: Hat = Hat.NONE, val gear: Gear = Gear.NONE, val eyes: Eyes = Eyes.ROUND,
    val shape: Shape = Shape.ROUND, val face: Face = Face.PLAIN, val beard: Beard = Beard.NONE, val wear: Wear = Wear.PLAIN, /** In its bathrobe, late at night. Never saved. */ val robe: Boolean = false) {
    enum class Kind(val label: String) { PERSON("Person"), CAT("Cat"), BEAR("Bear"), BUNNY("Bunny"), FROG("Frog"), DINO("Dino"), ROBOT("Robot") }
    enum class Style(val label: String) { MESSY("Messy"), SHORT("Short"), LONG("Long"), BUN("Bun"), CURLY("Curly"), SPIKY("Spiky"), BALD("Bald"),
        STRAIGHT("Straight"), PONYTAIL("Ponytail"), BRAIDS("Braids"), LOCS("Locs"), AFRO("Afro"), PUFFS("Puffs"), COILS("Short coils"), FADE("Fade") }
    enum class Hat(val label: String) { NONE("None"), CAP("Cap"), BEANIE("Beanie"), CROWN("Crown"), WIZARD("Wizard hat"), HEADPHONES("Headphones"), BOW("Bow"), HIJAB("Hijab"), TURBAN("Turban"), KIPPAH("Kippah") }
    enum class Gear(val label: String) { NONE("None"), BACKPACK("Backpack"), CAPE("Cape"), SCARF("Scarf") }
    enum class Eyes(val label: String) { ROUND("Round"), BIG("Big"), SLEEPY("Sleepy"), GLASSES("Glasses") }
    enum class Shape(val label: String) { ROUND("Round"), ALMOND("Almond"), MONOLID("Monolid"), HOODED("Hooded") }
    enum class Face(val label: String) { PLAIN("Plain"), LASHES("Lashes"), MAKEUP("Makeup"), FRECKLES("Freckles") }
    enum class Beard(val label: String) { NONE("None"), MUSTACHE("Mustache"), GOATEE("Goatee"), FULL("Beard") }
    /** PLAIN is a robot's bare shell. Everyone else wears a hoodie then. */
    enum class Wear(val label: String) { PLAIN("None"), HOODIE("Hoodie"), DRESS("Dress") }

    fun json() = JSONObject().put("kind", kind.name).put("skin", skin).put("hair", hair).put("outfit", outfit).put("extra", extra).put("style", style.name).put("hat", hat.name).put("gear", gear.name).put("eyes", eyes.name)
        .put("shape", shape.name).put("face", face.name).put("beard", beard.name).put("wear", wear.name)

    companion object {
        val SKINS = intArrayOf(0xFFFFE0C7.toInt(), 0xFFF3C6A0.toInt(), 0xFFDDA27A.toInt(), 0xFFB97A50.toInt(), 0xFF8A5535.toInt(), 0xFF5B3623.toInt(),
            0xFFFFD3B0.toInt(), 0xFFE8B98C.toInt(), 0xFFC98F5E.toInt(), 0xFFA2683F.toInt(), 0xFF6F4429.toInt(), 0xFF3F2418.toInt())
        /** From light to dark. Looks are saved by number, so newer tones were added at the end. */
        val SKIN_ORDER = listOf(0, 6, 1, 7, 2, 8, 3, 9, 4, 10, 5, 11)
        val SKIN_NAMES = listOf("Lightest", "Light", "Tan", "Brown", "Deep brown", "Espresso", "Peach", "Golden", "Olive", "Caramel", "Rich brown", "Ebony")
        val COLORS = intArrayOf(0xFFF4F1EA.toInt(), 0xFFFFC93C.toInt(), 0xFFFF8A3D.toInt(), 0xFF6B4028.toInt(), 0xFFEF4B4B.toInt(), 0xFFFF7EB6.toInt(), 0xFF9B6BFF.toInt(), 0xFF3F7BFF.toInt(), 0xFF35C4E8.toInt(), 0xFF3DBB6B.toInt(), 0xFF8A93A3.toInt(), 0xFF2B2F3A.toInt())
        val NAMES = listOf("White", "Yellow", "Orange", "Brown", "Red", "Pink", "Purple", "Blue", "Sky blue", "Green", "Gray", "Black")

        private inline fun <reified T : Enum<T>> one(json: JSONObject, name: String, other: T) = enumValues<T>().firstOrNull { it.name == json.optString(name) } ?: other
        fun from(text: String?): Look = try { JSONObject(text!!).let { Look(one(it, "kind", Kind.PERSON), it.getInt("skin").coerceIn(SKINS.indices), it.getInt("hair").coerceIn(COLORS.indices), it.getInt("outfit").coerceIn(COLORS.indices), it.getInt("extra").coerceIn(COLORS.indices), one(it, "style", Style.MESSY), one(it, "hat", Hat.NONE), one(it, "gear", Gear.NONE), one(it, "eyes", Eyes.ROUND), one(it, "shape", Shape.ROUND), one(it, "face", Face.PLAIN), one(it, "beard", Beard.NONE), one(it, "wear", Wear.PLAIN)) } } catch (_: Exception) { Look() }
        fun random() = Look(Kind.entries.random(), SKINS.indices.random(), COLORS.indices.random(), COLORS.indices.random(), COLORS.indices.random(), Style.entries.random(), Hat.entries.random(), Gear.entries.random(), Eyes.entries.random(), Shape.entries.random(), Face.entries.random(), if (kotlin.random.Random.nextInt(3) == 0) Beard.entries.random() else Beard.NONE, Wear.entries.random())

        private val words = mapOf("white" to 0, "yellow" to 1, "gold" to 1, "golden" to 1, "blonde" to 1, "blond" to 1, "orange" to 2, "ginger" to 2, "brown" to 3, "red" to 4, "pink" to 5, "purple" to 6, "violet" to 6, "blue" to 7, "navy" to 7, "teal" to 8, "turquoise" to 8, "cyan" to 8, "green" to 9, "gray" to 10, "grey" to 10, "silver" to 10, "black" to 11)
        private val kinds = mapOf("cat" to Kind.CAT, "kitty" to Kind.CAT, "kitten" to Kind.CAT, "bear" to Kind.BEAR, "panda" to Kind.BEAR, "bunny" to Kind.BUNNY, "rabbit" to Kind.BUNNY, "frog" to Kind.FROG, "dino" to Kind.DINO, "dinosaur" to Kind.DINO, "dragon" to Kind.DINO, "robot" to Kind.ROBOT, "android" to Kind.ROBOT,
            "person" to Kind.PERSON, "human" to Kind.PERSON, "boy" to Kind.PERSON, "girl" to Kind.PERSON, "man" to Kind.PERSON, "woman" to Kind.PERSON, "guy" to Kind.PERSON, "kid" to Kind.PERSON, "wizard" to Kind.PERSON, "king" to Kind.PERSON, "queen" to Kind.PERSON, "superhero" to Kind.PERSON, "hero" to Kind.PERSON)
        private val hats = mapOf("cap" to Hat.CAP, "beanie" to Hat.BEANIE, "crown" to Hat.CROWN, "king" to Hat.CROWN, "queen" to Hat.CROWN, "wizard" to Hat.WIZARD, "witch" to Hat.WIZARD, "headphones" to Hat.HEADPHONES, "headset" to Hat.HEADPHONES, "bow" to Hat.BOW, "hijab" to Hat.HIJAB, "headscarf" to Hat.HIJAB, "turban" to Hat.TURBAN, "dastar" to Hat.TURBAN, "kippah" to Hat.KIPPAH, "yarmulke" to Hat.KIPPAH)
        private val beards = mapOf("beard" to Beard.FULL, "bearded" to Beard.FULL, "goatee" to Beard.GOATEE, "mustache" to Beard.MUSTACHE, "moustache" to Beard.MUSTACHE)
        private val faces = mapOf("lashes" to Face.LASHES, "eyelashes" to Face.LASHES, "makeup" to Face.MAKEUP, "lipstick" to Face.MAKEUP, "freckles" to Face.FRECKLES)
        private val shapes = mapOf("almond" to Shape.ALMOND, "monolid" to Shape.MONOLID, "monolids" to Shape.MONOLID, "hooded" to Shape.HOODED)
        private val gears = mapOf("backpack" to Gear.BACKPACK, "bag" to Gear.BACKPACK, "cape" to Gear.CAPE, "superhero" to Gear.CAPE, "hero" to Gear.CAPE, "scarf" to Gear.SCARF)
        private val styles = mapOf("messy" to Style.MESSY, "short" to Style.SHORT, "long" to Style.LONG, "bun" to Style.BUN, "curly" to Style.CURLY, "afro" to Style.AFRO, "straight" to Style.STRAIGHT, "ponytail" to Style.PONYTAIL, "braids" to Style.BRAIDS, "braided" to Style.BRAIDS, "locs" to Style.LOCS, "dreads" to Style.LOCS, "dreadlocks" to Style.LOCS, "puffs" to Style.PUFFS, "coils" to Style.COILS, "coily" to Style.COILS, "fade" to Style.FADE, "spiky" to Style.SPIKY, "bald" to Style.BALD)
        private val eyed = mapOf("glasses" to Eyes.GLASSES, "sleepy" to Eyes.SLEEPY, "big" to Eyes.BIG)

        private val change = Regex("^(?:(?:please|can you|could you|now) )*(?:(?:make|change|turn|switch) (?:your |the )?(?:character|avatar|buddy|look|appearance|yourself)(?: look like| look| into| to be| to| be)?|(?:turn|change|transform) into|wear|put on(?= (?:(?:a|an|your) |(?:glasses|headphones)$))|(?:be|become|look like)(?= (?:a|an) ))(?: (?:a|an))? (.+)$")
        /** "Turn into a green frog", "wear a crown". Null when it isn't about the character, or nothing in it is known. */
        fun command(said: String, old: Look): Look? = change.matchEntire(Rules.simple(said))?.let { describe(it.groupValues[1], old) }?.takeIf { it != old }

        /** Reads a description such as "an orange cat with a purple cape and glasses". Anything it doesn't mention stays as it was. */
        fun describe(text: String, old: Look): Look {
            val said = Rules.simple(text).split(' '); var look = old; var tint: Int? = null; var first: Int? = null
            for ((index, word) in said.withIndex()) {
                val without = said.getOrNull(index - 1).let { it == "no" || it == "without" } || (said.getOrNull(index - 2).let { it == "no" || it == "without" } && said.getOrNull(index - 1) in setOf("a", "the", "any"))
                // "An orange and blue robot" is orange, dressed in blue.
                words[word]?.let { first = if (said.getOrNull(index - 1) == "and") tint else null; tint = it }
                kinds[word]?.let { kind -> look = look.copy(kind = kind); if (kind != Kind.PERSON) { (first ?: tint)?.let { look = look.copy(hair = it) }; if (first != null) look = look.copy(outfit = tint!!); tint = null }; first = null; if (word == "panda") look = look.copy(hair = 0, extra = 11) }
                hats[word]?.let { look = look.copy(hat = if (without) Hat.NONE else it); tint?.let { color -> look = look.copy(extra = color) }; tint = null }
                gears[word]?.let { look = look.copy(gear = if (without) Gear.NONE else it); tint?.let { color -> look = look.copy(extra = color) }; tint = null }
                if (word == "hat" && without) look = look.copy(hat = Hat.NONE)
                styles[word]?.let { look = look.copy(style = it) }
                beards[word]?.let { look = look.copy(beard = if (without) Beard.NONE else it); tint = null }
                faces[word]?.let { look = look.copy(face = if (without) Face.PLAIN else it) }
                shapes[word]?.let { look = look.copy(shape = it) }
                if (word == "dress" || word == "hoodie") look = look.copy(wear = if (without) Wear.PLAIN else if (word == "dress") Wear.DRESS else Wear.HOODIE)
                eyed[word]?.let { look = look.copy(eyes = if (without) Eyes.ROUND else it); if (word == "glasses") tint = null }
                if (word == "hair" || word == "fur") { tint?.let { look = look.copy(hair = it) }; tint = null }
                if (word in setOf("shirt", "outfit", "hoodie", "sweater", "clothes", "jacket", "dress", "suit", "top", "tshirt")) { tint?.let { look = look.copy(outfit = it) }; tint = null }
                if (word == "skin") { val at = said.getOrNull(index - 1); mapOf("pale" to 0, "light" to 1, "tan" to 2, "brown" to 3, "dark" to 4, "black" to 5)[at]?.let { look = look.copy(skin = it) }; tint = null }
            }
            return look
        }
    }
}

/** One moment of the character's movement. Angles are in radians. */
class Pose {
    /** Which way it faces: 0 is toward the viewer, PI/2 is to the right of the screen. */
    var turn = 0f
    var headTurn = 0f
    /** How far the head tips back. About 0.9 looks straight at the viewer. */
    var lookUp = 0f
    var step = 0f
    /** 0 stands, 1 runs. */
    var speed = 0f
    var lift = 0f
    var squash = 0f
    var wave = 0f
    var cheer = 0f
    var point = 0f
    var blink = 0f
    var dozing = false
    var listening = false
    var talk = 0f
    var time = 0f
}

/** Draws the character from pictures of its 3D figure, so it's the same one that sits at the game table. */
class Figure(var look: Look) {
    private val shade = Paint(Paint.ANTI_ALIAS_FLAG).apply { shader = RadialGradient(0f, 0f, 1f, intArrayOf(0x59000000, 0x33000000, 0), floatArrayOf(0f, 0.55f, 1f), Shader.TileMode.CLAMP) }
    private val smooth = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)
    private val from = Rect(); private val to = RectF()

    /** x and y are where it stands. scale is about half its height in pixels. */
    fun draw(canvas: Canvas, x: Float, y: Float, scale: Float, pose: Pose) {
        val sheet = Sprites.of(look) ?: return; val frame = frame(pose); val run = frame < 0
        val book = if (run) sheet.runs else sheet.stills; val columns = if (run) Sprites.TURNS else Sprites.COLUMNS; val rows = if (run) Sprites.STEPS else Sprites.ROWS; val at = if (run) -frame - 1 else frame
        val wide = book.width / columns; val high = book.height / rows
        // A pixel is left out all round, so a neighboring picture never shows at the edge.
        from.set(at % columns * wide + 1, at / columns * high + 1, (at % columns + 1) * wide - 1, (at / columns + 1) * high - 1)
        canvas.save(); canvas.translate(x, y); canvas.scale(scale, scale)
        val far = max(0.45f, 1 - pose.lift * 0.35f)
        canvas.save(); canvas.scale(0.6f * far, 0.36f * far); shade.alpha = (255 * far).toInt(); canvas.drawCircle(0f, 0f, 1f, shade); canvas.restore()
        val tall = 1 - pose.squash * 0.2f + if (run) 0f else sin(pose.time * 2.2f) * 0.008f
        canvas.translate(0f, -pose.lift); canvas.scale(1 + pose.squash * 0.16f, tall)
        to.set(-TALL * wide / high / 2, -TALL * GROUND, TALL * wide / high / 2, TALL * (1 - GROUND)); canvas.drawBitmap(book, from, to, smooth); canvas.restore()
    }

    /** One picture of what it does on the home screen. */
    fun act(canvas: Canvas, x: Float, y: Float, scale: Float, cell: Int, flip: Boolean, tilt: Float, up: Float) {
        val book = Sprites.acts(look) ?: return; cell(book, cell, Sprites.COLUMNS, Sprites.ACT_ROWS, from); canvas.save(); canvas.translate(x, y)
        val far = max(0.45f, 1 - up * 0.35f); canvas.save(); canvas.scale(0.6f * far * scale, 0.36f * far * scale); shade.alpha = (255 * far).toInt(); if (tilt == 0f) canvas.drawCircle(0f, 0f, 1f, shade); canvas.restore()
        canvas.translate(0f, -up * scale); if (tilt != 0f) { canvas.translate(0f, -scale * 0.9f); canvas.rotate(tilt); canvas.translate(0f, scale * 0.9f) }; if (flip) canvas.scale(-1f, 1f)
        spot(scale, book.width.toFloat() / Sprites.COLUMNS / (book.height.toFloat() / Sprites.ACT_ROWS), to); canvas.drawBitmap(book, from, to, smooth); canvas.restore()
    }

    companion object {
        /** Where a numbered picture is in its book. */
        fun cell(book: android.graphics.Bitmap, at: Int, columns: Int, rows: Int, to: Rect) { val wide = book.width / columns; val high = book.height / rows; to.set(at % columns * wide + 1, at / columns * high + 1, (at % columns + 1) * wide - 1, (at / columns + 1) * high - 1) }
        /** Where a picture goes, around the point it stands on. shape is its width over its height. */
        fun spot(scale: Float, shape: Float, to: RectF) = to.set(-TALL * shape / 2 * scale, -TALL * GROUND * scale, TALL * shape / 2 * scale, TALL * (1 - GROUND) * scale)

        /** How much of the character's world one picture shows, and where the ground is in it. The same numbers are in assets/game/sheet.js. */
        private const val TALL = 2.9f
        private const val GROUND = 0.84f

        /** Which picture shows this moment. Stills count from 0; running steps are -1 and below. The order is the one in assets/game/sheet.js. */
        fun frame(pose: Pose): Int {
            val part = 2 * PI.toFloat() / Sprites.TURNS; val turn = Math.floorMod((pose.turn / part).roundToInt(), Sprites.TURNS); val shut = pose.blink >= 0.5f
            if (pose.cheer > 0.4f) return 44 + (pose.time * 10).toInt() % 3
            if (pose.speed > 0.35f) return -1 - turn - Sprites.TURNS * Math.floorMod((pose.step / (2 * PI.toFloat()) * Sprites.STEPS).toInt(), Sprites.STEPS)
            if (pose.lookUp < -0.2f && !shut) return 47
            if (pose.point > 0.4f) return 32 + turn
            if (pose.wave > 0.4f) return 24 + (pose.time * 9).toInt() % 4
            val up = pose.lookUp > 0.5f; val aside = if (pose.headTurn > 0.22f) 1 else if (pose.headTurn < -0.22f) 0 else -1
            if (turn != 0) return if (up) 12 + turn else turn
            return if (up) when { pose.talk > 0.5f -> 31; pose.talk > 0.12f -> 30; pose.listening -> if (shut) 50 else 49; shut -> 28; aside >= 0 -> 52 + aside; else -> 12 }
            else when { shut -> if (pose.dozing) 48 else 29; aside >= 0 -> 54 + aside; else -> 0 }
        }
    }
}
