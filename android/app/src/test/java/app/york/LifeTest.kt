package app.york

import android.Manifest
import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.accessibility.AccessibilityEvent
import java.io.File
import kotlin.random.Random
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class LifeTest {
    /** Other tests run in the same process and can leave a game open or the assistant stopped. */
    @org.junit.Before fun fresh() { Games.screen = null; Store.resume(); Store.buddy = true }
    private fun life(spirit: Spirit, seed: Int = 4): Pair<Life, Actor> {
        val actor = Actor(Random(seed)); actor.size = 160f; val life = Life(actor, Random(seed)); life.width = 1080f; life.height = 2400f; life.spirit = spirit; actor.settle(500f, 1800f); return life to actor
    }
    private fun icon() = Icon(Bitmap.createBitmap(150, 170, Bitmap.Config.ARGB_8888).apply { Canvas(this).drawCircle(75f, 75f, 65f, android.graphics.Paint().apply { color = 0xFFEF4B4B.toInt() }) }, Bitmap.createBitmap(150, 170, Bitmap.Config.ARGB_8888).apply { eraseColor(0xFF8FA6D8.toInt()) }, android.graphics.RectF(200f, 1500f, 350f, 1670f))
    /** Runs until it's over and says how many seconds that took. */
    private fun run(life: Life, actor: Actor, most: Float = 90f, each: (Float) -> Unit = {}): Float { var t = 0f; while (life.playing && !life.away && t < most) { life.tick(0.033f); actor.tick(0.033f); t += 0.033f; each(t) }; return t }

    @Test fun everythingItDoesEndsAndStaysOnTheScreen() {
        for (spirit in Spirit.entries) for (act in Life.Act.entries) for (seed in 1..3) {
            val (life, actor) = life(spirit, seed); life.act(act, if (act == Life.Act.KICK) icon() else null); var most = 0
            val took = run(life, actor) { most = maxOf(most, life.props.size); assertTrue("$spirit $act at ${actor.x}, ${actor.y}", actor.x in -40f..1120f && actor.y in 300f..2450f) }
            assertTrue("$spirit $act took $took", took in 0.5f..45f); assertTrue("$spirit $act left things behind", life.props.isEmpty() && life.cell == -1 && life.line == null); assertTrue("$most things at once", most < 90)
        }
    }

    @Test fun comesInQuicklyAndLeavesQuickly() {
        for (spirit in Spirit.entries) for (seed in 1..4) for (night in listOf(false, true)) {
            val (life, actor) = life(spirit, seed); life.night = night; life.enter(540f, 1870f); assertTrue(life.arriving); val took = run(life, actor)
            assertTrue("$spirit came in after $took", took < if (night) 5f else 3.6f); assertFalse(life.arriving); assertTrue(life.seen); assertEquals(540f, actor.x, 170f); assertEquals(1870f, actor.y, 130f)
            life.exit(); val gone = run(life, actor); assertTrue("$spirit left after $gone", gone < 2.6f && life.away && !life.seen); assertTrue(life.props.isEmpty())
            // Called back: it isn't still marked as gone.
            life.stop(); assertFalse(life.away)
        }
    }

    @Test fun canBeDroppedAtAnyMoment() {
        for (act in Life.Act.entries) { val (life, actor) = life(Spirit.CLUMSY); life.act(act, icon()); repeat(70) { life.tick(0.033f); actor.tick(0.033f) }; life.stop(); assertTrue(life.props.isEmpty() && life.seen && life.through == null && life.tilt == 0f && !life.playing) }
    }

    @Test fun whatItDoesFitsTheMoment() {
        val (nerd, _) = life(Spirit.NERDY); val (wild, _) = life(Spirit.ADVENTUROUS); val noon = Life.Now(12, kicks = true)
        assertEquals(setOf(Life.Act.CHARGE), nerd.chances(Life.Now(12, music = true, low = true)).keys); assertFalse(Life.Act.CHARGE in nerd.chances(noon)); assertFalse(Life.Act.UMBRELLA in nerd.chances(noon)); assertTrue(Life.Act.UMBRELLA in nerd.chances(Life.Now(12, wet = true)))
        assertFalse(Life.Act.KICK in nerd.chances(Life.Now(12))); assertTrue(nerd.chances(noon).getValue(Life.Act.READ) > wild.chances(noon).getValue(Life.Act.READ)); assertTrue(wild.chances(noon).getValue(Life.Act.SKATE) > nerd.chances(noon).getValue(Life.Act.SKATE))
        assertTrue(Life.Act.TEDDY in nerd.chances(Life.Now(23))); assertFalse(Life.Act.STARGAZE in nerd.chances(noon)); assertTrue(nerd.chances(Life.Now(12, music = true)).let { it.getValue(Life.Act.DANCE) > it.values.sum() / 4 })
        var before: Life.Act? = null; repeat(200) { val next = wild.choose(noon); assertNotEquals(before, next); before = next }
    }

    @Test fun slidesWithThePage() {
        for (spirit in Spirit.entries) for (way in listOf(-1f, 1f)) { val (life, actor) = life(spirit); life.slide(way); val took = run(life, actor); assertTrue(took < 3f); assertTrue("$spirit $way", (actor.x - 500f) * way > 100f); assertEquals(1800f, actor.y, 2f) }
        assertEquals(-1f, YorkService.slide(40, 0, -1, -1), 0f); assertEquals(1f, YorkService.slide(-40, 0, -1, -1), 0f); assertEquals(-1f, YorkService.slide(-1, 1080, -1, 0), 0f); assertEquals(1f, YorkService.slide(0, 0, 1, 2), 0f); assertEquals(0f, YorkService.slide(0, 0, 1, -1), 0f); assertEquals(0f, YorkService.slide(-1, 0, -1, 3), 0f)
    }

    @Test fun onlyLiftsAnIconItCanLiftCleanly() {
        val w = 140; val h = 150; val plain = IntArray(w * h) { 0xFF shl 24 or (60 + it % w / 4 shl 16) or (90 + it / w / 4 shl 8) or 200 }; assertNull(Icons.cut(plain, w, h))
        val whole = plain.copyOf(); for (y in 0 until h) for (x in 0 until w) if ((x - 70) * (x - 70) + (y - 65) * (y - 65) < 50 * 50) whole[y * w + x] = 0xFFEE4433.toInt()
        val (icon, cover) = Icons.cut(whole, w, h)!!; assertEquals(255, icon[65 * w + 70] ushr 24); assertEquals(0, icon[5 * w + 5] ushr 24)
        for (c in listOf(0, 8, 16)) assertEquals((plain[65 * w + 70] shr c and 255).toFloat(), (cover[65 * w + 70] shr c and 255).toFloat(), 6f)
        val dice = Random(2); assertNull("a busy wallpaper", Icons.cut(IntArray(w * h) { 0xFF shl 24 or dice.nextInt(0xFFFFFF) }, w, h))
    }

    /** Also saves a film strip of each, so they can be checked by eye. */
    @Test fun drawsWhatItDoes() {
        val end = System.currentTimeMillis() + 20_000; while ((Sprites.acts(Look()) == null || Sprites.props() == null) && System.currentTimeMillis() < end) { Thread.sleep(20); shadowOf(android.os.Looper.getMainLooper()).idle() }
        val book = Sprites.acts(Look())!!; assertEquals(2400, book.width); assertEquals(2800, book.height); assertEquals(2400, Sprites.props()!!.width); assertEquals(2100, Sprites.props()!!.height)
        val figure = Figure(Look())
        fun strip(name: String, rows: List<Pair<String, (Life, Actor) -> Unit>>, spirit: (Int) -> Spirit) {
            val wide = 270; val high = 300; val sheet = Bitmap.createBitmap(wide * 8, high * rows.size, Bitmap.Config.ARGB_8888); val canvas = Canvas(sheet); canvas.drawColor(0xFF8FA6D8.toInt()); val ink = android.graphics.Paint().apply { textSize = 22f; color = -1 }
            rows.forEachIndexed { row, (label, start) ->
                val (count, a) = life(spirit(row)); start(count, a); val total = run(count, a); val (life, actor) = life(spirit(row)); start(life, actor); var at = 0
                run(life, actor) { t -> if (at < 8 && t >= total * (at + 0.5f) / 8) { canvas.save(); canvas.clipRect(at * wide, row * high, (at + 1) * wide, (row + 1) * high); canvas.translate(at * wide.toFloat(), row * high.toFloat()); canvas.scale(0.32f, 0.32f); canvas.translate(wide / 0.64f - actor.x.coerceIn(300f, 780f), high * 0.78f / 0.32f - actor.y.coerceIn(1200f, 2000f)); life.draw(canvas, figure); canvas.restore(); at++ } }
                canvas.drawText(label, 8f, row * high + 26f, ink)
            }
            File("build/$name.png").outputStream().use { sheet.compress(Bitmap.CompressFormat.PNG, 100, it) }
        }
        val acts = Life.Act.entries.map { act -> act.name to { life: Life, _: Actor -> life.act(act, if (act == Life.Act.KICK) icon() else null) } }
        acts.chunked(7).forEachIndexed { i, some -> strip("life-$i", some) { Spirit.CHEERFUL } }
        val all = Spirit.entries
        strip("life-enter", all.map { it.name to { life: Life, _: Actor -> life.enter(540f, 1800f) } }) { all[it] }; strip("life-exit", all.map { it.name to { life: Life, _: Actor -> life.exit() } }) { all[it] }; strip("life-slide", all.map { it.name to { life: Life, _: Actor -> life.slide(1f) } }) { all[it] }
    }

    @Test fun goesWhenAskedAndOnlyThen() {
        for (said in listOf("Leave the screen", "leave my screen please", "Can you get off my screen", "go away", "Please go away for now", "get out of the way", "leave", "hide", "Get off of the screen")) assertEquals(said, true, Errand.find(said))
        for (said in listOf("Come back", "you can come back now", "come out", "show yourself")) assertEquals(said, false, Errand.find(said))
        for (said in listOf("when should I leave", "leave a message for Sam", "hide my photos", "remind me to leave at 5", "go to the home screen", "leave the group chat", "come back to that later", "what are you thinking about", "turn off the screen", "leave for work")) assertNull(said, Errand.find(said))
    }

    @Test fun staysWhereItIsPutDown() {
        for (spirit in Spirit.entries) {
            val (life, actor) = life(spirit); life.act(Life.Act.CAMPFIRE); repeat(40) { life.tick(0.033f); actor.tick(0.033f) }
            life.lift(); assertTrue(life.held && life.props.isEmpty()); for (i in 1..30) { life.carry(500f + i * 10, 1800f - i * 20); life.tick(0.033f); actor.tick(0.033f) }
            assertEquals(800f, actor.x, 1f); assertEquals(1200f, actor.y, 1f); life.carry(-900f, 9_000f); assertTrue(actor.x > 0 && actor.y < 2400f); life.carry(800f, 1200f)
            life.land(); run(life, actor); assertEquals(0f, life.tilt, 0f)
            assertTrue(life.chances(Life.Now(12, kicks = true)).keys.none { it in setOf(Life.Act.STROLL, Life.Act.KICK, Life.Act.SKATE, Life.Act.BUTTERFLY) })
            for (act in listOf(Life.Act.CAMPFIRE, Life.Act.DANCE, Life.Act.FISH, Life.Act.INSPECT)) { life.act(act); run(life, actor); assertEquals("$act", 800f, actor.x, 60f); assertEquals("$act", 1200f, actor.y, 60f) }
            life.slide(1f); run(life, actor); assertEquals(800f, actor.x, 60f); life.enter(540f, 1800f); assertNull(life.spot)
        }
    }

    @Test fun canBeTouchedOnlyWhereItIs() { val at = Buddy.spot(500f, 1800f, 160f); assertTrue(at.contains(500, 1700)); assertFalse(at.contains(700, 1700)); assertFalse(at.contains(500, 1400)); assertTrue(at.width() < 220 && at.height() < 350) }

    @Test fun knowsWhatItDid() {
        val (life, actor) = life(Spirit.CHEERFUL); val told = ArrayList<String>(); life.tell = { told += it }; val icon = icon().let { Icon(it.picture, it.cover, it.place, "Spotify") }
        life.act(Life.Act.KICK, icon); run(life, actor); assertEquals(1, told.size); assertTrue(told[0], "kicked the Spotify icon" in told[0]); life.act(Life.Act.STROLL); run(life, actor); assertEquals(1, told.size)
    }

    /** It says hello once, when it's called, however often it taps or listens during the job. */
    @Test fun greetsOnceAndStaysForTheWholeJob() {
        val buddy = Buddy(Robolectric.buildService(YorkService::class.java).get()); Store.resume(); Store.buddy = true; Store.alive = true; Store.buddyInApps = true
        buddy.atHome(true); buddy.update(listening = true, busy = false, waiting = false); assertNotNull(buddy.saying); buddy.update(listening = true, busy = false, waiting = false); assertNotNull(buddy.saying)
        buddy.update(listening = false, busy = false, waiting = false, answering = true); assertNull(buddy.saying); buddy.atHome(false)
        repeat(12) { for (busy in listOf(true, false)) { buddy.update(listening = false, busy = busy, waiting = false, answering = true); assertNull(buddy.saying); assertTrue(buddy.staying); shadowOf(android.os.Looper.getMainLooper()).idleFor(java.time.Duration.ofSeconds(8)); assertTrue("left during the job", buddy.staying) } }
        // Steps from the agent, with thinking in between.
        buddy.update(listening = false, busy = false, waiting = false); repeat(4) { for (busy in listOf(true, false)) { buddy.update(listening = false, busy = busy, waiting = false); shadowOf(android.os.Looper.getMainLooper()).idleFor(java.time.Duration.ofSeconds(10)); assertTrue("left between steps", buddy.staying) } }
        buddy.update(listening = true, busy = true, waiting = false, answering = true); assertNull("greeted during the job", buddy.saying); buddy.remove(); Store.buddyInApps = false
    }

    @Test fun aSwipeDoesNotCutASceneShort() {
        val (life, actor) = life(Spirit.CHEERFUL); life.act(Life.Act.READ); repeat(150) { life.tick(0.033f); actor.tick(0.033f) }; life.sway(1f); var most = 0f
        repeat(20) { life.tick(0.033f); actor.tick(0.033f); most = maxOf(most, kotlin.math.abs(life.leaning)) }; assertEquals("READ", life.name); assertTrue(most in 4f..14f); repeat(40) { life.tick(0.033f); actor.tick(0.033f) }; assertEquals(0f, life.leaning, 0f); assertEquals("READ", life.name)
    }

    @Test fun noticesAnotherPage() {
        val pages = Pages(); val one = (1..12).toSet(); val two = (21..30).toSet(); val three = setOf(41, 42, 43)
        assertEquals(0f, pages.turned(one), 0f); assertEquals(-1f, pages.turned(two), 0f); assertEquals(-1f, pages.turned(three), 0f); assertEquals(0f, pages.turned(three), 0f)
        assertEquals("an app was added", 1f, pages.turned(two + 99), 0f); assertEquals(1f, pages.turned(one), 0f); assertEquals("never seen, further left", 1f, pages.turned((60..70).toSet()), 0f); assertEquals(-1f, pages.turned(one), 0f)
        for (few in listOf(emptySet(), setOf(5), setOf(7, 8))) assertEquals("a clock that ticks is no swipe", 0f, pages.turned(few), 0f)
    }

    /** In the background it's never seen, whatever happens, until it's asked for. */
    @Test fun worksInTheBackgroundUntilAskedFor() {
        for (said in listOf("run in the background", "Please run in the background", "work in the background for now", "go into the background", "background mode")) assertTrue(said, Errand.background(said))
        for (said in listOf("play music in the background", "change my background", "what's in the background of this photo", "run in the park")) { assertFalse(said, Errand.background(said)); assertNull(said, Errand.find(said)) }
        for (said in listOf("Where are you?", "where did you go", "show yourself", "come back")) assertEquals(said, false, Errand.find(said)); assertNull(Errand.find("where are you taking me to dinner"))
        val service = Robolectric.buildService(YorkService::class.java).get(); var buddy = Buddy(service); Store.resume(); Store.buddy = true; Store.alive = true
        val windows = { (shadowOf(service.getSystemService(android.view.WindowManager::class.java)) as org.robolectric.shadows.ShadowWindowManagerImpl).views }; val before = windows().size
        try {
            buddy.atHome(true); assertEquals(before + 2, windows().size); buddy.errand(true, background = true); shadowOf(android.os.Looper.getMainLooper()).idleFor(java.time.Duration.ofSeconds(10)); buddy.remove()
            for (again in 0..1) {
                for ((listening, busy) in listOf(true to false, false to true, false to false)) { buddy.update(listening, busy, waiting = false); buddy.atHome(false); buddy.atHome(true); assertEquals("showed itself", before, windows().size) }
                buddy.update(false, false, waiting = true); assertEquals("a question", before, windows().size); buddy.update(false, false, false)
                // The phone or the app starting again changes nothing.
                buddy = Buddy(service)
            }
            buddy.atHome(true); assertEquals(before, windows().size); buddy.errand(false); assertEquals(before + 2, windows().size); assertFalse(Store.background); buddy.remove()
            // Asked for in another app, it shows itself there too.
            buddy.atHome(false); buddy.errand(true, background = true); buddy.errand(false); assertTrue(buddy.staying); assertEquals(before + 2, windows().size); buddy.remove()
        } finally { Store.background = false; buddy.remove() }
    }

    /** Sent off, it stays away until it's called or asked back, and it never leaves anything on the screen that takes touches. */
    @Test fun staysAwayOnceSentOff() {
        val service = Robolectric.buildService(YorkService::class.java).get(); val buddy = Buddy(service); Store.resume(); Store.buddy = true; Store.alive = true
        val windows = { (shadowOf(service.getSystemService(android.view.WindowManager::class.java)) as org.robolectric.shadows.ShadowWindowManagerImpl).views }
        val before = windows().size; buddy.atHome(true); assertEquals("the character and the part that can be touched", before + 2, windows().size); assertTrue(buddy.settled)
        val (all, part) = windows().takeLast(2).map { it.layoutParams as android.view.WindowManager.LayoutParams }; val untouchable = android.view.WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
        assertTrue(all.flags and untouchable != 0); assertTrue(part.flags and untouchable == 0 && part.width <= 1); assertEquals(android.view.View.GONE, windows().last().visibility)
        val grip = windows().last(); for ((what, x) in listOf(0 to 500f, 2 to 560f, 2 to 640f, 1 to 640f)) assertTrue(grip.dispatchTouchEvent(android.view.MotionEvent.obtain(0, 0, what, x, 900f, 0)))
        assertTrue("was picked up and moved" in buddy.lately().first())
        buddy.errand(true); assertEquals(before, windows().size); assertFalse(buddy.settled)
        buddy.update(listening = false, busy = false, waiting = false); buddy.atHome(false); buddy.atHome(true); assertEquals("came back by itself", before, windows().size)
        buddy.update(listening = true, busy = false, waiting = false); assertEquals("called", before + 2, windows().size)
        // The answer takes a while, and it waits for it.
        buddy.atHome(false); buddy.update(listening = false, busy = false, waiting = false, answering = true); shadowOf(android.os.Looper.getMainLooper()).idleFor(java.time.Duration.ofSeconds(20)); assertEquals("left before the answer", before + 2, windows().size)
        // Opening an app and coming back doesn't send it off and in again, and doesn't end the scene.
        buddy.update(listening = false, busy = false, waiting = false); buddy.errand(false); buddy.atHome(true); val same = windows().takeLast(2).first(); repeat(5) { buddy.atHome(false); assertEquals(android.view.View.INVISIBLE, same.visibility); buddy.atHome(true); assertEquals(android.view.View.VISIBLE, same.visibility); assertTrue(same in windows()) }
        buddy.atHome(false); shadowOf(android.os.Looper.getMainLooper()).idleFor(java.time.Duration.ofMinutes(6)); assertEquals("put away for good after a while", before, windows().size); buddy.atHome(true); buddy.atHome(false); buddy.update(listening = true, busy = false, waiting = false)
        buddy.errand(true); assertEquals(before, windows().size); buddy.atHome(true); buddy.errand(false); assertEquals(before + 2, windows().size); buddy.remove(); assertEquals(before, windows().size)
    }

    @Test fun livingThereIsOffUntilTurnedOn() { assertFalse(Store.alive); assertEquals(Spirit.CHEERFUL, Store.spirit); for (spirit in Spirit.entries) for (night in listOf(true, false)) assertTrue(Life.hello(spirit, night).isNotBlank()) }

    // ---- The first opening

    @Test fun asksOncePerVersionAndOnlyForWhatIsMissing() {
        val app = RuntimeEnvironment.getApplication(); assertTrue(Welcome.due(app)); shadowOf(app).grantPermissions(Manifest.permission.RECORD_AUDIO, Manifest.permission.READ_CONTACTS)
        val made = Robolectric.buildActivity(WelcomeActivity::class.java).setup(); assertFalse("asked again for the same version", Welcome.due(app)); val page = made.get()
        fun buttons(view: android.view.View): List<android.widget.TextView> = if (view is android.view.ViewGroup) (0 until view.childCount).flatMap { buttons(view.getChildAt(it)) } else listOfNotNull((view as? android.widget.TextView)?.takeIf { it.text.toString() == "Continue" })
        buttons(page.window.decorView).single().performClick(); val asked = shadowOf(page).lastRequestedPermission; assertEquals(1, asked.requestCode)
        assertFalse(Manifest.permission.RECORD_AUDIO in asked.requestedPermissions); assertTrue(Manifest.permission.READ_SMS in asked.requestedPermissions); assertFalse(Manifest.permission.ACCESS_BACKGROUND_LOCATION in asked.requestedPermissions)
        // Each answer leads to the next thing, up to Android's own screens and back.
        shadowOf(app).grantPermissions(*Welcome.basics.toTypedArray()); page.onRequestPermissionsResult(1, asked.requestedPermissions, IntArray(asked.requestedPermissions.size)); val opened = ArrayList<String?>()
        fun allow() { (org.robolectric.shadows.ShadowDialog.getLatestDialog() as android.app.AlertDialog).getButton(android.app.AlertDialog.BUTTON_POSITIVE).performClick(); shadowOf(android.os.Looper.getMainLooper()).idle() }
        repeat(4) { shadowOf(page).nextStartedActivity?.takeIf { it.action != "android.content.pm.action.REQUEST_PERMISSIONS" }?.let { opened += it.action; made.pause().resume(); shadowOf(android.os.Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(600)) } }
        assertEquals(listOf(android.provider.Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, android.provider.Settings.ACTION_ACCESSIBILITY_SETTINGS, android.provider.Settings.ACTION_NOTIFICATION_LISTENER_DETAIL_SETTINGS), opened)
        // The app's own question about reading Settings, off until the owner says yes.
        assertFalse(Store.knowsNumber); allow(); assertTrue(Store.knowsNumber); assertFalse(Store.readsSettings); allow(); assertTrue(Store.readsSettings)
        assertTrue(Manifest.permission.READ_PHONE_NUMBERS in asked.requestedPermissions)
        assertEquals(listOf(Manifest.permission.ACCESS_BACKGROUND_LOCATION), shadowOf(page).lastRequestedPermission.requestedPermissions.toList())
    }
}
