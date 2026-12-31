package app.york

import android.graphics.Bitmap
import android.graphics.Canvas
import java.io.File
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w412dp-h900dp-xhdpi")
class TrialTest {
    @Before fun start() { Store.start(RuntimeEnvironment.getApplication()); Store.direct = false }

    @Test fun thirtyDifferentRequestsThatAreSafe() {
        assertEquals(30, Trial.asks.size); assertEquals(30, Trial.asks.map { it.id }.toSet().size)
        Trial.asks.forEach { assertFalse(it.text, Regex("^(?:text|send|buy|order|delete|post|call|book)\\b", RegexOption.IGNORE_CASE).containsMatchIn(it.text)) }
    }

    /** What the phone answers itself never waits for a model, whichever one is used. */
    @Test fun routing() {
        val by = Trial.asks.associateBy { it.id }; fun said(id: String) = by.getValue(id).text
        assertEquals(Handy.Do.Battery, Handy.find(said("battery"))); assertTrue(Handy.find(said("missed")) is Handy.Do.Missed)
        assertEquals(Quick.What.CALENDAR, Quick.find(said("calendar"))?.what); assertEquals(Quick.What.RUNDOWN, Quick.find(said("rundown"))?.what); assertEquals(Quick.What.WEATHER, Quick.find(said("weather"))?.what)
        assertTrue(Rules.understand(said("song")) is Spoken.Play); assertTrue(Rules.understand(said("next")) is Spoken.Music); assertEquals(false, Explain.find(said("screen")))
        for (id in listOf("clock", "news", "score", "hours", "price", "recipe", "movies", "open", "maps", "cart", "mail", "idea", "write", "math", "explain", "unsure", "compare", "plan", "steps", "trip")) {
            val ask = said(id); assertTrue(ask, Rules.understand(ask) is Spoken.Ask); assertNull(ask, Quick.find(ask)); assertNull(ask, Handy.find(ask)); assertNull(ask, Memory.command(ask)); assertNull(ask, Games.find(ask, null, 1)); assertNull(ask, Explain.find(ask))
            assertNull(ask, Timing.parse(ask, java.time.ZonedDateTime.now())); assertNull(ask, Events.parse(ask))
        }
    }

    @Test fun resultsStayApart() {
        Store.trials = """{"The agent on your VPS":{"battery":{"s":0.4,"w":true},"news":{"s":12.0,"w":false,"c":0.004}},"OpenRouter, x":{"news":{"s":6.0,"c":0.02}}}"""
        assertEquals("2 of 30 run, 1 of 2 marked worked, usually 12 s, 0.40¢ for 1.", Trial.summary(Trial.results().values))
        assertEquals("1 of 30 run, usually 6.0 s, $0.02 for 1.", Trial.summary(Trial.results("OpenRouter, x").values))
        Trial.mark("news", true); assertEquals(true, Trial.results()["news"]?.worked); assertNull(Trial.results("OpenRouter, x")["news"]?.worked)
        shoot(Robolectric.buildActivity(TrialActivity::class.java).setup().get(), "trial", 0)
        for ((name, at) in listOf("a" to 1_250, "b" to 2_750, "c" to 4_250)) shoot(Robolectric.buildActivity(SettingsActivity::class.java).setup().get(), "settings-$name", at)
    }

    private fun shoot(screen: android.app.Activity, name: String, at: Int) {
        org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idleFor(1, java.util.concurrent.TimeUnit.SECONDS)
        val view = screen.window.decorView; (Fixtures.find(view) { it is android.widget.ScrollView } as android.widget.ScrollView).scrollTo(0, at)
        val picture = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888); view.draw(Canvas(picture)); File("build/screens").mkdirs()
        File("build/screens/$name.png").outputStream().use { picture.compress(Bitmap.CompressFormat.PNG, 90, it) }
    }
}
