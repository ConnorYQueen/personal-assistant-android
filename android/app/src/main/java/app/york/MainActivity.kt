package app.york

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import java.util.concurrent.Executors

/** The conversation, kept in memory only so it survives a screen redraw but not a restart. */
object Chat {
    class Line(val fromYou: Boolean, @Volatile var text: String) { var photos: List<android.graphics.Bitmap> = emptyList() }
    val lines = ArrayList<Line>()
    private val work = Executors.newSingleThreadExecutor { Thread(it, Approvals.VOICE) }
    private val later = Executors.newSingleThreadExecutor { Thread(it, Approvals.TIMED) }

    fun add(fromYou: Boolean, text: String) = Line(fromYou, text).also { lines.add(it); if (lines.size > 60) lines.removeAt(0); Status.changed() }

    /** Not answers to read out: the request became part of another one. */
    const val JOINED = "Added to what I'm already doing."
    private const val REPLACED = "Changed to your newer request."
    /** Music buttons don't wait behind whatever else is running. */
    private val now = Executors.newSingleThreadExecutor { Thread(it, Approvals.VOICE) }
    private val running = java.util.concurrent.CopyOnWriteArrayList<String>()
    private const val WORKING = "Working on it…"
    val busy: Boolean get() = running.isNotEmpty()
    private val looking = Executors.newSingleThreadExecutor()
    /** Timers and the like never wait behind a web search. */
    private val small = Executors.newSingleThreadExecutor()
    /** Gives up on whatever is running, quietly. Call on the main thread. */
    fun abandon() { Store.drop(); Local.drop(); Approvals.cancel(); YorkService.current?.link?.forget(all = false); running.clear(); YorkService.stateChanged() }
    /** Counts requests for music, to tell whether a question started the music or something else did. */
    private val sounds = java.util.concurrent.atomic.AtomicInteger()
    private val songs = java.util.concurrent.atomic.AtomicInteger()

    /** Call on the main thread. aloud: it was spoken, so a reply may be too. */
    fun handle(context: Context, heard: String, aloud: Boolean = false) {
        val app = context.applicationContext
        val mine = add(true, heard)
        ListenService.settle()
        val service = YorkService.current ?: return Unit.also { add(false, "Turn on Personal Assistant in Accessibility first. You'll find it in Settings.") }
        val asked = Rules.request(heard, Store.name, Store.wakeWord)
        // Right after something was saved, "forget that" is about the note.
        if (Rules.callsOff(asked) && !Store.paused && !(!busy && !service.busy && Memory.command(asked) == Memory.Command.ForgetLast)) return callOff(app, service)
        Smalltalk.correction(asked)?.let { Stats.wrong(it) }
        val spoken = Rules.understand(heard, Store.name, Store.wakeWord).let { if (it is Spoken.Ask) quickSong(asked) ?: it else it }
        if (spoken == Spoken.Stop && Handy.hushed(app)) return answer(app, "Stopped.", aloud = false)
        if (spoken == Spoken.Stop) { YorkService.stopEverything(); service.actions.control("pause"); add(false, "${Store.name} has stopped. Tap Let ${Store.name} work again when you're ready."); return }
        // With a photo attached, the question is about the photo, whatever else its words could mean. Music buttons still work.
        if (Photos.showing && (Photos.picked.isNotEmpty() || Photos.opening > 0) && Trial.running == null && (spoken is Spoken.Ask || spoken is Spoken.Text)) return aboutPhotos(app, service, mine, heard, asked, aloud)
        if (!Store.paused && !app.getSystemService(android.app.KeyguardManager::class.java).isDeviceLocked) {
            Games.find(asked, Games.screen?.game, Games.screen?.mine ?: 1)?.let { return game(app, service, it, heard, asked, aloud) }
            if (Errand.background(asked)) return answer(app, service.buddy.errand(true, background = true), aloud = false)
            Errand.find(asked)?.let { return answer(app, service.buddy.errand(it), aloud = false) }
            Look.command(asked, Store.look)?.let { Store.look = it; service.buddy.cheer(); return answer(app, "Ta-da! How do I look?", aloud = false) }
        }
        val memory = if (spoken is Spoken.Ask) Memory.command(asked) else null
        if (memory == null && !Store.paused && !app.getSystemService(android.app.KeyguardManager::class.java).isDeviceLocked && Timing.reminder(asked) == null && Trial.running == null) HeadsUp.did(app, asked)
        val event = if (memory != null) null else Events.parse(asked)
        val handy = if (memory == null && event == null && spoken is Spoken.Ask) Handy.find(asked)?.takeIf { Handy.fits(app, it) } else null
        val timed = if (memory != null || handy != null) null else event ?: try { Timing.parse(asked, java.time.ZonedDateTime.now()) }
            catch (error: Refused) { add(false, error.message!!); Speaker.say(app, error.message!!); return }
        val locked = { app.getSystemService(android.app.KeyguardManager::class.java).isDeviceLocked }
        if (handy != null && !Store.paused && Handy.may(handy, locked())) {
            val began = locked()
            // A reply waits for the owner's yes, which mustn't hold up other answers.
            if (handy is Handy.Do.Reply) { val one = Stats.begin(asked, Stats.Kind.TASK, Stats.PHONE); return kotlin.concurrent.thread(name = Approvals.VOICE) { val live = Store.untilDropped(); var ok = true
                val answer = try { service.working { Handy.run(app, handy, live) } } catch (error: Refused) { ok = false; error.message!! } catch (error: Exception) { ok = false; "Something went wrong (${error.javaClass.simpleName})." }
                one.first(); one.close(ok, answer, live())
                android.os.Handler(android.os.Looper.getMainLooper()).post { add(false, answer); if (live()) Speaker.say(app, answer) }
            }.let { } }
            return lookUp(app, service, asked, aloud, wait = handy == Handy.Do.Home || handy == Handy.Do.Work, pool = small, may = { !locked() || (began && Handy.may(handy, true)) || Handy.may(handy, true) }) { live -> Handy.run(app, handy, live) }
        }
        if (spoken is Spoken.Play && locked() && !Store.paused) return lookUp(app, service, asked, aloud, wait = true, { true }) { live -> Notices.playLocked(app, spoken.song, spoken.artist, live) }
        if (spoken is Spoken.Ask && timed == null && memory == null && handy == null && !Store.paused) {
            val began = locked(); val found = Quick.find(asked)
            if (found != null && Quick.may(app, found.what, began)) {
                // If the phone locks before the answer, that answer was meant for the owner only.
                val may = { !locked() || began || found.what == Quick.What.TIME || found.what == Quick.What.DATE }
                if (found.what == Quick.What.CALLER && Calls.allowed(app)) return caller(app, service, asked, aloud, may)
                return lookUp(app, service, asked, aloud, wait = found.what in setOf(Quick.What.WEATHER, Quick.What.WHERE, Quick.What.RUNDOWN), may) { Quick.answer(app, found) }
            }
            if (began && found?.what != Quick.What.CALLER && Lookup.kind(asked) in Store.whileLocked) return lookUp(app, service, asked, aloud, wait = true, { true }) { live -> Lookup.answer(app, asked, live) { text, going -> service.brain.lookUp(text, going) } }
        }
        if (!locked()) Quick.forget()
        val explain = if (spoken is Spoken.Ask && timed == null && memory == null && handy == null && !Store.paused && !locked() && Status.canThink) Explain.find(asked) else null
        if (explain != null) return if (Store.direct) lookUp(app, service, asked, aloud, wait = true, { !locked() }) { live -> Explain.answer(service, explain, live) } else start(app, service, Spoken.Ask(Explain.request(explain), own = false), heard, asked, aloud)
        val jots = timed != null && timed.event == null && Timing.reminder(timed.ask) != null && Lookup.Kind.NOTES in Store.whileLocked
        if ((spoken is Spoken.Text || spoken is Spoken.Ask || timed != null) && !jots && context.getSystemService(android.app.KeyguardManager::class.java).isDeviceLocked) {
            // Anyone nearby can speak to a locked phone, so it must not give away contacts or pass requests to the agent.
            val answer = Lookup.LOCKED
            add(false, answer); Speaker.say(app, answer); return
        }
        if (Store.paused) { add(false, "${Store.name} is stopped. Tap Let ${Store.name} work again first."); return }
        if (memory != null) return lookUp(app, service, asked, aloud, wait = false, { !locked() }) { live ->
            Memory.run(memory, if (Store.direct && Store.modelReady) { text -> service.brain.write(Memory.RESTYLE, text, live) } else null)
        }
        if (timed != null) {
            val answer = try { Tasks.save(app, timed).let { "OK. ${it.whenText()}: ${it.ask}." + it.problem() + (it.event?.let { event -> Events.trouble(app, event) }.orEmpty()) + if (Setup.has(app, Manifest.permission.POST_NOTIFICATIONS)) "" else " Allow notifications in Settings under Alerts, so I can tell you about it." } } catch (error: Refused) { error.message!! }
            add(false, answer); Speaker.say(app, answer); return
        }
        if (Rules.asksProgress(asked)) {
            val answer = if (running.isEmpty()) "I'm not working on anything right now." else "I'm still working on: ${running.joinToString(", and ")}."
            // The request itself can hold private words, so a locked phone never gets this far with one.
            add(false, answer); Speaker.say(app, answer); return
        }
        val chat = smallTalk(app, service, spoken, asked)
        // Chat that stays on the phone isn't kept for the online model to learn from.
        if (spoken is Spoken.Ask && Trial.running == null && !chat) learn(service, asked)
        start(app, service, spoken, heard, asked, aloud, chat = chat)
    }

    /** Until the question can go out, the photos stay where the owner put them. */
    private fun aboutPhotos(app: Context, service: YorkService, mine: Line, heard: String, asked: String, aloud: Boolean) {
        if (app.getSystemService(android.app.KeyguardManager::class.java).isDeviceLocked) return answer(app, Lookup.LOCKED, aloud = false)
        if (Store.paused) { add(false, "${Store.name} is stopped. Tap Let ${Store.name} work again first."); return }
        if (!Status.canThink) return answer(app, if (Status.ready || Store.direct) "I need a model that can see before I can look at photos. You can choose one in Settings, under Setup." else "I'm not connected right now, so I can't look at that yet. Try again in a moment.", aloud = false)
        // The question goes out by itself once they're open. If none of them opens, that has been said already.
        if (Photos.opening > 0) { val live = Store.untilDropped(); return Photos.whenOpen { if (live() && Photos.picked.isNotEmpty()) aboutPhotos(app, service, mine, heard, asked, aloud) } }
        val photos = Photos.take(); mine.photos = photos.map { it.small }
        start(app, service, Spoken.Ask(heard.trim()), heard, asked, aloud, photos = photos)
    }

    private fun learn(service: YorkService, asked: String) { looking.execute { Memory.heard(asked) }; service.learnLater() }

    /** Whether the model on the phone answers. What's said while something else runs, or after the online model asked something, is meant for that. */
    private fun smallTalk(app: Context, service: YorkService, spoken: Spoken, asked: String): Boolean {
        if (!Store.local || spoken !is Spoken.Ask || Trial.running != null || busy || service.busy || Approvals.pending != null || waited > android.os.SystemClock.elapsedRealtime()) return false
        if (!Smalltalk.fits(asked, Local.talking, service.actions.appNames())) return false
        if (!Local.ready) Local.warm(app)
        return Local.ready || Local.coming
    }

    private var talked = 0L
    /** "Got it" opens a conversation, and only if the answer isn't there right away. After that the owner knows it's listening, so it stays quiet unless something takes really long. */
    private fun reassure(app: Context, waiting: () -> Boolean) {
        val now = android.os.SystemClock.elapsedRealtime(); val again = talked > 0 && now - talked < TALK_MS; talked = now
        android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({
            if (waiting() && !ListenService.attending && !Speaker.speaking && Approvals.pending == null) if (again) Speaker.say(app, "Still working on it.") else Speaker.ack(app)
        }, if (again) LONG_MS else SOON_MS)
    }
    private const val SOON_MS = 1_500L
    /** The online model asked something, so until then a reply is meant for it. */
    private var waited = 0L
    private const val TALK_SOON_MS = 2 * 60_000L
    /** The last of the chat with the model on the phone, so the online one can follow when it takes over. */
    private val chatted = ArrayDeque<String>()
    private fun chatted(): String = (if (Local.talking && chatted.isNotEmpty()) "Just before this, in small talk: " + chatted.joinToString(" ") else "").also { chatted.clear(); Local.over() }
    private const val LONG_MS = 12_000L
    private const val TALK_MS = 5 * 60_000L

    private fun answer(app: Context, text: String, aloud: Boolean) { add(false, text); Speaker.say(app, text); if (aloud) ListenService.follow(true) }

    private fun game(app: Context, service: YorkService, said: Games.Said, heard: String, asked: String, aloud: Boolean) = when (said) {
        Games.Said.Which -> { PickActivity.open(service); answer(app, "Sure! You pick: chess, checkers, tic-tac-toe or four in a row on a board" + (if (Status.canThink) ", or twenty questions or trivia out loud" else "") + ". Which one?", aloud) }
        is Games.Said.Start -> { add(false, "Let's play ${said.kind.label.lowercase()}."); GameActivity.open(service, said.kind, aloud) }
        is Games.Said.Talk -> if (Status.canThink) start(app, service, Spoken.Ask(said.ask), heard, asked, aloud) else answer(app, "I need a model for that one. Do you want chess, checkers, tic-tac-toe or four in a row instead?", aloud)
        else -> Games.screen?.hear(said) ?: Unit
    }

    /** What the phone knows about the caller comes first, because it may still be ringing. An unknown number is then looked up on the web. */
    private fun caller(app: Context, service: YorkService, asked: String, aloud: Boolean, may: () -> Boolean) {
        val live = Store.untilDropped(); val line = add(false, WORKING)
        val locked = { app.getSystemService(android.app.KeyguardManager::class.java).isDeviceLocked }
        looking.execute {
            val who = Calls.current(app) ?: if (locked()) null else Calls.last(app)
            android.os.Handler(android.os.Looper.getMainLooper()).post {
                if (!live()) { line.text = "Stopped."; Status.changed(); return@post }
                val question = who?.let(Calls::question)?.takeIf { may() && if (locked()) Lookup.Kind.SEARCH in Store.whileLocked else Status.canThink }
                val known = (who?.let(Calls::say) ?: "Nobody is calling.") + if (question != null) " I'll look it up." else ""
                line.text = known; Status.changed(); Speaker.say(app, if (may()) known else "Unlock the phone to see the answer.")
                if (question == null) return@post
                if (locked() || Store.direct) lookUp(app, service, asked, aloud, wait = false, may) { going -> "${service.brain.lookUp(question, going, query = Calls.query(who))} ${Calls.FAKED}" }
                else start(app, service, Spoken.Ask(question, own = false), question, asked, aloud, quiet = true)
            }
        }
    }

    private fun start(app: Context, service: YorkService, spoken: Spoken, heard: String, asked: String, aloud: Boolean, quiet: Boolean = false, chat: Boolean = false, photos: List<Photos.Photo> = emptyList()) {
        val live = Store.untilDropped()
        val before = if (chat) "" else chatted()
        waited = 0
        var line = add(false, WORKING)
        val music = Music.on(app)
        running += asked; YorkService.stateChanged()
        val one = Stats.begin(heard, Stats.Kind.TASK, if (chat) Local.LABEL else if (spoken is Spoken.Ask) Trial.setup else Stats.PHONE)
        if (!quiet && !chat) reassure(app) { live() && line.text == WORKING }
        // A song that isn't found can become a question for the model.
        var asks = spoken is Spoken.Ask
        val songsBefore = if (spoken is Spoken.Play || spoken is Spoken.Music) sounds.incrementAndGet() else sounds.get()
        fun tell(answer: String): Boolean {
            // The phone may have locked since the request, and an answer can quote messages or contacts.
            val private = (asks || spoken is Spoken.Text) && app.getSystemService(android.app.KeyguardManager::class.java).isDeviceLocked
            val at = android.os.SystemClock.elapsedRealtime()
            Speaker.say(app, if (private) "Unlock the phone to see the answer." else answer) { one.spoke(android.os.SystemClock.elapsedRealtime() - at) }
            return !private
        }
        var told = ""
        val show = show@{ answer: String, ok: Boolean, more: Boolean ->
            if (answer == JOINED) one.drop() else { if (answer.isNotBlank()) one.first(); if (!more) one.close(ok, answer, live() && answer != REPLACED) }
            if (!more) { running -= asked; YorkService.stateChanged(); if (ok) service.buddy.cheer() else if (live()) service.buddy.sigh() }
            if (answer.isBlank()) {
                // Whoever asked is waiting to hear something, so silence is never the answer.
                if (!more && (line.text == WORKING || (asks && told.isNotEmpty() && line.text == told))) { line.text = if (!asks) "Done." else if (ok) "I finished, but nothing came back to tell you. Ask me again if you were waiting for an answer." else "That didn't work, and I wasn't told why. Try asking again."; Status.changed(); if (asks && live()) tell(line.text) }
                return@show
            }
            // A report that comes after "I'll check" gets its own line, so both stay readable.
            if (line.text == WORKING || line.text == told) { line.text = answer; Status.changed() } else line = add(false, answer)
            val replies = Rules.wantsReply(answer)
            if (asks && live() && ok && (replies || photos.isNotEmpty()) && one.by != Local.LABEL) waited = android.os.SystemClock.elapsedRealtime() + TALK_SOON_MS
            // Starting the music, or changing it, is answer enough. Talking over it isn't needed.
            val heardIt = ok && !replies && !more && if (asks) !music && sounds.get() == songsBefore && Music.playing(app) && answer.length < 120 else spoken is Spoken.Play || spoken is Spoken.Music
            if (live() && answer != JOINED && answer != REPLACED && !heardIt) {
                val open = answer == told || tell(answer)
                if (open && aloud && asks && ok && (replies || !more)) ListenService.follow(replies)
            }
        }
        val progress = { part: String -> if (live()) { one.first(); told = part; line.text = part; Status.changed(); if (tell(part) && aloud && Rules.wantsReply(part)) ListenService.follow(true) } }
        if (chat) return Local.ask(app, asked) { said ->
            if (!live()) return@ask show("Stopped.", false, false)
            if (said != null) { chatted += "The owner said: $asked You said: $said"; while (chatted.size > 2) chatted.removeFirst(); return@ask show(said, true, false) }
            // It passed the question on, or couldn't answer.
            one.by = Trial.setup; learn(service, asked); reassure(app) { live() && line.text == WORKING }
            perform(service, spoken, live, work, before = chatted(), progress = progress, show = show)
        }
        if (spoken !is Spoken.Play) return perform(service, spoken, live, if (spoken is Spoken.Music) now else work, before = before, photos = photos, progress = progress, show = show)
        // A newer song replaces one that's still being looked for.
        val mine = songs.incrementAndGet()
        val wanted = { live() && songs.get() == mine }
        perform(service, spoken, wanted, work, orElse = Spoken.Ask(heard.trim()).takeIf { spoken.artist == null && Status.canThink }, handed = { asks = true; one.by = Trial.setup }, progress = progress) { answer, ok, more -> show(if (!ok && live() && !wanted()) REPLACED else answer, ok, more) }
    }

    /**
     * Answers without using an app or the agent on the VPS. wait: it may take a moment, so say something if it does.
     * may: whether the answer can still be given, because the phone may lock in the meantime.
     */
    private fun lookUp(app: Context, service: YorkService, asked: String, aloud: Boolean, wait: Boolean, may: () -> Boolean, pool: java.util.concurrent.Executor = looking, find: (() -> Boolean) -> String) {
        val live = Store.untilDropped()
        val line = add(false, WORKING); val one = Stats.begin(asked, Stats.Kind.QUICK, Stats.PHONE)
        running += asked; YorkService.stateChanged()
        if (wait) reassure(app) { live() && line.text == WORKING }
        pool.execute {
            var ok = true
            val answer = try { service.working { find(live) } } catch (error: Refused) { ok = false; error.message!! } catch (error: Exception) { ok = false; "Something went wrong (${error.javaClass.simpleName})." }
            android.os.Handler(android.os.Looper.getMainLooper()).post { running -= asked; YorkService.stateChanged(); line.text = answer; Status.changed(); one.first(); one.close(ok, answer, live()); val at = android.os.SystemClock.elapsedRealtime()
                if (live()) { Speaker.say(app, if (may()) answer else "Unlock the phone to see the answer.") { one.spoke(android.os.SystemClock.elapsedRealtime() - at) }; if (aloud && !app.getSystemService(android.app.KeyguardManager::class.java).isDeviceLocked) ListenService.follow(false) } }
        }
    }

    /** A report whose request this phone no longer remembers, such as after a restart. */
    fun late(context: Context, text: String) {
        val app = context.applicationContext
        add(false, text)
        if (!Store.paused) Speaker.say(app, if (app.getSystemService(android.app.KeyguardManager::class.java).isDeviceLocked) "Unlock the phone to see the answer." else text)
    }

    /** A plain song name goes straight to Spotify, which is several seconds faster than asking a model first. */
    private fun quickSong(asked: String): Spoken.Play? = if (Rules.SPOTIFY in Store.apps) Rules.plainSong(asked) else null

    /** Ends what's running but stays ready, unlike Stop. */
    private fun callOff(app: Context, service: YorkService) {
        val any = running.isNotEmpty() || service.busy || Approvals.pending != null
        Store.drop(); Local.drop(); Approvals.cancel(); service.link.forget(all = false); Speaker.quiet(); running.clear(); YorkService.stateChanged()
        val answer = if (any) "OK, cancelled. Anything already done stays done." else "Nothing is running right now."
        add(false, answer)
        // An approval that is closing silences the voice, so wait for that first.
        android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({ Speaker.say(app, answer) }, if (any) 300 else 0)
    }

    /** Runs a timed task. Call on the main thread; the answer comes back on it too. */
    fun timed(context: Context, task: Timed, wanted: () -> Boolean, done: (String, Boolean) -> Unit) {
        val request = task.ask
        val service = YorkService.current ?: return done("Turn on Personal Assistant in Accessibility first.", false)
        val main = android.os.Handler(android.os.Looper.getMainLooper())
        val line = add(false, "Timed task: $request")
        val spoken = Rules.understand(request).let { if (it == Spoken.Stop) Spoken.Music("pause") else it }
        val one = Stats.begin(request, Stats.Kind.TIMED, if (spoken is Spoken.Ask) Trial.setup else Stats.PHONE)
        val found = if (spoken is Spoken.Ask) Quick.find(request).also { Quick.forget() }?.takeIf { Quick.may(context, it.what, false) } else null
        if (found != null) return later.execute {
            var ok = true
            val answer = try { Quick.answer(context, found) } catch (error: Refused) { ok = false; error.message!! } catch (error: Exception) { ok = false; "Something went wrong (${error.javaClass.simpleName})." }
            one.by = Stats.PHONE; one.first(); one.close(ok, answer, true)
            main.post { line.text = "Timed task: $request\n$answer"; Status.changed(); done(answer, ok) }
        }
        val going = Store.untilStopped(); val parts = ArrayList<String>()
        perform(service, spoken, { going() && wanted() }, later, task.id) { said, ok, more -> main.post {
            if (said.isNotBlank()) parts += said
            // A question can't wait for the end, because the end waits for its answer.
            if (more) { if (Rules.wantsReply(said)) late(context, said); return@post }
            // "I'll check" isn't part of the result once there is one.
            val answer = (if (parts.size > 1) parts.drop(1) else parts).joinToString("\n").ifEmpty { "Done." }
            one.first(); one.close(ok, answer, going() && wanted()); line.text = "Timed task: $request\n$answer"; Status.changed(); done(answer, ok) } }
    }

    private fun perform(service: YorkService, said: Spoken, live: () -> Boolean, on: java.util.concurrent.Executor, task: Int? = null, orElse: Spoken.Ask? = null, before: String = "", photos: List<Photos.Photo> = emptyList(), handed: () -> Unit = {}, progress: (String) -> Unit = {}, show: (String, Boolean, Boolean) -> Unit) {
        val spoken = if (said is Spoken.Ask && !Status.canThink) Rules.song(Rules.request(said.text, Store.name, Store.wakeWord)) ?: said else said
        val ended = "Stopped before it started."
        if (!live()) return show(ended, false, false)
        if (spoken is Spoken.Ask) Now.look(service, spoken.text, before)
        if (spoken is Spoken.Ask && Store.direct) return service.brain.ask(spoken.text, { live() && Store.direct && YorkService.current === service }, joinable = task == null, photos = photos, progress = { part -> android.os.Handler(android.os.Looper.getMainLooper()).post { progress(part) } }) { answer, ok -> show(answer, ok, false) }
        if (spoken is Spoken.Ask) return service.link.ask(spoken.text, task != null, spoken.own, photos, progress, show)
        on.execute {
            // It may have waited behind another request, and Stop ends the ones that are waiting too.
            if (!live()) return@execute show(ended, false, false)
            Approvals.task.set(task)
            var ok = true
            val answer = try {
                service.working { when (spoken) {
                    is Spoken.Music -> { service.actions.control(spoken.command); "Done." }
                    is Spoken.Play -> service.actions.play(spoken.song, spoken.artist, live).also { ok = it.getBoolean("playing") }.getString("note")
                    is Spoken.Text -> service.actions.text(spoken.to, spoken.message, live).getString("note")
                    is Spoken.Ask, Spoken.Stop -> ""
                } }
            } catch (error: NoSong) {
                // Nothing was tapped, so the model can still try to work out what was meant.
                if (orElse != null && live()) return@execute android.os.Handler(android.os.Looper.getMainLooper()).post { handed(); perform(service, orElse, live, on, progress = progress, show = show) }.let {}
                ok = false; error.message!!
            } catch (error: Refused) { ok = false; error.message!! } catch (error: Exception) { ok = false; "Something went wrong (${error.javaClass.simpleName}). Check the phone before trying again." } finally { Approvals.task.remove() }
            show(answer, ok, false)
        }
    }
}

class MainActivity : Activity() {
    private lateinit var ui: Ui
    private lateinit var status: TextView
    private lateinit var dot: View
    private lateinit var stop: View
    private lateinit var notice: LinearLayout
    private lateinit var talk: ImageButton
    private lateinit var caption: TextView
    private lateinit var scroll: ScrollView
    private lateinit var conversation: LinearLayout
    private lateinit var typed: EditText
    private lateinit var strip: LinearLayout
    private var hearing: Hearing? = null
    private var listening = false
    private var heardSoFar = ""
    private lateinit var title: TextView
    private lateinit var stage: Stage
    private var drawn = ""
    private val refresh = { render() }

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        Store.askAgain()
        if (state == null && Welcome.due(this)) startActivity(Intent(this, WelcomeActivity::class.java))
        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        ui = Ui(this)
        val full = LinearLayout.LayoutParams.MATCH_PARENT
        dot = View(this)
        status = ui.text("", 15f, R.color.quiet)
        stop = ui.smallButton("Stop") { YorkService.stopEverything() }.apply { contentDescription = "Stop ${Store.name}" }
        notice = ui.column().apply { setPadding(ui.dp(20), ui.dp(4), ui.dp(20), 0) }
        conversation = ui.column().apply { setPadding(ui.dp(20), ui.dp(16), ui.dp(20), ui.dp(16)) }
        scroll = ScrollView(this).apply { isFillViewport = true; addView(conversation) }
        talk = ui.icon(R.drawable.ic_mic, "Talk to ${Store.name}", R.color.on_accent, R.color.accent) { if (listening) quit() else listen() }.apply {
            scaleType = android.widget.ImageView.ScaleType.FIT_CENTER; val pad = ui.dp(24); setPadding(pad, pad, pad, pad); background = ui.shape(R.color.accent, 44)
        }
        caption = ui.text("", 15f, R.color.quiet).apply { gravity = Gravity.CENTER }
        typed = ui.field("Type a request").apply { maxLines = 4; imeOptions = EditorInfo.IME_ACTION_SEND; setRawInputType(android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_FLAG_CAP_SENTENCES); setOnEditorActionListener { _, action, _ -> (action == EditorInfo.IME_ACTION_SEND).also { if (it) send() } } }
        setContentView(ui.inset(ui.column().apply {
            addView(ui.row().apply {
                setPadding(ui.dp(20), ui.dp(12), ui.dp(12), ui.dp(8))
                addView(android.widget.FrameLayout(context).apply { stage = Stage(context); background = ui.shape(R.color.soft, 18); clipToOutline = true; addView(stage); contentDescription = "Change the character"; setOnClickListener { startActivity(Intent(context, LookActivity::class.java)) } }, ui.size(60, 60, right = 12))
                addView(ui.column().apply {
                    title = ui.text("", 22f, bold = true).apply { maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END }; addView(title)
                    addView(ui.row().apply { addView(dot, ui.size(8, 8, right = 7)); addView(status) })
                }, ui.rest())
                addView(stop)
                addView(ui.icon(R.drawable.ic_settings, "Settings") { startActivity(Intent(context, SettingsActivity::class.java)) }, ui.size(48, 48, left = 4))
            })
            addView(notice)
            addView(scroll, LinearLayout.LayoutParams(full, 0, 1f))
            addView(talk, ui.size(88, 88).apply { gravity = Gravity.CENTER_HORIZONTAL; topMargin = ui.dp(8) })
            addView(caption, ui.wide(top = 8, bottom = 12))
            strip = ui.row().apply { setPadding(ui.dp(16), 0, ui.dp(16), ui.dp(8)); visibility = View.GONE }
            addView(strip)
            addView(ui.row().apply {
                setPadding(ui.dp(16), 0, ui.dp(16), ui.dp(12))
                addView(ui.icon(R.drawable.ic_photo, "Add photos", R.color.accent, R.color.soft) { pick() }, ui.size(52, 52, right = 8))
                addView(typed, ui.rest())
                addView(ui.icon(R.drawable.ic_send, "Send to ${Store.name}", R.color.accent, R.color.soft) { send() }, ui.size(52, 52, left = 8))
            })
        }))
    }

    override fun onResume() { super.onResume(); stage.look = Store.look; drawn = ""; Status.watchers.add(refresh); Photos.showing = true; ListenService.update(this); Local.warm(this); render() }
    override fun onPause() { Photos.showing = false; Status.watchers.remove(refresh); super.onPause() }
    override fun onStop() { quit(); super.onStop() }

    private fun send() {
        val asked = typed.text.toString().trim().ifEmpty { val count = Photos.picked.size + Photos.opening; if (count == 0) return; Photos.question(count) }
        typed.setText(""); Chat.handle(this, asked)
    }

    private fun pick() {
        if (Photos.picked.size + Photos.opening >= Photos.MOST) return android.widget.Toast.makeText(this, "${Photos.MOST} photos is the most at once. Tap one to remove it.", android.widget.Toast.LENGTH_LONG).show()
        try { @Suppress("DEPRECATION") startActivityForResult(Photos.picker(), PICK) } catch (_: android.content.ActivityNotFoundException) { Chat.add(false, "I couldn't find a photo picker on this phone.") }
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(request: Int, result: Int, data: Intent?) { @Suppress("DEPRECATION") super.onActivityResult(request, result, data); if (request == PICK) Photos.chosen(this, result, data) }

    /** What goes along with the next question. Tapping a photo takes it out. */
    private fun attached() {
        val same = strip.tag == Photos.picked to Photos.opening; if (same) return
        strip.tag = Photos.picked to Photos.opening; strip.removeAllViews()
        Photos.picked.forEach { one -> strip.addView(photo(one.small, "Attached photo. Tap to remove it.").apply { setOnClickListener { Photos.remove(one) }
            foregroundGravity = Gravity.TOP or Gravity.END; foreground = getDrawable(R.drawable.ic_remove) }, ui.size(64, 64, right = 8)) }
        if (Photos.opening > 0) strip.addView(ui.text("Opening…", 15f, R.color.quiet))
        strip.visibility = if (strip.childCount == 0) View.GONE else View.VISIBLE
        typed.hint = if (Photos.picked.isEmpty()) "Type a request" else "Ask about ${if (Photos.picked.size == 1) "this photo" else "these photos"}"
    }

    private fun photo(small: android.graphics.Bitmap, says: String) = android.widget.ImageView(this).apply { setImageBitmap(small); contentDescription = says; scaleType = android.widget.ImageView.ScaleType.CENTER_CROP; background = ui.shape(R.color.soft, 16); clipToOutline = true }


    private fun render() {
        val ready = YorkService.current != null && Status.ready && !Store.paused
        status.text = when { Store.paused -> "Stopped"; YorkService.current == null -> "Not turned on"; ready -> "Ready"; else -> Status.note }
        dot.background = ui.shape(if (ready) R.color.good else R.color.warn, 4)
        stop.visibility = if (Store.paused || YorkService.current == null) View.GONE else View.VISIBLE
        caption.text = if (listening) heardSoFar.ifEmpty { "Listening…" } else if (ListenService.state == ListenService.State.ON) "Say \"Hey ${Store.wakeWord}\" or tap to talk" else "Tap to talk"
        title.text = Store.name; stage.look = Store.look
        talk.contentDescription = if (listening) "Stop listening" else "Talk to ${Store.name}"
        attached()
        val left = Setup.left(this)
        val now = "${Store.name} ${Store.paused} $left ${Chat.lines.joinToString("|") { "${it.fromYou}${it.photos.size}${it.text}" }}"
        if (now == drawn) return
        drawn = now
        notice.removeAllViews()
        if (Store.paused) notice("${Store.name} is stopped", "Nothing will run until you turn it back on.", "Let ${Store.name} work again") { Store.resume() }
        else if (left > 0) notice("Finish setting up ${Store.name}", if (left == 1) "1 step left" else "$left steps left", "Continue setup") { startActivity(Intent(this, SettingsActivity::class.java)) }
        conversation.removeAllViews()
        if (Chat.lines.isEmpty()) welcome() else { Chat.lines.forEach(::bubble); scroll.post { scroll.fullScroll(View.FOCUS_DOWN) } }
    }

    private fun notice(title: String, note: String, label: String, action: () -> Unit) = notice.addView(ui.column().apply {
        background = ui.shape(R.color.card, 22, R.color.line); setPadding(ui.dp(18), ui.dp(16), ui.dp(18), ui.dp(18))
        addView(ui.text(title, 18f, bold = true)); addView(ui.text(note, 16f, R.color.quiet), ui.wide(bottom = 14)); addView(ui.button(label, true, action), ui.wide())
    }, ui.wide(top = 4))

    private fun welcome() {
        conversation.gravity = Gravity.CENTER_VERTICAL
        conversation.addView(ui.text("What should ${Store.name} do?", 30f, bold = true), ui.wide(bottom = 6))
        conversation.addView(ui.text("Talk, type, or start with one of these.", 17f, R.color.quiet), ui.wide(bottom = 20))
        listOf("Play Redbone by Childish Gambino" to true, "Skip this song" to true, "Text Sam saying I'm on my way" to false, "Every weekday at 8 AM, remind me to stretch" to false).forEach { (example, ready) ->
            conversation.addView(ui.button(example, false) { if (ready) return@button Chat.handle(this, example); typed.setText(example); typed.setSelection(example.length); typed.requestFocus() }.apply { gravity = Gravity.CENTER_VERTICAL or Gravity.START; textSize = 16f }, ui.wide(bottom = 10))
        }
    }

    private fun bubble(line: Chat.Line) {
        conversation.gravity = Gravity.BOTTOM
        if (line.photos.isNotEmpty()) conversation.addView(ui.row().apply {
            val side = if (line.photos.size == 1) 200 else 76
            line.photos.forEach { addView(photo(it, "Photo you sent"), ui.size(side, side, left = 6)) }
        }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { gravity = Gravity.END; bottomMargin = ui.dp(6) })
        conversation.addView(ui.text(line.text, 17f, if (line.fromYou) R.color.on_accent else R.color.ink).apply {
            background = if (line.fromYou) ui.shape(R.color.accent, 20) else ui.shape(R.color.card, 20, R.color.line)
            setPadding(ui.dp(16), ui.dp(11), ui.dp(16), ui.dp(12)); maxWidth = (resources.displayMetrics.widthPixels * 0.8).toInt(); setTextIsSelectable(true)
        }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { gravity = if (line.fromYou) Gravity.END else Gravity.START; bottomMargin = ui.dp(10) })
    }

    private fun quit() { listening = false; ListenService.busy = false; heardSoFar = ""; hearing?.cancel(); hearing = null; talk.scaleX = 1f; talk.scaleY = 1f; render() }

    private fun listen() {
        if (!Setup.has(this, Manifest.permission.RECORD_AUDIO)) return startActivity(Intent(this, SettingsActivity::class.java))
        if (Store.paused) { Chat.add(false, "${Store.name} is stopped. Tap Let ${Store.name} work again first."); return }
        listening = true; ListenService.busy = true; heardSoFar = ""; render()
        hearing = Hearing(this, { heardSoFar = it; render() }, { rms -> val scale = 1f + rms.coerceIn(0f, 10f) / 60f; talk.scaleX = scale; talk.scaleY = scale }) { heard, problem ->
            quit()
            if (heard.isNotBlank() && Approvals.pending?.question != null && Approvals.hear(this, heard)) {}
            else if (heard.isNotBlank()) Chat.handle(this, heard, aloud = true) else if (problem != null) Chat.add(false, problem)
        }
        // Give the wake phrase listener a moment to let go of the microphone.
        val mine = hearing
        talk.postDelayed({ if (hearing === mine) mine?.start() }, if (ListenService.state == ListenService.State.ON) 250 else 0)
    }

    private companion object { const val PICK = 31 }
}
