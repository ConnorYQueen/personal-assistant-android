package app.york

import android.app.Activity
import android.content.ClipData
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.net.Uri
import android.util.Base64
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.ImageView
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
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
class PhotosTest {
    private val app get() = RuntimeEnvironment.getApplication()
    private lateinit var service: YorkService

    @Before fun start() {
        Store.resume(); Store.direct = false; Chat.lines.clear(); Photos.take(); Photos.showing = false;
        service = Robolectric.buildService(YorkService::class.java).get()
        YorkService::class.java.getDeclaredMethod("onServiceConnected").apply { isAccessible = true }.invoke(service)
        // Starting up says it isn't paired, so it only counts as connected after that.
        shadowOf(app.mainLooper).idle(); Status.link = "Connected"; Status.agent = true
    }
    @After fun end() { Chat.abandon(); Photos.take(); Photos.showing = false; service.onDestroy(); Store.resume() }

    private fun uri(name: String, wide: Int = 3_000, high: Int = 1_500, clear: Boolean = false): Uri {
        val bytes = ByteArrayOutputStream().also { out -> Bitmap.createBitmap(wide, high, Bitmap.Config.ARGB_8888).apply { eraseColor(if (clear) Color.TRANSPARENT else Color.RED) }.compress(Bitmap.CompressFormat.PNG, 100, out) }.toByteArray()
        return Uri.parse("content://photos/$name").also { shadowOf(app.contentResolver).registerInputStreamSupplier(it) { ByteArrayInputStream(bytes) } }
    }
    private fun choose(vararg uris: Uri) {
        val clip = ClipData.newRawUri("", uris[0]).apply { uris.drop(1).forEach { addItem(ClipData.Item(it)) } }
        Photos.chosen(app, Activity.RESULT_OK, Intent().apply { clipData = clip }); val end = System.nanoTime() + 10_000_000_000
        while (Photos.opening > 0) { shadowOf(app.mainLooper).idle(); if (System.nanoTime() > end) fail("still opening"); Thread.sleep(10) }
    }
    private fun all(view: View): List<View> = listOf(view) + if (view is ViewGroup) (0 until view.childCount).flatMap { all(view.getChildAt(it)) } else emptyList()
    private fun says(screen: Activity, what: String) = all(screen.window.decorView).filter { it.contentDescription?.toString()?.startsWith(what) == true }

    @Test fun aPhotoIsMadeSmallerAndKeepsNothingSeeThrough() {
        choose(uri("a"), uri("b", 100, 50, clear = true)); assertEquals(2, Photos.picked.size)
        val (big, clear) = Photos.picked.map { Base64.decode(it.jpeg, Base64.DEFAULT) }.map { BitmapFactory.decodeByteArray(it, 0, it.size) }
        assertEquals(1_568 to 784, big.width to big.height); assertEquals(100, clear.width); assertTrue(Color.red(clear.getPixel(50, 25)) > 250)
        assertTrue(Photos.picked.all { it.jpeg.startsWith("/9j/") })
    }

    @Test fun onlySoManyAndOnlyWhatThePickerGave() {
        choose(*(1..6).map { uri("n$it", 20, 20) }.toTypedArray()); assertEquals(Photos.MOST, Photos.picked.size); assertTrue("up to 4" in Chat.lines.last().text)
        Photos.take(); choose(Uri.parse("file:///data/data/app.york/shared_prefs/york.xml")); assertTrue(Photos.picked.isEmpty()); assertTrue("couldn't open" in Chat.lines.last().text)
        Photos.chosen(app, Activity.RESULT_CANCELED, null); assertEquals(0, Photos.opening)
    }

    @Test fun thePickerOpensAndThePhotoGoesWithTheQuestion() {
        val main = Robolectric.buildActivity(MainActivity::class.java).setup().get()
        says(main, "Add photos").single().performClick(); assertEquals("android.provider.action.PICK_IMAGES", shadowOf(main).nextStartedActivityForResult.intent.action)
        choose(uri("a"), uri("b")); shadowOf(app.mainLooper).idle(); assertEquals(2, says(main, "Attached photo").size)
        says(main, "Attached photo").first().performClick(); shadowOf(app.mainLooper).idle(); assertEquals(1, Photos.picked.size)
        // With nothing typed, it asks the obvious question.
        says(main, "Send to").single().performClick(); shadowOf(app.mainLooper).idle()
        assertTrue(Photos.picked.isEmpty()); val mine = Chat.lines.first { it.fromYou }; assertEquals("What's in this photo?", mine.text); assertEquals(1, mine.photos.size)
        assertTrue(says(main, "Attached photo").isEmpty()); assertEquals(1, says(main, "Photo you sent").filterIsInstance<ImageView>().size)
    }

    @Test fun wordsThatMeanSomethingElseAreAboutThePhoto() {
        Photos.showing = true
        listOf("let's play chess", "what time is it", "remind me tomorrow at 9 to buy this", "remember this").forEach { asked ->
            choose(uri("p", 20, 20)); Chat.handle(app, asked); assertTrue(asked, Photos.picked.isEmpty()); assertEquals(asked, 1, Chat.lines.last { it.fromYou }.photos.size); Chat.abandon()
        }
    }

    @Test fun photosWaitUntilTheyCanBeSent() {
        choose(uri("p", 20, 20)); Chat.handle(app, "what is this"); assertEquals("the chat isn't on screen", 1, Photos.picked.size)
        Photos.showing = true; Chat.handle(app, "skip this song"); assertEquals(1, Photos.picked.size)
        Status.agent = false; Chat.handle(app, "what is this"); assertEquals(1, Photos.picked.size); assertTrue("model that can see" in Chat.lines.last().text)
        Status.agent = true; Status.link = "Disconnected"; Chat.handle(app, "what is this"); assertEquals(1, Photos.picked.size); assertTrue("not connected" in Chat.lines.last().text)
        Status.link = "Connected"; Store.stop(); Chat.handle(app, "what is this"); assertEquals(1, Photos.picked.size)
    }

    @Test fun aQuestionWaitsForAPhotoThatIsStillOpening() {
        Photos.showing = true; val gate = java.util.concurrent.CountDownLatch(1); val good = uri("slow", 20, 20)
        val slow = Uri.parse("content://photos/gate"); shadowOf(app.contentResolver).registerInputStreamSupplier(slow) { gate.await(); app.contentResolver.openInputStream(good)!! }
        val pick = { Photos.chosen(app, Activity.RESULT_OK, Intent().apply { data = slow }) }
        pick(); Chat.handle(app, "what is this", aloud = true); assertTrue(Chat.lines.single().photos.isEmpty())
        // One that never opens is given up on, and the question isn't sent without it.
        shadowOf(app.mainLooper).idleFor(java.time.Duration.ofMillis(Photos.WAIT_MS + 1)); assertEquals(0, Photos.opening); assertTrue(Chat.lines.any { "couldn't open" in it.text }); assertTrue(Chat.lines.first().photos.isEmpty())
        Chat.lines.clear(); pick(); Chat.handle(app, "what is this"); gate.countDown()
        val end = System.nanoTime() + 5_000_000_000; while (Chat.lines.first().photos.isEmpty()) { shadowOf(app.mainLooper).idle(); if (System.nanoTime() > end) fail("never sent"); Thread.sleep(10) }
        assertTrue(Photos.picked.isEmpty())
    }

    @Test fun aLockedPhoneSendsNoPhoto() {
        choose(uri("p", 20, 20)); Photos.showing = true
        shadowOf(app.getSystemService(android.app.KeyguardManager::class.java)).setIsDeviceLocked(true)
        Chat.handle(app, "what is this", aloud = true); assertEquals(1, Photos.picked.size); assertEquals(Lookup.LOCKED, Chat.lines.last().text)
    }
}
