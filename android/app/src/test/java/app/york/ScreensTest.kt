package app.york

import android.app.Activity
import android.content.Intent
import android.view.MotionEvent
import android.os.Bundle
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ExecutionException
import java.util.concurrent.TimeUnit
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ScreensTest {
    private val app get() = RuntimeEnvironment.getApplication()

    private fun buttons(view: View): List<Button> = if (view is Button) listOf(view) else if (view is ViewGroup) (0 until view.childCount).flatMap { buttons(view.getChildAt(it)) } else emptyList()
    private fun buttons(activity: Activity) = buttons(activity.window.decorView)

    private fun ask(): Pair<CompletableFuture<Void>, ApprovalActivity> {
        Store.resume()
        val live = Store.untilStopped()
        val asking = CompletableFuture.runAsync { Approvals.ask(app, "Send this text to Sam?", "Hello", "Send", live, 20) }
        val end = System.currentTimeMillis() + 5_000
        while (Approvals.pending == null && System.currentTimeMillis() < end) Thread.sleep(10)
        val screen = Robolectric.buildActivity(ApprovalActivity::class.java).setup().get()
        shadowOf(android.os.Looper.getMainLooper()).idleFor(1_100, TimeUnit.MILLISECONDS)
        return asking to screen
    }

    private fun refusal(asking: CompletableFuture<Void>) = assertThrows(ExecutionException::class.java) { asking.get(5, TimeUnit.SECONDS) }.cause as Refused

    private fun texts(view: View): List<String> = (if (view is android.widget.TextView) listOf(view.text.toString()) else emptyList()) + if (view is ViewGroup) (0 until view.childCount).flatMap { texts(view.getChildAt(it)) } else emptyList()

    @Test fun mainScreenLeadsToSetup() {
        Store.resume()
        val main = Robolectric.buildActivity(MainActivity::class.java).setup().get()
        buttons(main).first { it.text == "Continue setup" }.performClick()
        assertEquals(SettingsActivity::class.java.name, shadowOf(main).nextStartedActivity.component?.className)
        val settings = texts(Robolectric.buildActivity(SettingsActivity::class.java).setup().get().window.decorView)
        listOf("Add your own API key", "Turn on Personal Assistant in Accessibility", "Setup", "Voice", "Look", "Apps", "Alerts", "Privacy", "Runs on").forEach { assertTrue(it, it in settings) }
    }

    private fun saved() = app.getSharedPreferences("york", android.content.Context.MODE_PRIVATE)
    private fun settings() = Robolectric.buildActivity(SettingsActivity::class.java).setup().get()

    private fun open(screen: SettingsActivity, tab: String) { Fixtures.find(screen.window.decorView) { it is android.widget.TextView && it.text.toString() == tab && it.hasOnClickListeners() }!!.performClick() }

    @Test fun everySettingIsUnderATab() {
        val screen = settings(); val seen = LinkedHashMap<String, List<String>>()
        for (tab in listOf("Setup", "Voice", "Look", "Apps", "Alerts", "Privacy")) { open(screen, tab); seen[tab] = texts(screen.window.decorView) }
        mapOf("Setup" to listOf("Turn on Personal Assistant in Accessibility", "Runs on", "Chat using the model on this phone", "Diagnostics"), "Voice" to listOf("Name", "Hands-free listening", "Wake phrase", "Voice licenses", "Show questions as text"),
            "Look" to listOf("How it looks", "Personality", "Kick your icons"), "Apps" to listOf("Apps Personal Assistant may use", "Phone's calendar"), "Alerts" to listOf("Timed tasks", "Read notifications", "Who is calling") + HeadsUp.Kind.entries.map { it.label },
            "Privacy" to listOf("Memory and personality", "Your city", "Your phone number", "Read phone settings", "Safety") + Lookup.Kind.entries.map { it.label }).forEach { (tab, wanted) -> wanted.forEach { assertTrue("$it under $tab", it in seen[tab]!!) } }
        assertFalse("Wake phrase" in seen["Setup"]!!)
        // Changing a setting or turning the phone doesn't send the owner back to the first tab.
        Status.changed(); shadowOf(android.os.Looper.getMainLooper()).idle(); assertTrue("Your city" in texts(screen.window.decorView))
        val kept = Bundle(); Robolectric.buildActivity(SettingsActivity::class.java).setup().let { open(it.get(), "Look"); it.saveInstanceState(kept) }
        assertTrue("How it looks" in texts(Robolectric.buildActivity(SettingsActivity::class.java).setup(kept).get().window.decorView))
    }

    @Test fun aNewPhoneStartsWithItsOwnersKey() {
        saved().edit().clear().commit()
        assertTrue(Store.direct); assertFalse(Store.providerChosen); assertFalse(Store.modelReady); assertEquals("No API key yet", Status.note)
        val screen = settings(); val shown = texts(screen.window.decorView)
        assertTrue("A model, with your own API key" in shown); assertTrue("Choose one" in shown); assertFalse("Pair with your server" in shown)
        // The provider is picked, and what it gets is explained, before a key is asked for.
        var row: View? = Fixtures.find(screen.window.decorView) { it is android.widget.TextView && it.text.toString() == "Add your own API key" }
        while (row != null && !row.hasOnClickListeners()) row = row.parent as? View
        row!!.performClick()
        fun dialog() = org.robolectric.shadows.ShadowAlertDialog.getLatestAlertDialog()
        assertEquals("Which provider?", shadowOf(dialog()).title.toString()); assertEquals(-1, dialog().listView.checkedItemPosition)
        shadowOf(dialog()).clickOnItem(Provider.ANTHROPIC.ordinal); shadowOf(android.os.Looper.getMainLooper()).idle()
        assertTrue(shadowOf(dialog()).message.toString().contains("sends your request")); assertFalse(Store.providerChosen)
        dialog().getButton(android.app.AlertDialog.BUTTON_POSITIVE).performClick(); shadowOf(android.os.Looper.getMainLooper()).idle()
        assertTrue(Store.providerChosen); assertTrue(shadowOf(dialog()).title.toString().startsWith("Paste your"))
    }

    @Test fun aPhonePairedBeforeStaysOnItsServer() {
        saved().edit().clear().putString("url", "wss://192.0.2.1:17443").putString("token", "t").putString("pin", "p").commit()
        assertFalse(Store.direct); assertTrue("Your own server" in texts(settings().window.decorView)); assertTrue("Pair with your server" in texts(settings().window.decorView))
        // Either choice, once made, stays.
        Store.direct = true; assertTrue(Store.direct); saved().edit().clear().commit(); Store.direct = false; assertFalse(Store.direct); assertTrue("Pair with your server" in texts(settings().window.decorView))
    }

    @Test fun aStoppedYorkCanBeStartedAgain() {
        Store.stop()
        val main = Robolectric.buildActivity(MainActivity::class.java).setup().get()
        buttons(main).first { it.text == "Let Personal Assistant work again" }.performClick()
        assertFalse(Store.paused)
    }

    @Test fun aLockedPhoneTakesNoTextsOrQuestionsByVoice() {
        Store.resume()
        val keys = shadowOf(app.getSystemService(android.app.KeyguardManager::class.java)); keys.setIsDeviceLocked(true)
        val service = Robolectric.buildService(YorkService::class.java).get()
        YorkService::class.java.declaredFields.first { it.type == YorkService::class.java }.apply { isAccessible = true }.set(null, service)
        try {
            listOf("text John saying hi", "what did my last email say").forEach { Chat.lines.clear(); Chat.handle(app, it); assertEquals("Unlock the phone first, then ask again.", Chat.lines.last().text) }
        } finally { YorkService::class.java.declaredFields.first { it.type == YorkService::class.java }.apply { isAccessible = true }.set(null, null); keys.setIsDeviceLocked(false); Chat.lines.clear() }
    }

    @Test fun stopEndsListeningAndDropsWhatWasSaid() {
        Store.resume()
        val heard = ArrayList<String>()
        org.robolectric.shadows.ShadowSpeechRecognizer.setIsOnDeviceRecognitionAvailable(true)
        fun hearing() = Hearing(app) { text, problem -> heard.add("$text|$problem") }.also { it.start() }
        fun result(text: String) = android.os.Bundle().apply { putStringArrayList(android.speech.SpeechRecognizer.RESULTS_RECOGNITION, arrayListOf(text)) }
        hearing(); shadowOf(android.os.Looper.getMainLooper()).idle()
        val first = shadowOf(org.robolectric.shadows.ShadowSpeechRecognizer.getLatestSpeechRecognizer())
        YorkService.stopEverything(); Store.resume()
        first.triggerOnResults(result("play something")); shadowOf(android.os.Looper.getMainLooper()).idle()
        assertEquals(listOf("|null"), heard)
        heard.clear(); hearing(); shadowOf(android.os.Looper.getMainLooper()).idle()
        shadowOf(org.robolectric.shadows.ShadowSpeechRecognizer.getLatestSpeechRecognizer()).triggerOnResults(result("skip")); shadowOf(android.os.Looper.getMainLooper()).idle()
        assertEquals(listOf("skip|null"), heard)
    }

    @Test fun aPauseDoesNotEndTheRequest() {
        Store.resume(); val heard = ArrayList<String>(); val looper = shadowOf(android.os.Looper.getMainLooper())
        org.robolectric.shadows.ShadowSpeechRecognizer.setIsOnDeviceRecognitionAvailable(true)
        fun ear() = shadowOf(org.robolectric.shadows.ShadowSpeechRecognizer.getLatestSpeechRecognizer())
        fun result(text: String) = android.os.Bundle().apply { putStringArrayList(android.speech.SpeechRecognizer.RESULTS_RECOGNITION, arrayListOf(text)) }
        Hearing(app) { text, problem -> heard.add("$text|$problem") }.start(); looper.idle()
        // Nothing said yet is not a reason to stop.
        ear().triggerOnError(android.speech.SpeechRecognizer.ERROR_SPEECH_TIMEOUT); looper.idleFor(100, TimeUnit.MILLISECONDS); assertTrue(heard.isEmpty())
        ear().triggerOnResults(result("order two hot dogs with")); looper.idleFor(4_000, TimeUnit.MILLISECONDS); assertTrue(heard.toString(), heard.isEmpty())
        ear().triggerOnPartialResults(result("mustard")); looper.idleFor(6_000, TimeUnit.MILLISECONDS); assertTrue("still talking", heard.isEmpty())
        ear().triggerOnResults(result("mustard and onions")); looper.idleFor(3_000, TimeUnit.MILLISECONDS)
        assertEquals(listOf("order two hot dogs with mustard and onions|null"), heard)
    }

    @Test fun theOwnerCanRenameIt() {
        Store.resume(); Store.name = "  Botty\nMcBotface  "
        assertEquals("BottyMcBotface", Store.name)
        assertTrue("What should BottyMcBotface do?" in texts(Robolectric.buildActivity(MainActivity::class.java).setup().get().window.decorView))
        Store.name = " "
        assertEquals("Personal Assistant", Store.name)
    }

    @Test fun losingAndroidsSpeechRecognitionIsNotTheEnd() {
        Store.resume(); org.robolectric.shadows.ShadowSpeechRecognizer.setIsOnDeviceRecognitionAvailable(true)
        val looper = shadowOf(android.os.Looper.getMainLooper()); val heard = ArrayList<String>()
        fun ear() = shadowOf(org.robolectric.shadows.ShadowSpeechRecognizer.getLatestSpeechRecognizer())
        fun words(text: String) = android.os.Bundle().apply { putStringArrayList(android.speech.SpeechRecognizer.RESULTS_RECOGNITION, arrayListOf(text)) }
        Hearing(app) { text, problem -> heard.add("$text|$problem") }.start(); looper.idle()
        // What it had heard before it was cut off isn't lost, and the rest is added.
        ear().triggerOnPartialResults(words("tell me")); ear().triggerOnError(11); looper.idleFor(500, TimeUnit.MILLISECONDS); assertTrue(heard.isEmpty())
        ear().triggerOnResults(words("a joke")); looper.idleFor(6, TimeUnit.SECONDS); assertEquals(listOf("tell me a joke|null"), heard)
        // It tries again twice, and then says so in plain words.
        heard.clear(); Hearing(app) { text, problem -> heard.add("$text|$problem") }.start(); looper.idle()
        repeat(2) { ear().triggerOnError(11); looper.idleFor(1, TimeUnit.SECONDS); assertTrue(heard.isEmpty()) }
        ear().triggerOnError(11); looper.idle(); assertTrue(heard.single(), heard.single().contains("speech recognition stopped working (code 11)"))
        // With another one on the phone, that one takes over at once and also hears the next request.
        val service = android.content.ComponentName("com.example.speech", "com.example.speech.Service"); val packages = shadowOf(app.packageManager)
        packages.addServiceIfNotPresent(service); packages.addIntentFilterForService(service, android.content.IntentFilter(android.speech.RecognitionService.SERVICE_INTERFACE))
        assertTrue(android.speech.SpeechRecognizer.isRecognitionAvailable(app)); Hearing.unwell = 0
        heard.clear(); Hearing(app) { text, problem -> heard.add("$text|$problem") }.start(); looper.idle(); ear().triggerOnError(11); assertTrue(Hearing.unwell > 0)
        looper.idleFor(1, TimeUnit.SECONDS); ear().triggerOnResults(words("tell me a joke")); looper.idleFor(6, TimeUnit.SECONDS); assertEquals(listOf("tell me a joke|null"), heard)
        // Offline, that one can't help, so the one on the phone gets another try. A single hiccup doesn't bench it either.
        heard.clear(); Hearing(app) { text, problem -> heard.add("$text|$problem") }.start(); looper.idle(); ear().triggerOnError(2); looper.idle(); assertEquals(0L, Hearing.unwell); assertTrue(heard.isEmpty())
        ear().triggerOnError(8); looper.idleFor(1, TimeUnit.SECONDS); assertEquals(0L, Hearing.unwell); assertTrue(heard.isEmpty())
        ear().triggerOnError(8); looper.idleFor(1, TimeUnit.SECONDS); ear().triggerOnPartialResults(words("call mom")); ear().triggerOnError(8); looper.idle(); assertEquals("the last words count too", listOf("call mom|null"), heard)
        Hearing.unwell = 0
    }

    @Test fun handsFreeStaysOffUntilTheOwnerConfirms() {
        assertFalse(Store.handsFree)
        shadowOf(app as android.app.Application).grantPermissions(android.Manifest.permission.RECORD_AUDIO)
        val settings = Robolectric.buildActivity(SettingsActivity::class.java).setup().get()
        open(settings, "Voice")
        fun row(view: View): View? = if (view.hasOnClickListeners() && "Hands-free listening" in texts(view)) view else if (view is ViewGroup) (0 until view.childCount).firstNotNullOfOrNull { row(view.getChildAt(it)) } else null
        row(settings.window.decorView)!!.performClick()
        assertFalse(Store.handsFree)
        (org.robolectric.shadows.ShadowDialog.getLatestDialog() as android.app.AlertDialog).getButton(android.app.AlertDialog.BUTTON_POSITIVE).performClick()
        shadowOf(android.os.Looper.getMainLooper()).idle()
        assertTrue(Store.handsFree)
        assertNull(shadowOf(app as android.app.Application).nextStartedService)
        Store.handsFree = false
    }

    @Test fun appsCanBeSearchedAndSelectedTogether() {
        Fixtures.installApps(app); Store.apps = setOf(Rules.SPOTIFY)
        val screen = Fixtures.apps()
        val list = screen.findViewById<android.widget.ListView>(android.R.id.list)
        assertEquals(Fixtures.names.size, list.adapter.count)
        val search = Fixtures.find(screen.window.decorView) { it is android.widget.EditText } as android.widget.EditText
        val all = { buttons(screen).single { it.text.startsWith("Select") || it.text.startsWith("Clear") } }
        search.setText("maps")
        assertEquals(1, list.adapter.count)
        all().performClick()
        assertEquals(setOf(Rules.SPOTIFY, "com.example.maps"), Store.apps)
        search.setText("")
        assertEquals("Select all", all().text)
        all().performClick()
        assertEquals(2, Store.apps.size)
        (org.robolectric.shadows.ShadowDialog.getLatestDialog() as android.app.AlertDialog).getButton(android.app.AlertDialog.BUTTON_POSITIVE).performClick()
        shadowOf(android.os.Looper.getMainLooper()).idle()
        assertEquals(Fixtures.names.size, Store.apps.size)
        assertFalse("com.android.settings" in Store.apps)
        assertEquals("Clear all", all().text)
        all().performClick()
        assertTrue(Store.apps.isEmpty())
        search.setText("zzz")
        assertEquals(0, list.adapter.count)
        Store.apps = setOf(Rules.SPOTIFY)
    }

    @Test fun trustNeedsAConfirmationAndEndsWhenTheAppIsTurnedOff() {
        Fixtures.installApps(app); Store.apps = setOf(Rules.SPOTIFY, "com.example.maps"); Store.trusted = setOf(Rules.SPOTIFY)
        val screen = Fixtures.apps()
        val list = screen.findViewById<android.widget.ListView>(android.R.id.list)
        val row = list.adapter.getView((0 until list.adapter.count).first { (list.adapter.getItem(it) as AppsActivity.Entry).name == "Maps" }, null, list)
        buttons(row).first { it.text == "Trust" }.performClick()
        assertFalse("com.example.maps" in Store.trusted)
        (org.robolectric.shadows.ShadowDialog.getLatestDialog() as android.app.AlertDialog).getButton(android.app.AlertDialog.BUTTON_POSITIVE).performClick()
        shadowOf(android.os.Looper.getMainLooper()).idle()
        assertTrue("com.example.maps" in Store.trusted)
        Store.apps -= "com.example.maps"; Store.apps += "com.example.maps"
        assertFalse("com.example.maps" in Store.trusted)
        Store.trusted += "com.android.settings"
        assertFalse("com.android.settings" in Store.trusted)
    }

    @Test fun manyAppsCanBeTrustedTogether() {
        Fixtures.installApps(app); Store.apps = setOf(Rules.SPOTIFY, "com.example.maps"); Store.trusted = emptySet()
        val screen = Robolectric.buildActivity(AppsActivity::class.java).setup().get(); shadowOf(android.os.Looper.getMainLooper()).idle(); Thread.sleep(500); shadowOf(android.os.Looper.getMainLooper()).idle()
        fun tap(label: String) = buttons(screen).first { it.text == label }.performClick()
        fun answer(which: Int) { (org.robolectric.shadows.ShadowDialog.getLatestDialog() as android.app.AlertDialog).getButton(which).performClick(); shadowOf(android.os.Looper.getMainLooper()).idle() }
        tap("Trust selected"); assertTrue(Store.trusted.isEmpty()); answer(android.app.AlertDialog.BUTTON_NEGATIVE); assertTrue(Store.trusted.isEmpty())
        tap("Trust selected"); answer(android.app.AlertDialog.BUTTON_POSITIVE); assertEquals(setOf(Rules.SPOTIFY, "com.example.maps"), Store.trusted); assertEquals(2, Store.apps.size)
        tap("Untrust selected"); assertTrue(Store.trusted.isEmpty()); assertEquals(2, Store.apps.size)
        tap("Trust all"); answer(android.app.AlertDialog.BUTTON_POSITIVE); assertTrue(Store.trusted.size > 5); assertEquals(Store.apps, Store.trusted)
        tap("Untrust all"); assertTrue(Store.trusted.isEmpty())
    }

    @Test fun anApprovalCanCoverLaterRequests() {
        Store.resume(); val live = Store.untilStopped()
        val asking = CompletableFuture.supplyAsync { Approvals.ask(app, "Tap?", "Directions", "Only this tap", live, 20, "Allow, and don't ask again in Maps") }
        while (Approvals.pending == null) Thread.sleep(10)
        val screen = Robolectric.buildActivity(ApprovalActivity::class.java).setup().get()
        shadowOf(android.os.Looper.getMainLooper()).idleFor(1_100, TimeUnit.MILLISECONDS)
        assertEquals(listOf("Only this tap", "Allow, and don't ask again in Maps", "Don't do it"), buttons(screen).map { it.text.toString() })
        buttons(screen)[1].performClick()
        assertEquals(Approvals.Answer.WIDER, asking.get(5, TimeUnit.SECONDS))
    }

    /** With listening on, the question is only spoken, and only a plain yes to the question just heard counts. */
    @Test fun aQuestionIsAskedAndAnsweredOutLoud() {
        Store.resume(); val live = Store.untilStopped(); Approvals.voice = { true }; Approvals.hears = { true }
        // What a listening session remembers from the moment it began.
        fun begin() { val heard = Speaker.heard(); Hearing.answering = heard to Approvals.pending?.takeIf { it.question == heard } }
        fun ask(seconds: Long = 20): CompletableFuture<Approvals.Answer?> { while (shadowOf(app).nextStartedActivity != null) {}
            val asking = CompletableFuture.supplyAsync { try { Approvals.ask(app, "Tap Place order?", "", "Yes", live, seconds, aloud = "Total ${'$'}12.40. Ready to place order in Mapz?") } catch (_: Refused) { null } }
            while (Approvals.pending == null || Speaker.heard()?.startsWith("Total") != true) { if (Approvals.pending != null) Speaker.finished(); Thread.sleep(10) }; begin(); return asking }
        try {
            var asking = ask(); assertNull("no text on screen", shadowOf(app).nextStartedActivity)
            assertTrue(Approvals.hear(app, "Yes, place the order.")); assertEquals(Approvals.Answer.YES, asking.get(5, TimeUnit.SECONDS))
            asking = ask(); assertTrue(Approvals.hear(app, "no")); assertNull(asking.get(5, TimeUnit.SECONDS))
            // A change of plan stops this step and goes on as a request.
            asking = ask(); assertFalse(Approvals.hear(app, "yes but add a drink")); assertNull(asking.get(5, TimeUnit.SECONDS))
            // Something else was said after the question, so the yes may be about that.
            asking = ask(); Speaker.say(app, "You have a new message. Want me to read it?"); Speaker.finished(); begin(); assertFalse(Approvals.hear(app, "yes")); assertFalse(asking.isDone); Approvals.cancel(); assertNull(asking.get(5, TimeUnit.SECONDS))
            // Listening that began earlier, or while the question was still being said, answers nothing.
            asking = ask(); Hearing.answering = "Want me to add it?" to null; assertFalse(Approvals.hear(app, "yes")); assertFalse(asking.isDone); Approvals.cancel(); assertNull(asking.get(5, TimeUnit.SECONDS))
            Speaker.say(app, "Half of"); assertNull(Speaker.heard())
            // A no counts whenever it's said. If nobody is listening any more, the question goes on the screen.
            asking = ask(); Hearing.answering = null; assertTrue(Approvals.hear(app, "no")); assertNull(asking.get(5, TimeUnit.SECONDS))
            Approvals.hears = { false }; Approvals.talking = { false }; Approvals.silence = 300; asking = ask(30); val by = System.currentTimeMillis() + 20_000; var card: Intent? = null
            while (card == null && System.currentTimeMillis() < by) { card = shadowOf(app).nextStartedActivity; org.robolectric.shadows.ShadowSystemClock.advanceBy(java.time.Duration.ofMillis(100)); Thread.sleep(50) }
            assertEquals(ApprovalActivity::class.java.name, card?.component?.className); Approvals.cancel(); asking.get(5, TimeUnit.SECONDS); Approvals.hears = { true }
            Store.showsApprovals = true; val shown = CompletableFuture.supplyAsync { try { Approvals.ask(app, "Tap?", "", "Yes", live, 20) } catch (_: Refused) { null } }
            while (shadowOf(app).nextStartedActivity == null) Thread.sleep(10); assertFalse(Approvals.hear(app, "yes")); Approvals.cancel(); shown.get(5, TimeUnit.SECONDS)
        } finally { Approvals.cancel(); Store.showsApprovals = false; Approvals.voice = ListenService::canAnswer; Approvals.silence = 6_000; Approvals.talking = { Speaker.speaking }; Approvals.hears = { ListenService.attending || ListenService.busy }; Hearing.answering = null }
    }

    /** What it's for comes first, and the app's own words only when asked for. */
    @Test fun anApprovalIsShortWithTheScreenOnRequest() {
        Store.resume(); val live = Store.untilStopped()
        val asking = CompletableFuture.supplyAsync { try { Approvals.ask(app, "Tap \u201cMenu\u201d in Mapz?", "To see the food.", "Yes, tap it", live, 20, details = "On the screen:\nRewardz 1200 pts") } catch (_: Refused) { null } }
        while (Approvals.pending == null) Thread.sleep(10)
        val screen = Robolectric.buildActivity(ApprovalActivity::class.java).setup().get(); shadowOf(android.os.Looper.getMainLooper()).idleFor(1_100, TimeUnit.MILLISECONDS)
        fun seen(): List<String> { val all = ArrayList<String>(); fun walk(view: android.view.View) { if (view.visibility != android.view.View.VISIBLE) return; if (view is android.widget.TextView) all += view.text.toString(); if (view is android.view.ViewGroup) for (i in 0 until view.childCount) walk(view.getChildAt(i)) }; walk(screen.window.decorView); return all }
        assertTrue(seen().none { "Rewardz" in it }); buttons(screen).first { it.text == "Show what's on the screen" }.performClick(); assertTrue(seen().any { "Rewardz" in it })
        buttons(screen).first { it.text == "Don't do it" }.performClick(); assertNull(asking.get(5, TimeUnit.SECONDS))
    }

    /** Settings can be read once the owner allows it, and no other way in lets anything be tapped there. */
    @Test fun settingsAreOnlyForReading() {
        Store.readsSettings = false; for (name in listOf("com.android.settings", "com.oplus.wirelesssettings")) { assertTrue(Rules.neverUse(name)); Store.apps = setOf(name); assertTrue(Store.apps.isEmpty()) }
        assertTrue(Device.pages.values.none { intent -> listOf("SECURITY", "ACCESSIBILITY", "PASSWORD", "CREDENTIAL", "SYNC", "ACCOUNT", "DEVELOPMENT", "BIOMETRIC").any { it in intent } })
        assertEquals(listOf("Storage", "81 GB used", "IMEI: [hidden]", "Serial: [hidden]", "Android version", "16"), Device.tidy(listOf("Storage", "81 GB\nused", "IMEI", "356938035643809", "Serial number · 9A8B7C6D", "Android version", "16")))
        assertFalse(Device.tidy(listOf("Device 35 693803 564380 9")).single().any { it == '9' })
        assertThrows(Refused::class.java) { Device.numbers(app) }
        val about = Device.tidy(listOf("Bluetooth address · 12:34:56:AB:CD:EF", "Connection AA:BB:CC:DD:EE:0F", "Sam Lee · sam@example.com", "Phone number · +1 (555) 010-2345", "Updated 2026-12-31 04", "Dark theme (on)", "Dark theme (on)"))
        assertEquals(listOf("Bluetooth address: [hidden]", "Connection [address hidden]", "[account hidden]", "Phone number · [number hidden]", "Updated 2026-12-31 04", "Dark theme (on)", "Dark theme (on)"), about)
        // A copy built with another ID still can't work its own approvals and settings.
        val was = Rules.self; Rules.self = "org.example.helper"; assertTrue(Rules.neverUse("org.example.helper")); Rules.self = was; assertTrue(Rules.neverUse(app.packageName))
        Rules.settingsApps = setOf("com.maker.battery"); assertTrue(Rules.neverUse("com.maker.battery")); Rules.settingsApps = emptySet(); assertFalse(Rules.neverUse("com.maker.battery"))
        assertTrue("spend" in Rules.why("Start free trial · Cancel anytime", "Hulu", true)); assertTrue(Rules.prices(listOf("0.75 mi away", "4.75 stars")).isEmpty()); assertEquals(listOf("4.75"), Rules.prices(listOf("4.75")))
    }

    @Test fun saysWhyItAsks() {
        assertTrue("no name" in Rules.why("", "Mapz", true)); assertTrue("freely" in Rules.why("Menu", "Mapz", false)); assertTrue("remove or cancel" in Rules.why("Cancel order", "Mapz", true)); assertTrue("money" in Rules.why("Send ${"$"}50", "Chat", true)); assertTrue("spend" in Rules.why("Place order", "Mapz", true)); assertTrue("send" in Rules.why("Send", "Chat", true)); assertTrue("remove" in Rules.why("Delete", "Chat", true)); assertTrue("checking first" in Rules.why("Zap", "Mapz", true))
        assertEquals("Order Now, Pickup", Rules.short("Order Now · Pickup · 1200 pts")); assertTrue(Rules.short("a".repeat(200)).length <= 60)
        assertEquals(listOf("Order total: $7.98"), Rules.totals(listOf("Hot dog", "Order total: $7.98", "$7.98"))); assertEquals(listOf("Total $7.98"), Rules.totals(listOf("Total", "$7.98"))); assertTrue(Rules.totals(listOf("Total fun", "Menu")).isEmpty())
        assertEquals("the order total comes last", "Order total $40.00", Rules.totals(listOf("Total savings $1.00", "Item total $30.00", "Total tax $2.00", "Order total $40.00")).last()); assertEquals(listOf("Hot dog $3.99"), Rules.prices(listOf("Menu", "Hot dog $3.99")))
        assertEquals("open menu Nothing will be bought.", Rules.flat("open menu\u2028\u2028Nothing\u202E will be\nbought."))
    }

    @Test fun startingAnOrderIsNotBuying() {
        fun asks(label: String, careful: Boolean = false) = Rules.trustedNeedsApproval(listOf(label), "", false, careful, false, true)
        for (label in listOf("Start an order", "Start Order", "Start your order", "New order", "My orders", "Orders", "Order history", "Order ahead")) { assertFalse(label, asks(label)); assertTrue(label, asks(label, careful = true)) }
        for (label in listOf("Order", "Order now", "Place order", "Submit order", "Complete order", "Reorder", "Start order now and pay", "Cancel order", "Add to order", "Pay", "Checkout")) assertTrue(label, asks(label))
    }

    @Test fun hearsNamesThatSoundTheSame() {
        assertEquals(Rules.sound("Maps"), Rules.sound("Mapz")); assertEquals(Rules.sound("lift"), Rules.sound("Lyft")); assertEquals(Rules.sound("flicker").replace("er", "r"), Rules.sound("Flickr"))
        assertNotEquals(Rules.sound("Spotify"), Rules.sound("Shopify")); assertNotEquals(Rules.sound("Chase"), Rules.sound("Cash App")); assertNotEquals(Rules.sound("Maps"), Rules.sound("Messages"))
    }

    @Test fun aRepeatedTextIsOnlyAllowedForThatTaskNumberAndMessage() {
        Store.allowRepeat(7, "+15550100", "Good morning")
        assertTrue(Store.mayRepeat(7, "+15550100", "Good morning"))
        assertFalse(Store.mayRepeat(8, "+15550100", "Good morning")); assertFalse(Store.mayRepeat(7, "+15550101", "Good morning")); assertFalse(Store.mayRepeat(7, "+15550100", "Good morning!"))
        Store.allowRepeat(77, "+15550100", "x"); Store.endRepeats(7)
        assertFalse(Store.mayRepeat(7, "+15550100", "Good morning")); assertTrue(Store.mayRepeat(77, "+15550100", "x"))
    }

    @Test fun readyExamplesRunInOneTap() {
        Store.resume(); Chat.lines.clear()
        val main = Robolectric.buildActivity(MainActivity::class.java).setup().get()
        buttons(main).first { it.text == "Skip this song" }.performClick()
        assertEquals("Skip this song", Chat.lines.first().text)
        Chat.lines.clear()
    }

    @Test fun noOtherAppCanOpenPairing() {
        val link = Intent(Intent.ACTION_VIEW, android.net.Uri.parse("york://pair#x")).addCategory(Intent.CATEGORY_BROWSABLE)
        assertTrue(app.packageManager.queryIntentActivities(link, 0).none { it.activityInfo.packageName == "app.york" })
    }

    @Test fun aQuickSecondTapCannotApprove() {
        Store.resume(); val live = Store.untilStopped()
        val asking = CompletableFuture.runAsync { Approvals.ask(app, "Send?", "Hello", "Send", live, 20) }
        while (Approvals.pending == null) Thread.sleep(10)
        val screen = Robolectric.buildActivity(ApprovalActivity::class.java).setup().get()
        assertTrue(buttons(screen).none { it.isEnabled })
        Approvals.cancel(); refusal(asking)
    }

    @Test fun sendApproves() { val (asking, screen) = ask(); buttons(screen).first { it.text == "Send" }.performClick(); asking.get(5, TimeUnit.SECONDS) }

    @Test fun decliningRefuses() { val (asking, screen) = ask(); buttons(screen).first { it.text == "Don't do it" }.performClick(); assertTrue(refusal(asking).message!!.contains("said no")) }

    @Test fun stopRefusesAWaitingApproval() { val (asking, _) = ask(); YorkService.stopEverything(); refusal(asking); assertTrue(Store.paused); Store.resume() }

    @Test fun resumingDoesNotReviveStoppedWork() { Store.resume(); val live = Store.untilStopped(); Store.stop(); Store.resume(); assertFalse(live()); assertTrue(Store.untilStopped()()) }

    @Test fun touchesInjectedByAccessibilityServicesAreIgnored() {
        val (asking, screen) = ask()
        val properties = arrayOf(MotionEvent.PointerProperties().apply { id = 0 }); val coordinates = arrayOf(MotionEvent.PointerCoords().apply { x = 5f; y = 5f })
        val injected = MotionEvent.obtain(0, 0, MotionEvent.ACTION_DOWN, 1, properties, coordinates, 0, 0, 1f, 1f, 0, 0, 0, 0x800)
        assertTrue(screen.dispatchTouchEvent(injected))
        assertFalse(asking.isDone)
        Approvals.cancel(); refusal(asking)
    }

    @Test fun aLockedPhoneAsksForUnlockBeforeSending() {
        shadowOf(app.getSystemService(android.app.KeyguardManager::class.java)).setIsDeviceLocked(true)
        val (asking, screen) = ask()
        assertTrue(buttons(screen).none { it.text == "Send" })
        assertTrue(buttons(screen).any { it.text == "Unlock to see it" })
        assertFalse(asking.isDone)
        shadowOf(app.getSystemService(android.app.KeyguardManager::class.java)).setIsDeviceLocked(false)
        screen.onWindowFocusChanged(true)
        shadowOf(android.os.Looper.getMainLooper()).idleFor(1_100, TimeUnit.MILLISECONDS)
        buttons(screen).first { it.text == "Send" }.performClick()
        asking.get(5, TimeUnit.SECONDS)
    }
}
