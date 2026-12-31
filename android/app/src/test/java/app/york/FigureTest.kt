package app.york

import android.graphics.Bitmap
import android.graphics.Canvas
import java.io.File
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.Robolectric
import android.view.View

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class FigureTest {
    @Test fun understandsADescription() {
        val cat = Look.describe("an orange cat with a purple cape and glasses", Look(hat = Look.Hat.CAP))
        assertEquals(Look.Kind.CAT, cat.kind); assertEquals(2, cat.hair); assertEquals(Look.Gear.CAPE, cat.gear); assertEquals(6, cat.extra); assertEquals(Look.Eyes.GLASSES, cat.eyes); assertEquals(Look.Hat.CAP, cat.hat)
        val girl = Look.describe("a girl with long red hair, a blue hoodie and no hat", cat)
        assertEquals(Look.Kind.PERSON, girl.kind); assertEquals(Look.Style.LONG, girl.style); assertEquals(4, girl.hair); assertEquals(7, girl.outfit); assertEquals(Look.Hat.NONE, girl.hat)
        assertEquals(girl, Look.from(girl.json().toString())); assertEquals(Look(), Look.from("broken"))
        assertEquals(Look.Kind.FROG, Look.command("Turn into a green frog", Look())!!.kind); assertEquals(Look.Hat.CROWN, Look.command("wear a crown", Look())!!.hat); assertEquals(Look.Kind.CAT, Look.command("make your character a black cat", Look())!!.kind)
        for (other in listOf("turn into the next song", "be funnier", "make a note about the cat", "change your name to Bear", "text Sam a picture of a cat")) assertNull(other, Look.command(other, Look()))
    }

    /** Anyone can be made, in any mix, and looks saved before the new choices stay as they were. */
    @Test fun everyoneCanBeMade() {
        val one = Look.describe("a woman with dark brown skin, black braids, freckles and a yellow dress", Look()); assertEquals(Look.Kind.PERSON, one.kind); assertEquals(Look.Style.BRAIDS, one.style); assertEquals(Look.Face.FRECKLES, one.face); assertEquals(Look.Wear.DRESS, one.wear)
        val two = Look.describe("a man with an afro and a beard", Look()); assertEquals(Look.Style.AFRO, two.style); assertEquals(Look.Beard.FULL, two.beard); assertEquals(Look.Hat.HIJAB, Look.describe("a girl with a purple hijab", Look()).hat)
        assertEquals(one, Look.from(one.json().toString())); assertEquals(Look.SKINS.size, Look.SKIN_NAMES.size); assertEquals(Look.SKINS.indices.toList(), Look.SKIN_ORDER.sorted())
        assertEquals(listOf(0xFFFFE0C7.toInt(), 0xFF5B3623.toInt()), listOf(Look.SKINS[0], Look.SKINS[5]))
        val old = Look.from("""{"kind":"PERSON","skin":3,"hair":2,"outfit":7,"extra":8,"style":"LONG","hat":"NONE","gear":"NONE","eyes":"ROUND"}"""); assertEquals(Look(kind = Look.Kind.PERSON, skin = 3, style = Look.Style.LONG), old)
    }

    /** The robot has a bare shell of its own, and a hoodie is something else with pictures of its own. */
    @Test fun aRobotCanWearAHoodie() {
        assertEquals(Look.Wear.PLAIN, Look().wear); val warm = Look.command("wear a hoodie", Look())!!; assertEquals(Look.Wear.HOODIE, warm.wear); assertFalse(Sprites.has(warm)); assertNotEquals(Sprites.id(warm), Sprites.id(Look()))
        assertEquals(warm, Look.from(warm.json().toString())); assertEquals(Look.Wear.PLAIN, Look.describe("a robot with no hoodie", warm).wear)
    }

    @Test fun twoColorsDressARobot() {
        val robot = Look.describe("an orange and blue robot", Look(kind = Look.Kind.CAT, hair = 0, outfit = 1)); assertEquals(Look.Kind.ROBOT, robot.kind); assertEquals(2, robot.hair); assertEquals(7, robot.outfit)
        assertEquals(Look.Kind.ROBOT, Look().kind)
    }

    /** Every moment has a picture. Also saves a sheet, so it can be checked by eye. */
    @Test fun drawsFromPictures() {
        val end = System.currentTimeMillis() + 20_000; while (Sprites.of(Look()) == null && System.currentTimeMillis() < end) { Thread.sleep(20); org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle() }
        val sheet = Sprites.of(Look())!!; assertEquals(2400, sheet.stills.width); assertEquals(2450, sheet.stills.height); assertEquals(2304, sheet.runs.width); assertEquals(1792, sheet.runs.height)
        // A view that still has an old look gets the pictures in use, and doesn't fetch its own.
        repeat(5) { assertSame(sheet, Sprites.of(Look(kind = Look.Kind.FROG))); assertSame(sheet, Sprites.of(Look())); org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle() }
        // Late at night the app and the character over other apps ask for the same robe, and until its pictures exist neither makes the other start over.
        repeat(5) { assertSame(sheet, Sprites.of(Look(robe = true))); org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle() }
        val actor = Actor(kotlin.random.Random(5)); actor.enter(500f, 1500f); actor.yard.set(100f, 800f, 900f, 1900f); val seen = HashSet<Int>()
        for (mood in listOf(Actor.Mood.LISTEN, Actor.Mood.WORK, Actor.Mood.ASK, Actor.Mood.IDLE)) { actor.mood = mood; repeat(2_000) { if (it == 900) actor.cheer(); if (it == 1200) actor.sigh(); if (it == 1500) actor.go(300f, 900f, true); actor.talking = it in 200..400; actor.drowsy = it > 1700; actor.tick(0.016f); val frame = Figure.frame(actor.pose); assertTrue("$frame", frame in -96..55); seen += frame } }
        for (frame in listOf(12, 24, 28, 30, 31, 44, 47, 48, 49)) assertTrue("never shown: $frame", frame in seen); assertTrue(seen.count { it < 0 } > 30)
        val poses = listOf(Pose().apply { lookUp = 0.8f }, Pose().apply { lookUp = 0.8f; wave = 1f }, Pose().apply { turn = 1.57f; step = 0.9f; speed = 1f }, Pose().apply { turn = 2.6f; step = 2.4f; speed = 1f }, Pose().apply { turn = -0.8f; point = 1f }, Pose().apply { cheer = 1f; lift = 0.4f; lookUp = 0.8f }, Pose().apply { lookUp = 0.8f; listening = true }, Pose().apply { lookUp = -0.35f })
        val picture = Bitmap.createBitmap(poses.size * 260, 330, Bitmap.Config.ARGB_8888); val canvas = Canvas(picture); canvas.drawColor(0xFFDDE3EE.toInt())
        poses.forEachIndexed { column, pose -> Figure(Look()).draw(canvas, column * 260 + 130f, 275f, 105f, pose) }
        File("build/figures.png").outputStream().use { picture.compress(Bitmap.CompressFormat.PNG, 100, it) }; assertNotEquals(0xFFDDE3EE.toInt(), picture.getPixel(130, 200))
    }

    /** Only finished pictures under a proper name are kept, and a new look shows the old pictures until its own are there. */
    @Test fun keepsPicturesOfEachLook() {
        val cat = Look(kind = Look.Kind.CAT); assertFalse(Sprites.has(cat)); Sprites.save("../../evil", "data:image/webp;base64,AAAA", "data:image/webp;base64,AAAA", "data:image/webp;base64,AAAA")
        Sprites.save(Sprites.id(cat), "data:image/webp;base64,AAAA", "data:image/webp;base64,AAAA", "data:image/webp;base64,AAAA"); val end = System.currentTimeMillis() + 5_000; while (!Sprites.has(cat) && System.currentTimeMillis() < end) Thread.sleep(20)
        assertTrue(Sprites.has(cat)); assertNotEquals(Sprites.id(cat), Sprites.id(Look()))
        val folder = File(org.robolectric.RuntimeEnvironment.getApplication().filesDir, "character"); assertEquals(3, folder.list()!!.size)
        assertNotEquals("the robe has its own pictures", Sprites.id(cat), Sprites.id(cat.copy(robe = true))); assertFalse(cat.copy(robe = true).json().has("robe"))
    }

    /** What the owner picked stays on at every hour, unless they turned the bathrobe on. */
    @Test fun theClothesTheOwnerPickedStayOn() {
        val mine = Look(kind = Look.Kind.BEAR, wear = Look.Wear.HOODIE, outfit = 4); Store.robe = false
        for (hour in 0..23) assertEquals("at $hour", mine, mine.dressed(hour))
        Store.robe = true; assertTrue(mine.dressed(23).robe); assertTrue(mine.dressed(3).robe); assertFalse(mine.dressed(12).robe); Store.robe = false
    }

    /** Going back to an older look and trying others for a moment mustn't throw away its pictures. */
    @Test fun thePicturesInUseAreKept() {
        val before = Store.look; val mine = Look(kind = Look.Kind.DINO); Store.look = mine; val one = "data:image/webp;base64,AAAA"
        fun save(look: Look) { Sprites.save(Sprites.id(look), one, one, one); val end = System.currentTimeMillis() + 5_000; while (!Sprites.has(look) && System.currentTimeMillis() < end) Thread.sleep(10); assertTrue(Sprites.has(look)); Thread.sleep(50) }
        try { save(mine); val others = (0..7).map { Look(kind = Look.Kind.FROG, hair = it) }; others.forEach(::save); assertTrue(Sprites.has(mine)); assertFalse("old ones still go", Sprites.has(others[0])) } finally { Store.look = before }
    }

    @Test fun runsToWhereItIsNeededAndThenLeaves() {
        val actor = Actor(kotlin.random.Random(3)); actor.enter(500f, 1500f); actor.yard.set(100f, 800f, 900f, 1900f); actor.mood = Actor.Mood.LISTEN
        repeat(60) { actor.tick(0.016f) }; assertEquals(1f, actor.shown, 0.01f); assertTrue(actor.pose.lookUp > 0.6f)
        actor.mood = Actor.Mood.WORK; actor.go(200f, 300f, true); repeat(60) { actor.tick(0.016f) }
        assertEquals(200f, actor.x, 8f); assertEquals(300f, actor.y, 8f)
        var looked = 0; repeat(3_000) { actor.tick(0.016f); if (actor.pose.lookUp > 0.6f) looked++; assertTrue(actor.x in 50f..950f && actor.y in 250f..1950f) }
        assertTrue("looks up now and then: $looked", looked in 300..2_200)
        actor.mood = Actor.Mood.LEAVE; repeat(40) { actor.tick(0.016f) }; assertEquals(0f, actor.shown, 0f)
        // Touches must always go through to the app below.
        assertTrue(Buddy.FLAGS and android.view.WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE != 0 && Buddy.FLAGS and android.view.WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE != 0)
    }

    private fun shoot(name: String, activity: android.app.Activity) {
        val root = activity.window.decorView; root.measure(View.MeasureSpec.makeMeasureSpec(1080, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(2300, View.MeasureSpec.EXACTLY)); root.layout(0, 0, 1080, 2300)
        val sheet = Bitmap.createBitmap(1080, 2300, Bitmap.Config.ARGB_8888); repeat(30) { android.os.SystemClock.setCurrentTimeMillis(android.os.SystemClock.uptimeMillis() + 40); root.draw(Canvas(sheet)) }
        File("build/$name.png").outputStream().use { sheet.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }
    @Test @Config(qualifiers = "w411dp-h876dp-xxhdpi") fun drawsTheScreens() {
        for (kind in Game.Kind.entries) shoot("game-${kind.name.lowercase()}", Robolectric.buildActivity(GameActivity::class.java, android.content.Intent().putExtra("kind", kind.name)).setup().get().also { if (kind == Game.Kind.CHESS) it.hear(Games.find("e4", it.game, 1)!!) })
        shoot("pick", Robolectric.buildActivity(PickActivity::class.java).setup().get()); shoot("look", Robolectric.buildActivity(LookActivity::class.java).setup().get()); shoot("home", Robolectric.buildActivity(MainActivity::class.java).setup().get()); shoot("welcome", Robolectric.buildActivity(WelcomeActivity::class.java).setup().get())
    }
}
