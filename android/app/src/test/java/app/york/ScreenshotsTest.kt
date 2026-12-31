package app.york

import android.app.Activity
import android.app.Application
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.pm.ApplicationInfo
import android.content.pm.ResolveInfo
import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import java.io.File
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

object Fixtures {
    val names = listOf("Spotify" to Rules.SPOTIFY) + listOf("Calendar", "Camera", "Chrome", "Clock", "Discord", "Gmail", "Instagram", "Maps", "Messages", "Photos", "Uber", "WhatsApp", "YouTube").map { it to "com.example.${it.lowercase()}" }

    fun installApps(app: Application) = (names + ("Settings" to "com.android.settings")).forEach { (name, id) ->
        val about = ApplicationInfo().apply { packageName = id; nonLocalizedLabel = name }
        val opens = ActivityInfo().apply { packageName = id; this.name = "$id.Main"; nonLocalizedLabel = name; applicationInfo = about }
        @Suppress("DEPRECATION")
        shadowOf(app.packageManager).addResolveInfoForIntent(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), ResolveInfo().apply { activityInfo = opens; nonLocalizedLabel = name })
    }

    fun find(view: View, test: (View) -> Boolean): View? = if (test(view)) view else (view as? ViewGroup)?.let { group -> (0 until group.childCount).firstNotNullOfOrNull { find(group.getChildAt(it), test) } }

    fun apps(): AppsActivity {
        val screen = Robolectric.buildActivity(AppsActivity::class.java).setup().get()
        val list = screen.findViewById<android.widget.ListView>(android.R.id.list)
        val end = System.currentTimeMillis() + 5_000
        while (list.adapter.count == 0 && System.currentTimeMillis() < end) { Thread.sleep(20); shadowOf(Looper.getMainLooper()).idle() }
        return screen
    }
}

/** Draws each screen to build/screens so the design can be checked without a phone. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w412dp-h900dp-xhdpi")
class ScreenshotsTest {
    private val app get() = RuntimeEnvironment.getApplication()

    private fun shoot(activity: Activity, name: String) {
        shadowOf(Looper.getMainLooper()).idleFor(1_200, TimeUnit.MILLISECONDS)
        val view = activity.window.decorView
        val picture = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
        view.draw(Canvas(picture))
        File("build/screens").apply { mkdirs() }.resolve("$name.png").outputStream().use { picture.compress(Bitmap.CompressFormat.PNG, 90, it) }
    }

    private fun every(mode: String) {
        Store.resume(); Chat.lines.clear(); Fixtures.installApps(app); Store.apps = setOf(Rules.SPOTIFY, "com.example.maps", "com.example.chrome"); Store.trusted = setOf(Rules.SPOTIFY, "com.example.maps")
        shoot(Robolectric.buildActivity(MainActivity::class.java).setup().get(), "$mode-home")
        Chat.add(true, "Play Redbone by Childish Gambino"); Chat.add(false, "Playback started."); Chat.add(true, "Text Sam saying I'm running about ten minutes late"); Chat.add(false, "Sent.")
        shoot(Robolectric.buildActivity(MainActivity::class.java).setup().get(), "$mode-chat")
        fun sample(color: Int) = Photos.of(Bitmap.createBitmap(1_200, 900, Bitmap.Config.ARGB_8888).apply { eraseColor(color) })
        Chat.add(true, "Which one is bigger?").photos = listOf(sample(0xFF7A9E7E.toInt()).small, sample(0xFFC98B6B.toInt()).small); Chat.add(false, "The one on the left."); Chat.add(true, "What's in this photo?").photos = listOf(sample(0xFF6B8CC9.toInt()).small)
        Photos::class.java.getDeclaredField("picked").apply { isAccessible = true }.set(null, listOf(sample(0xFFB0A8C9.toInt()), sample(0xFFD9C27A.toInt())))
        shoot(Robolectric.buildActivity(MainActivity::class.java).setup().get(), "$mode-photos"); Photos.take()
        shoot(Robolectric.buildActivity(SettingsActivity::class.java).setup().get(), "$mode-settings")
        for (tab in listOf("Voice", "Look", "Apps", "Alerts", "Privacy")) shoot(Robolectric.buildActivity(SettingsActivity::class.java).setup().get().also { screen -> Fixtures.find(screen.window.decorView) { it is android.widget.TextView && it.text.toString() == tab && it.hasOnClickListeners() }!!.performClick() }, "$mode-settings-$tab")
        val secret = javax.crypto.KeyGenerator.getInstance("AES").generateKey(); Vault.source = { secret }
        Store.direct = true; Store.modelKey = "sk-ant-test-not-a-real-key-000"
        Store.provider = Provider.OPENROUTER; Store.saveKey(Provider.OPENROUTER, "sk-or-test-not-a-real-key"); Store.quickModel = "openrouter/auto"
        Robolectric.buildActivity(SettingsActivity::class.java).setup().get().let { screen -> (Fixtures.find(screen.window.decorView) { it is android.widget.ScrollView } as android.widget.ScrollView).let { it.scrollTo(0, 1_150) }; shoot(screen, "$mode-direct") }
        Store.provider = Provider.ANTHROPIC; Store.direct = false; Store.modelKey = null
        val at = java.time.LocalTime.of(8, 0)
        Tasks.save(app, Timed(0, "Play Redbone by Childish Gambino", at, Timing.WEEKDAYS, null, true, "Playback started.")); Tasks.save(app, Timed(0, "Remind me to call mom", at.plusHours(9), emptySet(), java.time.LocalDate.of(2030, 1, 5)))
        shoot(Robolectric.buildActivity(TasksActivity::class.java).setup().get(), "$mode-tasks")
        shoot(Fixtures.apps(), "$mode-apps")
        val asking = CompletableFuture.runAsync { runCatching { Approvals.ask(app, "Send this text to Sam Lee, +15551234567?", "I'm running about ten minutes late", "Send", Store.untilStopped(), 20) } }
        while (Approvals.pending == null) Thread.sleep(10)
        shoot(Robolectric.buildActivity(ApprovalActivity::class.java).setup().get(), "$mode-approval")
        Approvals.cancel(); asking.get(5, TimeUnit.SECONDS); Chat.lines.clear()
    }

    @Test fun light() = every("light")
    @Test @Config(sdk = [35], qualifiers = "w412dp-h900dp-night-xhdpi") fun dark() = every("dark")
}
