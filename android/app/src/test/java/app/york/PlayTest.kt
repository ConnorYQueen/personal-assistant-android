package app.york

import android.accessibilityservice.AccessibilityService
import android.media.AudioManager
import android.view.accessibility.AccessibilityNodeInfo
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.shadows.ShadowAccessibilityService

/** Stands in for the phone's screen. */
object Phone {
    @Volatile var front = ""
    /** What each app shows, built again on each look like a real one that redraws. */
    @Volatile var draw: () -> AccessibilityNodeInfo? = { null }
}

@Implements(AccessibilityService::class)
class ShadowScreen : ShadowAccessibilityService() {
    @Implementation fun getRootInActiveWindow(): AccessibilityNodeInfo? = Phone.draw()
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], shadows = [ShadowScreen::class])
class PlayTest {
    private val app get() = RuntimeEnvironment.getApplication()
    private lateinit var service: YorkService
    private lateinit var actions: Actions
    private var taps = 0
    /** True if Spotify throws its rows away as soon as they are read, as it does behind the approval screen. */
    private var stale = false
    private var needed = 1
    private var extra = ""

    private fun node(text: String?, clickable: Boolean = false) = AccessibilityNodeInfo.obtain().apply {
        packageName = Phone.front; isVisibleToUser = true; isEnabled = true; this.text = text; isClickable = clickable
        shadowOf(this).setRefreshReturnValue(!stale)
    }

    @Before fun start() {
        Store.resume(); Store.apps = setOf(Rules.SPOTIFY); Store.trusted = setOf(Rules.SPOTIFY); taps = 0; needed = 1; extra = ""; stale = false
        service = Robolectric.buildService(YorkService::class.java).get(); actions = Actions(service)
        shadowOf(app.getSystemService(AudioManager::class.java)).setIsMusicActive(false)
        Phone.front = Rules.SPOTIFY
        Phone.draw = {
            val root = node(null)
            if (Phone.front == Rules.SPOTIFY) {
                val row = node("Redbone · Song • Childish Gambino$extra", true)
                shadowOf(row).setOnPerformActionListener { action, _ -> if (action == AccessibilityNodeInfo.ACTION_CLICK) { taps += 1; if (taps >= needed) shadowOf(app.getSystemService(AudioManager::class.java)).setIsMusicActive(true) }; true }
                shadowOf(root).addChild(row)
            }
            root
        }
    }

    /** Nothing it does on a settings page may change anything: every action on every item is written down. */
    @Test fun readsSettingsWithoutChangingThem() {
        val name = "com.android.settings"; val did = ArrayList<String>(); var page = 0; var picker = false
        fun item(text: String?, kind: String, clickable: Boolean = false, scrolls: Boolean = false, on: Boolean? = null, vararg inside: AccessibilityNodeInfo) = node(text, clickable).apply {
            className = kind; isScrollable = scrolls; if (on != null) { isCheckable = true; isChecked = on }
            shadowOf(this).setOnPerformActionListener { action, _ -> did += "$kind $action"; if (kind.endsWith("RecyclerView") && page == 0) { page = 1; true } else false }
            for (child in inside) shadowOf(this).addChild(child)
        }
        fun row(text: String, on: Boolean) = item(null, "android.widget.LinearLayout", true, inside = arrayOf(item(text, "android.widget.TextView"), item(null, "android.widget.Switch", on = on)))
        Phone.draw = { item(null, "android.widget.FrameLayout", inside = arrayOf(item("Level", "android.widget.SeekBar", scrolls = true), item("Hour", "android.widget.NumberPicker", scrolls = true)) + if (picker) emptyArray() else arrayOf(
            item(null, "androidx.recyclerview.widget.RecyclerView", scrolls = true, inside = if (page == 0) arrayOf(row("Dark theme", true), row("Adaptive brightness", true), row("Auto-rotate", false)) else arrayOf(row("Auto-rotate", false), row("Screen saver", true))))) }
        shadowOf(app.packageManager).run {
            val filter = android.content.IntentFilter(android.provider.Settings.ACTION_DISPLAY_SETTINGS).apply { addCategory(android.content.Intent.CATEGORY_DEFAULT) }; val part = android.content.ComponentName(name, "$name.Display")
            installPackage(android.content.pm.PackageInfo().apply { packageName = name; applicationInfo = android.content.pm.ApplicationInfo().apply { packageName = name; flags = android.content.pm.ApplicationInfo.FLAG_SYSTEM } }); addActivityIfNotPresent(part); addIntentFilterForActivity(part, filter)
        }
        Phone.front = name; val ask = org.json.JSONObject().put("page", "display")
        Store.readsSettings = false; assertThrows(Refused::class.java) { actions.run("settings.read", ask) { true } }; assertNull(shadowOf(app).nextStartedActivity)
        Store.readsSettings = true; val said = actions.run("settings.read", ask) { true }.getString("screen").lines()
        assertEquals(listOf("Dark theme (on)", "Adaptive brightness (on)", "Auto-rotate (off)", "Screen saver (on)"), said.filter { "(" in it })
        assertTrue(did.toString(), did.isNotEmpty() && did.all { it == "androidx.recyclerview.widget.RecyclerView ${AccessibilityNodeInfo.ACTION_SCROLL_FORWARD}" })
        // With no plain list, the slider and the picker are left alone.
        did.clear(); picker = true; actions.run("settings.read", ask) { true }; assertTrue(did.toString(), did.isEmpty())
        // The page stays open, and still nothing there can be tapped.
        actions.run("settings.read", ask.put("keep_open", true)) { true }; Store.apps = setOf(name)
        assertThrows(Refused::class.java) { actions.run("screen", org.json.JSONObject()) { true } }
        assertThrows(Refused::class.java) { actions.run("steps", org.json.JSONObject("""{"steps":[{"do":"tap","label":"Dark theme"}]}""")) { true } }; assertTrue(did.isEmpty())
        Store.readsSettings = false; Rules.settingsApps = emptySet()
    }

    /** Mapz's search: a button that looks like a box. Tapping it opens a real box with the keyboard, and the words go in there. */
    @Test fun typesWhereTheCursorIs() {
        val shop = "com.example.mapz"; var open = false; var words = ""; val keys = ArrayList<Int>(); val was = Store.apps
        Store.apps = setOf(shop); Store.trusted = setOf(shop); Phone.front = shop
        fun box(hint: String) = node(words, true).apply { className = "android.widget.EditText"; isEditable = true; isFocused = true; hintText = hint
            shadowOf(this).setOnPerformActionListener { action, given -> keys += action; if (action == AccessibilityNodeInfo.ACTION_SET_TEXT) { words = given.getCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE).toString(); text = words }; true } }
        var hint = "Search menu"
        Phone.draw = { node(null, false).apply { shadowOf(this).addChild(if (open) box(hint) else node("Search Our Menu", true).apply { shadowOf(this).setOnPerformActionListener { _, _ -> open = true; true } }) } }
        fun run(steps: String) = actions.run("steps", org.json.JSONObject("""{"steps":[$steps]}""")) { true }
        try {
            val after = run("""{"do":"type","label":"Search Our Menu","text":"coke"},{"do":"search"}""")
            assertEquals("coke", words); assertTrue(AccessibilityNodeInfo.AccessibilityAction.ACTION_IME_ENTER.id in keys); assertTrue(after.toString(), "keyboard is open" in after.getString("keyboard"))
            run("""{"do":"type","text":"coca-cola"}"""); assertEquals("coca-cola", words)
            // In a chat box the same key could send, so it isn't pressed there.
            keys.clear(); hint = "Message"; assertThrows(Refused::class.java) { run("""{"do":"search"}""") }; assertTrue(keys.isEmpty())
        } finally { Store.apps = was }
        assertTrue(Screen.secret(android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD)); assertTrue(Screen.secret(android.text.InputType.TYPE_CLASS_NUMBER or android.text.InputType.TYPE_NUMBER_VARIATION_PASSWORD)); assertFalse(Screen.secret(android.text.InputType.TYPE_CLASS_TEXT))
    }

    /** Google Pay opens over the shop. It can be read, it always asks with the amount, and nothing else from Google can be used. */
    @Test fun paysWithGooglePayOnlyAfterAsking() {
        val was = Store.apps; Store.apps = setOf("com.example.mapz"); Store.trusted = setOf("com.example.mapz"); Phone.front = Rules.GOOGLE; var paid = 0
        var lines = listOf("Google Pay", "Mapz", "Total ${'$'}4.98", "Visa 1111")
        Phone.draw = { node(null, false).apply { lines.forEach { shadowOf(this).addChild(node(it)) }; shadowOf(this).addChild(node(if (lines.isEmpty()) null else "Continue", true).apply { shadowOf(this).setOnPerformActionListener { _, _ -> paid += 1; true } }) } }
        fun run(steps: String) = actions.run("steps", org.json.JSONObject("""{"steps":[$steps]}""")) { true }
        try {
            val paying = CompletableFuture.supplyAsync { run("""{"do":"tap","label":"Continue"}""") }; val end = System.nanoTime() + 20_000_000_000
            while (Approvals.pending == null) { assertTrue(System.nanoTime() < end); assertFalse(paying.isDone); Thread.sleep(5) }
            assertEquals(0, paid); assertTrue(Approvals.pending!!.body, "4.98" in Approvals.pending!!.body); assertNull(Approvals.pending!!.wider)
            Approvals.pending!!.answer.complete(Approvals.Answer.YES); assertEquals("Google Pay", paying.get(30, TimeUnit.SECONDS).getString("app")); assertEquals(1, paid)
            assertThrows(Refused::class.java) { run("""{"do":"type","text":"1234"}""") }
            lines = listOf("Choose an account"); assertTrue("can't use" in assertThrows(Refused::class.java) { run("""{"do":"tap","label":"Continue"}""") }.message!!)
            lines = emptyList(); assertTrue("hides" in assertThrows(Refused::class.java) { run("""{"do":"tap","label":"Continue"}""") }.message!!); assertEquals(1, paid)
        } finally { Store.apps = was }
    }

    /** Words the app doesn't show again are in the question until they're sent, whatever is tapped before that. */
    @Test fun aHiddenDraftIsNeverForgotten() {
        val chat = "com.chat"; val was = Store.apps; Store.apps = setOf(chat); Store.trusted = setOf(chat); Phone.front = chat; val tapped = ArrayList<String>()
        fun key(name: String) = node(name, true).apply { shadowOf(this).setOnPerformActionListener { _, _ -> tapped += name; true } }
        Phone.draw = { node(null, false).apply { listOf(node("Sam Lee"), node(null, true).apply { className = "android.widget.EditText"; isEditable = true; hintText = "Message"; shadowOf(this).setOnPerformActionListener { _, _ -> true } }, key("Stickers"), key("Go")).forEach { shadowOf(this).addChild(it) } } }
        fun run(steps: String) = actions.run("steps", org.json.JSONObject("""{"steps":[$steps]}""")) { true }
        try {
            run("""{"do":"type","label":"Message","text":"running late"}""")
            for (name in listOf("Stickers", "Go")) {
                val going = CompletableFuture.supplyAsync { run("""{"do":"tap","label":"$name"}""") }; val end = System.nanoTime() + 20_000_000_000
                while (Approvals.pending == null) { assertTrue(System.nanoTime() < end); assertFalse("$name went without asking", going.isDone); Thread.sleep(5) }
                assertTrue(Approvals.pending!!.body, "running late" in Approvals.pending!!.body); assertFalse(name in tapped)
                Approvals.pending!!.answer.complete(Approvals.Answer.YES); going.get(30, TimeUnit.SECONDS)
            }
            assertEquals(listOf("Stickers", "Go"), tapped)
        } finally { Store.apps = was }
    }

    private fun play() = CompletableFuture.supplyAsync { actions.play("Redbone", "Childish Gambino") { !Store.paused } }

    @Test fun playsWithoutAskingWhenSpotifyIsTrusted() {
        extra = " • Get Premium"
        val done = play().get(30, TimeUnit.SECONDS); assertTrue(done.toString(), done.getBoolean("playing")); assertEquals(1, taps); assertNull(Approvals.pending)
        assertTrue(AccessibilityService.GLOBAL_ACTION_DISMISS_NOTIFICATION_SHADE in shadowOf(service).globalActionsPerformed)
    }

    @Test fun triesAgainIfTheFirstTapDoesNothing() { needed = 2; assertTrue(play().get(30, TimeUnit.SECONDS).getBoolean("playing")); assertEquals(2, taps) }

    @Test fun saysSoWhenNothingPlays() { needed = 9; assertFalse(play().get(40, TimeUnit.SECONDS).getBoolean("playing")); assertEquals(2, taps) }

    private fun approveWhile(during: () -> Unit): CompletableFuture<org.json.JSONObject> {
        Store.trusted = emptySet(); extra = " • Get Premium"; stale = true
        val playing = play(); val end = System.nanoTime() + 20_000_000_000
        while (Approvals.pending == null) { assertTrue(System.nanoTime() < end); assertFalse(playing.isDone); Thread.sleep(5) }
        during(); Approvals.pending!!.answer.complete(Approvals.Answer.YES); return playing
    }

    @Test fun aYesStillPlaysAfterSpotifyRedraws() {
        val playing = approveWhile { }
        assertTrue(playing.get(30, TimeUnit.SECONDS).getBoolean("playing")); assertEquals(1, taps)
    }

    @Test fun aYesDoesNotCoverADifferentRow() {
        val playing = approveWhile { extra = " • Buy now" }
        val error = assertThrows(java.util.concurrent.ExecutionException::class.java) { playing.get(30, TimeUnit.SECONDS) }.cause
        assertTrue(error.toString(), error is Refused); assertEquals(0, taps)
    }
}
