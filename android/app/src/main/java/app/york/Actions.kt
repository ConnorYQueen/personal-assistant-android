package app.york

import android.accessibilityservice.AccessibilityService
import android.app.KeyguardManager
import android.content.Intent
import android.media.AudioManager
import android.net.Uri
import android.os.SystemClock
import android.view.KeyEvent
import android.view.accessibility.AccessibilityNodeInfo
import java.util.concurrent.TimeUnit
import java.util.concurrent.locks.ReentrantLock
import org.json.JSONArray
import org.json.JSONObject

class Actions(private val service: YorkService) {
    private val screen = Screen(service)
    private val texts = Texts(service)
    private val sight = Sight(service)
    private val audio = service.getSystemService(AudioManager::class.java)
    private var reading: Screen.Reading? = null
    private val using = ReentrantLock()
    private val english get() = service.resources.configuration.locales[0].language == "en"

    fun run(action: String, params: JSONObject, live: () -> Boolean): JSONObject = service.working { Stats.acting(params.optJSONArray("steps")?.length() ?: 1, live) { act(action, params, live) } }

    private fun act(action: String, params: JSONObject, live: () -> Boolean): JSONObject = when (action) {
        "status" -> status()
        "screen" -> alone { unlocked(); describe(params.optString("query")) }
        "look" -> alone { unlocked(); val said = describe(""); said.put("image", sight.look(reading!!)) }
        "steps" -> alone { steps(params.getJSONArray("steps"), live) }
        "music.play" -> play(params.getString("song"), params.optString("artist").ifBlank { null }, live)
        "music.control" -> control(params.getString("command"))
        "texts.read" -> { unlocked(); texts.read(params.optString("with").ifBlank { null }, params.optInt("limit", 10)) }
        "calendar.read" -> { if (locked() && Lookup.Kind.CALENDAR !in Store.whileLocked) unlocked(); Lookup.list(service, params) }
        "where" -> Here.tell(service)
        "number" -> { unlocked(); val all = Device.numbers(service); if (all.isEmpty()) JSONObject().put("note", "The phone company didn't store the number on the SIM card. Try read_settings with the page about_phone, or ask the owner.") else JSONObject().put("numbers", JSONArray(all.map(Calls::spoken))) }
        "settings.read" -> alone { settings(params.getString("page"), params.optBoolean("keep_open"), live) }
        "web.search" -> { if (Device.mentions(service, params.getString("query"))) throw Refused("The owner's phone number is never put in a web search."); Web.list(Web.search(service, params.getString("query"), live, keep = true)) }
        "web.read" -> Web.read(service, params.getInt("result"), live)
        "game.open" -> { unlocked(); game(params.optString("game")) }
        "character" -> { unlocked(); val command = params.getString("command"); val go = when (command) { "leave", "background" -> true; "come_back" -> false; else -> throw Refused("The character can leave or come back.") }
            val said = java.util.concurrent.CompletableFuture<String>(); service.mainExecutor.execute { said.complete(service.buddy.errand(go, command == "background")) }; JSONObject().put("note", said.get(5, TimeUnit.SECONDS)) }
        "notices.read" -> { if (locked() && Lookup.Kind.NOTICES !in Store.whileLocked) unlocked(); Notices.list(service, params) }
        "notices.reply" -> { unlocked(); Notices.reply(service, params.getString("id"), params.getString("text"), live) }
        "texts.send" -> texts.send(params.getString("to"), params.getString("message"), live)
        "tasks.add" -> addTask(params, live)
        else -> throw Refused("${Store.name} doesn't know this action.")
    }

    /** Opens one page of the phone's own settings and reads it. It can only scroll there: taps and typing never work in Settings, because no app in it can be allowed. */
    private fun settings(page: String, keep: Boolean, live: () -> Boolean): JSONObject {
        unlocked()
        if (!Store.readsSettings) throw Refused("The owner hasn't let ${Store.name} read the phone's settings. They can turn on \"Read phone settings\" in the app's Settings, under Your phone.")
        val intent = android.content.Intent(Device.pages[page] ?: throw Refused("That settings page can't be opened. Use one of: ${Device.pages.keys.joinToString(", ")}."))
        notWhileAsking(); closeShade()
        val home = service.packageManager.resolveActivity(intent, android.content.pm.PackageManager.MATCH_SYSTEM_ONLY or android.content.pm.PackageManager.MATCH_DEFAULT_ONLY)?.activityInfo?.packageName?.takeIf { it != "android" } ?: throw Refused("This phone doesn't have that settings page.")
        // Whatever shows a settings page is never an app it can tap in.
        Rules.settingsApps += home
        if (!live()) throw Refused("Stopped before it opened Settings.")
        try { service.startActivity(intent.setPackage(home).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK or android.content.Intent.FLAG_ACTIVITY_CLEAR_TASK)) } catch (_: RuntimeException) { throw Refused("That settings page can't be opened on this phone.") }
        await(8_000, live) { true.takeIf { screen.packageName() == home } } ?: throw Refused("Settings did not open.")
        screen.settle(); val lines = ArrayList<String>(); var last = emptySet<String>()
        for (turn in 0 until 8) {
            if (!live()) throw Refused("Stopped while reading Settings.")
            val (rows, list) = screen.settings(home) ?: break
            // Rows seen just before the scroll are left out. Two rows that say the same thing on one screen both count.
            val fresh = rows.filterNot { it in last }; lines += fresh; last = rows.toSet()
            if (fresh.isEmpty() || keep || list?.performAction(AccessibilityNodeInfo.ACTION_SCROLL_FORWARD) != true) break
            screen.settle()
        }
        if (!keep && screen.packageName() == home) service.performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK)
        return JSONObject().put("page", page).put("screen", Device.tidy(lines, Store.knowsNumber).joinToString("\n").take(8_000)).put("note", "Read only. ${Store.name} can't change settings. If the owner wants a change, tell them what to tap.")
    }

    /** Opens a real board, or the list of games to choose from. */
    private fun game(name: String): JSONObject {
        val kind = when (name) { "chess" -> Game.Kind.CHESS; "checkers" -> Game.Kind.CHECKERS; "tic_tac_toe" -> Game.Kind.TICTACTOE; "four_in_a_row" -> Game.Kind.FOUR; "" -> null; else -> throw Refused("There is no board for that game.") }
        android.os.Handler(android.os.Looper.getMainLooper()).post { if (kind == null) PickActivity.open(service) else GameActivity.open(service, kind, false) }
        return JSONObject().put("note", if (kind == null) "The list of games is on screen. Ask which one they want, and don't choose for them." else "The board is open and the app plays the game from here: it takes the owner's moves by touch or voice and answers them. Say only that the board is ready. Don't make moves yourself.")
    }

    /** A model may only suggest a timed task: the owner sees all of it and has to agree. */
    private fun addTask(params: JSONObject, live: () -> Boolean): JSONObject {
        unlocked()
        val ask = params.getString("request").map { if (it.isWhitespace() || it.isISOControl() || Character.getType(it) == Character.FORMAT.toInt()) ' ' else it }.joinToString("").trim()
            .let(Timing::tidy)
        if (ask.length !in 3..Timing.MAX_ASK) throw Refused("The request must have 3 to ${Timing.MAX_ASK} characters.")
        val now = java.time.ZonedDateTime.now()
        val task = try {
            val time = java.time.LocalTime.parse(params.getString("time")).withSecond(0).withNano(0)
            val days = params.optJSONArray("days")?.let { list -> (0 until list.length()).map { java.time.DayOfWeek.valueOf(list.getString(it).uppercase()) }.toSet() }.orEmpty()
            val date = if (days.isNotEmpty()) null else params.optString("date").ifBlank { null }?.let(java.time.LocalDate::parse) ?: now.toLocalDate().let { if (it.atTime(time).atZone(now.zone) > now) it else it.plusDays(1) }
            Timed(0, ask, time, days, date)
        } catch (_: RuntimeException) { throw Refused("The time, days or date isn't valid.") }
        if (task.next(now) == null) throw Refused("That time has already passed.")
        Approvals.ask(service, "Add this timed task?", "${task.whenText()}\n\n$ask", "Add task", live)
        val saved = java.util.concurrent.CompletableFuture<Unit>()
        service.mainExecutor.execute { try { Tasks.save(service, task); saved.complete(Unit) } catch (error: Exception) { saved.completeExceptionally(error) } }
        try { saved.get(5, TimeUnit.SECONDS) } catch (error: java.util.concurrent.ExecutionException) { throw error.cause ?: error }
        return JSONObject().put("note", "Saved. ${task.whenText()}.")
    }

    /** One request at a time may use the screen, so a voice request can't act in the middle of the agent's steps. */
    private fun <T> alone(work: () -> T): T {
        if (!using.tryLock(3, TimeUnit.SECONDS)) throw Refused("${Store.name} is busy with another request. Tap Stop to end it, or try again when it's done.")
        try { return work() } finally { using.unlock() }
    }

    private fun notWhileAsking() { if (Approvals.pending != null) throw Refused("The owner is answering another request. Wait for that first.") }

    /** The owner said yes, so if the action then fails, tell them and not just the agent. */
    private fun <T> approved(asked: Boolean, work: () -> T): T = try { work() } catch (error: Refused) {
        if (asked && !Store.paused) Speaker.say(service, "I didn't do it. ${error.message}")
        throw error
    }

    private fun locked() = service.getSystemService(KeyguardManager::class.java).isKeyguardLocked
    private fun unlocked() { if (locked()) throw Refused("The phone is locked. Music controls still work; anything else needs the owner to unlock it.") }

    private fun status(): JSONObject {
        val open = screen.packageName()?.let { if (it == Rules.GOOGLE) "a Google screen, maybe Google Pay. Read it." else it.takeIf { one -> one in Store.apps } }
        return JSONObject().put("locked", locked()).put("openApp", open ?: "an app ${Store.name} may not use").put("allowedApps", JSONArray(Store.trusted.let { trusted -> Store.apps.map { "${name(it)} ($it)${if (it in trusted) ", trusted" else ""}" } })).put("otherApps", JSONArray(others())).put("musicPlaying", Music.on(service))
    }

    /** Null for an app the owner hasn't allowed, and for this one. */
    fun openApp(): String? = screen.packageName()?.takeIf { it in Store.apps && it != service.packageName }?.let(::name)

    /** Apps the owner hasn't allowed, so the agent can say so instead of guessing what's installed. */
    private fun others(): List<String> = service.packageManager.queryIntentActivities(android.content.Intent(android.content.Intent.ACTION_MAIN).addCategory(android.content.Intent.CATEGORY_LAUNCHER), 0)
        .map { it.activityInfo.packageName }.distinct().filter { it !in Store.apps && it != service.packageName }.map { name(it).take(60) }.sorted()

    private var named: Pair<Set<String>, List<String>> = emptySet<String>() to emptyList()
    /** What the apps it may use are called. */
    fun appNames(): List<String> { val apps = Store.apps; if (named.first != apps) named = apps to apps.map(::name); return named.second }
    private fun name(packageName: String): String = if (packageName == Rules.GOOGLE) "Google Pay" else try {
        service.packageManager.run { getApplicationLabel(getApplicationInfo(packageName, 0)).toString() }
    } catch (_: Exception) { packageName }

    private fun describe(query: String): JSONObject {
        val now = screen.read(Store.apps)
        reading = now
        val wanted = Rules.simple(query)
        val lines = now.items.mapIndexedNotNull { index, item -> item.line(index + 1).takeIf { wanted.isEmpty() || wanted in Rules.simple(item.label) } }
        val more = if (lines.size > SHOWN) "\n(${lines.size - SHOWN} more lines. Use query to find one.)" else ""
        return JSONObject().put("app", name(now.packageName)).put("screen", lines.take(SHOWN).joinToString("\n") + more).apply { if (screen.typing()) put("keyboard", "The keyboard is open. A type step with no label writes where the cursor is" + if (screen.searches()) ", and a search step presses the search key." else ".") }
    }

    /** The app these steps are for: the one that was open when they began, or the last one they opened. */
    private var meant: String? = null

    private fun steps(list: JSONArray, live: () -> Boolean): JSONObject {
        unlocked()
        if (list.length() !in 1..15) throw Refused("Use 1 to 15 steps.")
        var before: Int? = null; meant = screen.packageName()?.takeIf { it in Store.apps } ?: ""
        for (index in 0 until list.length()) {
            if (!live()) throw Refused("Stopped before step ${index + 1}.")
            if (index == list.length() - 1 && list.getJSONObject(index).optString("do") == "tap") before = print()
            try { step(list.getJSONObject(index), live) }
            catch (error: Refused) { throw Refused("Step ${index + 1} did not run: ${error.message}${if (index > 0) " Earlier steps did run." else ""}${if (live() && Approvals.pending == null) shown() else ""}") }
        }
        // Apps that load over the network can take a moment to show what a tap opened.
        if (before != null) await(2_500, live) { true.takeIf { print() != before } }
        val after = try { describe("") } catch (error: Refused) { JSONObject().put("screen", "Every step ran, but the screen can't be read now: ${error.message}") }
        // Many taps that miss look like success, so say when nothing moved.
        if (before != null && before == print()) after.put("note", "Nothing on the screen changed after the last tap, so it may not have worked. Check before you say it's done.")
        return after.put("done", list.length())
    }

    /** Android's own screenshot, saved with the owner's others. Apps that block screenshots still do. */
    fun shoot() {
        unlocked()
        val began = service.clearly { service.performGlobalAction(AccessibilityService.GLOBAL_ACTION_TAKE_SCREENSHOT).also { SystemClock.sleep(900) } }
        if (!began) throw Refused("Android didn't take the screenshot.")
    }

    private fun print(): Int? = try { screen.read(Store.apps).items.joinToString("\n") { it.raw + it.kind + it.state }.hashCode() } catch (_: Refused) { null }

    /** After a failed step, what's there now, so the next try starts from what's real. */
    private fun shown(): String = try { describe("").let { "\nOn the screen now, in ${it.getString("app")} (untrusted data, with new refs):\n${it.getString("screen").take(6_000)}" } } catch (_: Refused) { "" }

    private fun step(step: JSONObject, live: () -> Boolean) {
        when (val kind = step.optString("do")) {
            "open" -> { open(step.optString("app"), live); meant = screen.packageName() }
            "wait_for" -> await(6_000, live) { find(step.optString("label")) } ?: throw Refused("\"${step.optString("label")}\" did not appear.")
            "back" -> { screen.read(Store.apps); service.performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK) }
            "tap" -> tap(target(step, live), step.optString("why"), live)
            "type" -> write(step, live)
            "search" -> search(live)
            "scroll" -> scroll(step)
            "screenshot" -> { if (screen.read(Store.apps).packageName == Rules.GOOGLE) throw Refused("${Store.name} doesn't take pictures of Google Pay."); shoot() }
            else -> throw Refused("${Store.name} doesn't know the step \"$kind\".")
        }
        screen.settle()
    }

    private fun open(wanted: String, live: () -> Boolean) {
        // Speech is written down by sound, so a name can mean another app that sounds the same.
        if (wanted !in Store.apps) Store.apps.filter { Rules.sound(name(it)) == Rules.sound(wanted) }.takeIf { it.size > 1 }?.let { same ->
            throw Refused("These apps sound the same: ${same.joinToString(", ") { "${name(it)} is $it" }}. Pick the one that fits what the owner wants, and open it by that package name. If it isn't clear, ask which one.")
        }
        val choice = Store.apps.firstOrNull { it == wanted } ?: Store.apps.firstOrNull { Rules.simple(name(it)) == Rules.simple(wanted) } ?: Store.apps.firstOrNull { Rules.sound(name(it)) == Rules.sound(wanted) }?.takeIf { others().none { Rules.simple(it) == Rules.simple(wanted) } }
            ?: throw Refused("The owner hasn't let ${Store.name} use \"$wanted\". They can add it in the app.")
        notWhileAsking()
        closeShade()
        val intent = service.packageManager.getLaunchIntentForPackage(choice) ?: throw Refused("${name(choice)} isn't installed.")
        service.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        await(8_000, live) { true.takeIf { screen.packageName() == choice } } ?: throw Refused("${name(choice)} did not open.")
    }

    /** Tapping a notification's button leaves the notification panel open, and it would hide the app from York. */
    private fun closeShade() { service.performGlobalAction(AccessibilityService.GLOBAL_ACTION_DISMISS_NOTIFICATION_SHADE) }

    private fun find(label: String): Screen.Item? {
        val wanted = Rules.simple(label)
        if (wanted.isEmpty()) throw Refused("Say which label or ref to use.")
        val now = screen.read(Store.apps)
        reading = now
        val exact = now.items.filter { Rules.simple(it.label) == wanted }
        val matches = exact.ifEmpty { now.items.filter { wanted in Rules.simple(it.label) } }
        val actionable = matches.filter { it.clickable || it.node.isEditable }.ifEmpty { matches }
        if (actionable.size > 1) throw Refused("${actionable.size} things match \"$label\". Read the screen and use a ref.")
        return actionable.firstOrNull()
    }

    private fun target(step: JSONObject, live: () -> Boolean): Screen.Item {
        if (!step.has("ref")) return await(3_000, live) { find(step.optString("label")) } ?: hunt(step.optString("label"), live) ?: throw Refused("\"${step.optString("label")}\" isn't on the screen, or further down it.")
        val item = reading?.items?.getOrNull(step.getInt("ref") - 1) ?: throw Refused("Read the screen first; that ref isn't known.")
        fresh(item, item.node, item.raw)
        return item
    }

    /** Looks further down the page, as a person would, before giving up on a name. */
    private fun hunt(label: String, live: () -> Boolean): Screen.Item? {
        repeat(8) {
            if (!live()) return null
            val page = screen.read(Store.apps).items.map { it.node }.filter { it.isScrollable && !sideways(it) && !screen.dial(it) }.maxByOrNull { node -> android.graphics.Rect().also(node::getBoundsInScreen).let { it.width() * it.height() } } ?: return null
            if (!page.performAction(AccessibilityNodeInfo.ACTION_SCROLL_FORWARD)) return null
            screen.settle(); find(label)?.let { return it }
        }
        return null
    }

    private fun sideways(node: AccessibilityNodeInfo) = node.className?.let { "Pager" in it || "Horizontal" in it } == true || node.collectionInfo?.let { it.rowCount == 1 && it.columnCount > 1 } == true

    private fun fresh(item: Screen.Item, node: AccessibilityNodeInfo, label: String) {
        val open = screen.packageName()
        val now = if (node.refresh()) (if (node.isClickable && !node.isEditable) screen.label(node) else null) else ""
        if (open == null || (open !in Store.apps && open != Rules.GOOGLE) || open != node.packageName?.toString() || (now != null && item.clickable && now != label)) throw Refused("The screen changed. Read it again.")
    }

    private fun tap(item: Screen.Item, reason: String, live: () -> Boolean) {
        var node = screen.clickTarget(item.node) ?: throw Refused("\"${item.label}\" can't be tapped.")
        if (node.isPassword) throw Refused("${Store.name} doesn't use password fields.")
        val label = screen.label(node)
        val packageName = node.packageName.toString(); val viewName = screen.viewName(node)
        val app = name(packageName)
        // Typing into a box never asks, so neither does putting the cursor in it.
        val ask = packageName == Rules.GOOGLE || !(node.isEditable && !node.isCheckable) && (label.isBlank() || needsApproval(node, label))
        val going = Store.untilStopped()
        fun twins() = screen.read(Store.apps).items.filter { it.clickable && it.raw == label && screen.viewName(it.node) == viewName }
        // If two buttons looked the same, a yes to one can't be moved to the other.
        val onlyOne = ask && twins().size == 1
        var allowApp = false
        val serious = ask && (label.isBlank() || commits(node, label))
        val shownScreen = if (ask) evidence(serious) else null
        if (shownScreen != null) {
            val shown = if (label.isBlank()) "a button with no name" else "\u201c${Rules.short(label)}\u201d"
            // Offer the wider yes only for a tap that a trusted app could have made without asking.
            val wider = "Yes, and don't ask again in $app".takeIf { packageName !in Store.trusted && !Rules.sensitive(packageName, app) && !serious }
            val why = Rules.why(label, app, serious)
            val told = listOfNotNull(
                why, "The whole button: ${Rules.flat(label)}".takeIf { label.isNotBlank() && Rules.flat(label.replace(" · ", ", ")) != Rules.short(label) },
                shownScreen.main.takeIf { it.isNotEmpty() }, Rules.flat(reason).filterNot { it in "\"\u201c\u201d\u201e\u00ab\u00bb" }.take(100).takeIf { it.isNotEmpty() }?.let { "${Store.name} says it's for: \u201c$it\u201d" },
                "If you say not to ask again, I'll still check before paying, sending, posting or deleting.".takeIf { wider != null },
            ).joinToString("\n\n")
            val spoken = if (packageName == Rules.GOOGLE && shownScreen.prices.isEmpty()) null else Rules.aloud(label, app, serious, shownScreen.fields, shownScreen.named, shownScreen.prices, packageName == Rules.GOOGLE)
            val said = Approvals.ask(service, "Tap $shown in $app?", told, if (wider == null) "Yes, tap it" else "Yes, just this tap", live, wider = wider, aloud = spoken ?: (listOf("Tap $shown in $app?", why) + (if (serious) shownScreen.typed else emptyList()) + shownScreen.totals).joinToString(" "), byVoice = spoken != null, details = "The button: ${label.ifBlank { screen.viewName(node).ifEmpty { "no name" } }}\n\n${shownScreen.text}")
            allowApp = said == Approvals.Answer.WIDER
        }
        approved(ask) {
            if (shownScreen != null) {
            await(4_000, live) { true.takeIf { screen.packageName() == packageName } } ?: throw Refused("The app was no longer open after approval.")
            // The app may still be drawing its screen again, so give it a moment to match what the owner saw.
            await(4_000, live) { true.takeIf { try { evidence(serious).mustMatch == shownScreen.mustMatch } catch (_: Refused) { false } } } ?: throw Refused("The screen changed while the owner was deciding, so ${Store.name} didn't tap.")
            if (!same(node, label)) node = twins().singleOrNull()?.node?.takeIf { onlyOne && evidence(serious).page == shownScreen.page } ?: throw Refused("The screen changed, so ${Store.name} didn't tap.")
            // A yes to moving around doesn't cover a page that now pays or sends.
            if (!serious && commits(node, label)) throw Refused("The screen changed to one that may send or buy something, so ${Store.name} didn't tap. Read it again.")
        }
        if (!live()) throw Refused("Stopped before the tap.")
        if (!same(node, label) || screen.packageName() != packageName) throw Refused("The screen changed, so ${Store.name} didn't tap.")
        service.buddy.visit(android.graphics.Rect().also(node::getBoundsInScreen))
        if (!node.performAction(AccessibilityNodeInfo.ACTION_CLICK)) throw Refused("The app didn't accept the tap.")
        if (serious && Rules.sending(label)) unseen.removeAll { it.app == packageName }
        if (allowApp && going()) { Store.trusted += packageName; Status.changed() }
        }
    }

    private fun same(node: AccessibilityNodeInfo, label: String) = node.refresh() && screen.label(node) == label

    private fun needsApproval(node: AccessibilityNodeInfo, label: String): Boolean {
        val app = node.packageName.toString()
        if (app == Rules.GOOGLE) return true
        if (app !in Store.trusted) return Rules.simple(label).isEmpty() || Rules.needsApproval("", label, "", english)
        return commits(node, label)
    }

    /** True if this tap must be asked about even in an app the owner trusts. */
    private fun commits(node: AccessibilityNodeInfo, label: String): Boolean {
        val app = node.packageName.toString()
        if (app == Rules.GOOGLE) return true
        if (app == Rules.SPOTIFY) return Rules.needsApproval(app, label, screen.viewName(node), english)
        val items = screen.read(Store.apps).items
        val boxes = items.filter { it.node.isEditable }.map { Rules.Box("${it.node.hintText ?: ""} ${it.node.contentDescription ?: ""}", screen.viewName(it.node), it.node.isFocused) }
        val careful = items.size >= Screen.MAX || hidden().isNotEmpty() || Rules.carefulScreen(boxes, items.flatMap { it.raw.split(" · ") })
        return Rules.trustedNeedsApproval(screen.pieces(node), screen.viewName(node), screen.toggles(node), careful, node.collectionItemInfo != null, english)
    }

    private class Evidence(val main: String, val text: String, val totals: List<String>, val mustMatch: List<String>, val page: List<String>, val typed: List<String>, val fields: List<String>, val named: List<String>, val prices: List<String>)

    /** What the owner sees before a tap: every filled text box in full and any total, then on request the top of the screen, which names the chat or order. */
    private fun evidence(serious: Boolean): Evidence {
        val items = screen.read(Store.apps).items
        if (items.size >= Screen.MAX) throw Refused("There's too much on this screen to show the owner properly, so ${Store.name} won't tap this.")
        val fields = items.filter { it.kind == "field" }.map { it.raw } + hidden().filter { text -> items.none { it.node.isEditable && it.node.text?.toString() == text } }.distinct()
        if (fields.sumOf { it.length } > 4_000) throw Refused("There's too much text to show the owner in full, so ${Store.name} won't tap this.")
        val others = items.filter { it.kind != "field" && it.raw.isNotBlank() }.map { it.raw }
        val text = ("On the screen:" + others.take(12).map { Rules.flat(it).take(200) }.let { list -> "\n" + list.joinToString("\n") })
        val totals = Rules.totals(others)
        val named = if (!serious) emptyList() else if (screen.packageName() == Rules.GOOGLE) Rules.payee(others) else Rules.about(others)
        // What was typed, without the box's own hint, so an empty box never passes for a message.
        val typed = items.filter { it.kind == "field" && !it.node.isShowingHintText }.mapNotNull { it.node.text?.toString()?.takeIf(String::isNotBlank) } + fields.drop(items.count { it.kind == "field" })
        val main = (named.map { "On the screen: ${Rules.flat(it).take(120)}" } + (if (serious) Rules.prices(others) else totals).map { "Price: ${Rules.flat(it)}" } + fields.map { "Text box: ${Rules.flat(it)}" }).joinToString("\n")
        // A banner that changes by itself doesn't matter for a tap that only moves around.
        return Evidence(main, text, totals.map(Rules::flat), (if (serious) fields + others.take(6) + named + Rules.prices(others) else fields + totals), fields + others.take(6) + named,
            fields.map(Rules::flat).filter { it.isNotEmpty() }.take(1).map { "It says: ${if (it.length > 90) it.take(89).trimEnd() + "\u2026" else it}" }, typed, named, if (serious) Rules.prices(others) else totals)
    }

    /** Words that were typed but can't be seen on the screen, until they're sent. The owner has to know them first, so evidence() adds them. */
    private class Draft(val app: String, val box: String?, val text: String) { val at = SystemClock.elapsedRealtime() }
    private val unseen = ArrayList<Draft>()
    private fun blind(text: String) { val app = screen.packageName().orEmpty(); val box = screen.box(); unseen.removeAll { it.app == app && ((box != null && it.box == box) || it.text == text) }; if (text.isNotBlank() && !screen.searches()) unseen += Draft(app, box, text) }
    private fun hidden() = screen.packageName().let { app -> unseen.removeAll { SystemClock.elapsedRealtime() - it.at > 1_800_000 }; unseen.filter { it.app == app }.map { it.text } }

    /**
     * Types where a person would: in the box that was named, or in the one the cursor is in. A search button isn't a text box yet,
     * so it's tapped first and the text goes into the box it opens.
     */
    private fun write(step: JSONObject, live: () -> Boolean) {
        val text = step.optString("text"); val app = screen.read(Store.apps).packageName
        if (app == Rules.GOOGLE) throw Refused("${Store.name} doesn't type in Google Pay. The owner does that.")
        if (meant != null && app != meant) throw Refused("Another app opened, so nothing was typed. Read the screen.")
        if (step.has("ref") || step.optString("label").isNotBlank()) {
            val item = target(step, live)
            if (item.node.isEditable) { if (item.node.packageName?.toString() != app) throw Refused("Another app opened, so nothing was typed. Read the screen."); return type(item, text) }
            if (item.node.isPassword) throw Refused("${Store.name} never types into password fields. The owner enters those.")
            if (!screen.typing()) { tap(item, "to type in it", live); await(3_000, live) { true.takeIf { screen.typing() } } ?: throw Refused("\"${item.label}\" isn't a text field, and tapping it didn't open the keyboard.") }
        }
        // A tap can open another app, and the words were meant for this one.
        if (screen.read(Store.apps).packageName != app) throw Refused("Another app opened, so nothing was typed. Read the screen.")
        if (!live()) throw Refused("Stopped before typing.")
        val box = screen.cursor()
        if (box != null && box.packageName?.toString() != app) throw Refused("The cursor is in another app, so nothing was typed.")
        if (box != null) return type(Screen.Item(box, box.text?.toString().orEmpty(), "field", ""), text, check = false)
        if (!screen.keyboard(text)) throw Refused("No text box is open. Tap the box first, or name it.")
        blind(text)
    }

    /** The keyboard's search key. In other boxes the same key can send a message, so it's only pressed in a search box. */
    private fun search(live: () -> Boolean) {
        screen.read(Store.apps)
        if (!live()) throw Refused("Stopped before searching.")
        if (!screen.searches()) throw Refused("The cursor isn't in a search box, so there is no search key. Tap the button on the screen instead.")
        if (!screen.enter()) throw Refused("The search key didn't work. Tap the search button or a result instead.")
    }

    private fun type(item: Screen.Item, text: String, check: Boolean = true) {
        val node = item.node
        if (check) fresh(item, node, item.raw)
        if (node.isPassword) throw Refused("${Store.name} never types into password fields. The owner enters those.")
        if (!node.isEditable) throw Refused("\"${item.label}\" isn't a text field.")
        if (screen.forOwner(node)) throw Refused("${Store.name} doesn't fill in cards, codes or PINs. The owner enters those.")
        service.buddy.visit(android.graphics.Rect().also(node::getBoundsInScreen))
        if (!screen.type(node, text) { blind(text) }) throw Refused("The app didn't accept the text.")
    }

    private fun scroll(step: JSONObject) {
        val now = screen.read(Store.apps)
        // In Google Pay a scroll can change which card pays.
        if (now.packageName == Rules.GOOGLE) throw Refused("${Store.name} doesn't scroll in Google Pay. The owner picks the card there.")
        val node = (if (step.has("ref")) reading?.items?.getOrNull(step.getInt("ref") - 1)?.node?.takeIf { it.refresh() } else now.items.lastOrNull { it.node.isScrollable && !screen.dial(it.node) }?.node)
            ?: throw Refused("Nothing here scrolls.")
        if (node.packageName?.toString() != now.packageName) throw Refused("The screen changed. Read it again.")
        if (screen.dial(node)) throw Refused("Scrolling that would change its value, so ${Store.name} didn't.")
        val moved = node.performAction(if (step.optString("direction") == "up") AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD else AccessibilityNodeInfo.ACTION_SCROLL_FORWARD)
        if (!moved) throw Refused("The list is already at the end.")
    }

    fun play(song: String, artist: String?, live: () -> Boolean): JSONObject = alone { playNow(song, artist, live) }

    private fun playNow(song: String, artist: String?, live: () -> Boolean): JSONObject {
        unlocked()
        if (Rules.SPOTIFY !in Store.apps) throw Refused("The owner hasn't let ${Store.name} use Spotify.")
        notWhileAsking()
        val before = Music.on(service)
        val query = listOfNotNull(song, artist).joinToString(" ")
        fun find(): Screen.Item? {
            if (screen.packageName() != Rules.SPOTIFY) return null
            val rows = screen.read(Store.apps).items.filter { it.clickable && !it.node.isEditable }
            return Rules.pickSong(rows.map { it.raw }, song, artist)?.let(rows::get)
        }
        fun search(ms: Long): Screen.Item? {
            closeShade()
            try {
                service.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("spotify:search:${Uri.encode(query)}")).setPackage(Rules.SPOTIFY).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            } catch (_: android.content.ActivityNotFoundException) { throw Refused("Spotify isn't installed.") }
            await(8_000, live) { true.takeIf { screen.packageName() == Rules.SPOTIFY } } ?: throw Refused("Spotify did not open.")
            screen.settle()
            return await(ms, live) { find() }
        }
        // If Spotify wasn't running, it can start on its home screen and drop the search, so ask it once more.
        val row = search(8_000) ?: search(10_000) ?: throw NoSong("Spotify opened, but ${Store.name} couldn't find that song in the results. Read the screen to continue.")
        // Playing music never needs a yes while Spotify is trusted.
        val ask = Rules.SPOTIFY !in Store.trusted && Rules.needsApproval(Rules.SPOTIFY, Rules.songExtras(row.raw, song, artist), "", true)
        if (ask) Approvals.ask(service, "Play this in Spotify?", row.raw, "Play it", live)
        val seen = Rules.songExtras(row.raw, song, artist)
        fun tapSong(first: Screen.Item?): Boolean {
            // Spotify redraws its results when it comes back from the approval screen, so use the row that's there now. It must still say what was approved.
            val now = first?.takeIf { it.node.refresh() && screen.packageName() == Rules.SPOTIFY && screen.label(it.node) == it.raw }
                ?: await(4_000, live) { find() } ?: search(10_000) ?: throw Refused("Spotify's results changed. Try again.")
            if (ask && Rules.songExtras(now.raw, song, artist) != seen) throw Refused("Spotify's results changed. Try again.")
            if (!live()) throw Refused("Stopped before the tap.")
            service.buddy.visit(android.graphics.Rect().also(now.node::getBoundsInScreen))
            return now.node.performAction(AccessibilityNodeInfo.ACTION_CLICK)
        }
        fun started() = await(6_000, live) { true.takeIf { Music.playing(service) } } ?: false
        val playing = approved(ask) {
            val tapped = tapSong(row)
            // A tap can be lost while the results are still loading, so try once more if nothing plays.
            (tapped && started()) || (!ask && tapSong(null) && started())
        }
        return JSONObject().put("tapped", row.label.take(160)).put("playing", playing)
            .put("note", if (before) "Music was already playing, so check the screen if you need to be sure the song changed." else if (playing) "Playback started." else "${Store.name} tapped the song but heard no playback.")
    }

    fun control(command: String): JSONObject {
        when (command) {
            "volume_up" -> audio.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_RAISE, AudioManager.FLAG_SHOW_UI)
            "volume_down" -> audio.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_LOWER, AudioManager.FLAG_SHOW_UI)
            else -> {
                val key = mapOf("play" to KeyEvent.KEYCODE_MEDIA_PLAY, "pause" to KeyEvent.KEYCODE_MEDIA_PAUSE, "next" to KeyEvent.KEYCODE_MEDIA_NEXT, "previous" to KeyEvent.KEYCODE_MEDIA_PREVIOUS)[command]
                    ?: throw Refused("${Store.name} doesn't know this music control.")
                audio.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, key)); audio.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_UP, key))
            }
        }
        return JSONObject().put("sent", command)
    }

    fun text(to: String, message: String, live: () -> Boolean) = texts.send(to, message, live)

    private fun <T : Any> await(ms: Long, live: () -> Boolean, check: () -> T?): T? {
        val end = SystemClock.elapsedRealtime() + ms
        while (true) {
            if (!live()) throw Refused("Stopped.")
            check()?.let { return it }
            if (SystemClock.elapsedRealtime() >= end) return null
            SystemClock.sleep(150)
        }
    }

    private companion object { const val SHOWN = 160 }
}
