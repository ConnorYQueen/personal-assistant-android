package app.york

import android.app.Activity
import android.app.KeyguardManager
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.ScrollView
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException

object Approvals {
    enum class Answer { NO, YES, WIDER }

    /** wider is an optional second way to say yes that covers more than this one request. */
    class Pending(val title: String, val body: String, val yes: String, val from: String, val wider: String?, val details: String?, val question: String?) { @Volatile var repeated = false; val answer = CompletableFuture<Answer>() }

    internal var talking: () -> Boolean = { Speaker.speaking }
    internal var hears: () -> Boolean = { ListenService.attending || ListenService.busy }
    internal var voice: (Context) -> Boolean = ListenService::canAnswer
    /** How long nobody may be listening before the question goes on the screen. */
    internal var silence = 6_000L
    @Volatile var inFront = false
    @Volatile var pending: Pending? = null
        private set

    /** live ends the wait at once on Stop, cancel, expiry or a lost connection. */
    @Synchronized fun ask(context: Context, title: String, body: String, yes: String, live: () -> Boolean, seconds: Long = 90, wider: String? = null, details: String? = null, aloud: String = "$title $body", byVoice: Boolean = true): Answer {
        if (!live()) throw Refused("This request ended before the owner was asked, so nothing was done.")
        val request = Pending(title, body, yes, when (Thread.currentThread().name) { VOICE -> "You asked ${Store.name} for this just now."; TIMED -> "One of your timed tasks asked for this."; else -> "The AI model running ${Store.name} asked for this." }, wider, details, aloud.takeIf { byVoice && Names.say(it, Store.names).length <= 500 && !Store.showsApprovals && voice(context) })
        pending = request; val counted = Stats.asking(); var choice: Boolean? = null; var late = false
        var ended = false
        YorkService.approvalChanged()
        try {
            // Asked out loud and answered out loud. The screen stays as it is, and "needs your answer" can still be tapped to see it.
            if (request.question == null) open(context)
            Speaker.say(context, if (context.getSystemService(KeyguardManager::class.java).isDeviceLocked) "${Store.name} needs your approval." else aloud)
            var tries = 1; var listening = false; var shown = request.question == null; var quiet = SystemClock.elapsedRealtime()
            fun locked() = context.getSystemService(KeyguardManager::class.java).isDeviceLocked
            val end = SystemClock.elapsedRealtime() + seconds * 1_000
            while (true) {
                if (!live()) { ended = !Store.paused; throw Refused("The request was stopped or cancelled, so nothing was done.") }
                if (SystemClock.elapsedRealtime() >= end) { late = true; throw Refused("The owner did not answer on the phone, so nothing was done.") }
                // If it stopped listening without an answer, for whatever reason, the question goes on the screen so it can still be answered.
                if (talking() || hears()) quiet = SystemClock.elapsedRealtime()
                else if (!shown && listening && SystemClock.elapsedRealtime() - quiet > silence) { shown = true; open(context) }
                // Listen once all of it has been said. If something else was said over it, ask again.
                if (request.question != null && !listening && !talking() && !hears()) {
                    if (Speaker.heard() == request.question) { listening = true; ListenService.follow(true) }
                    else if (tries < 3) { tries += 1; Speaker.say(context, if (locked()) "${Store.name} needs your approval." else request.question) }
                    else { listening = true; shown = true; open(context) }
                }
                val said = try { request.answer.get(150, TimeUnit.MILLISECONDS) } catch (_: TimeoutException) { continue }
                if (live()) choice = said != Answer.NO
                if (said == Answer.NO) throw Refused("The owner said no. Do not try again unless they ask.")
                if (!live()) { ended = !Store.paused; throw Refused("The request was stopped or cancelled, so nothing was done.") }
                return said
            }
        } finally {
            counted(choice, late)
            request.answer.complete(Answer.NO)
            pending = null
            YorkService.approvalChanged()
            Speaker.quiet()
            if (ended) Speaker.say(context, "That request ended, so nothing was done.")
        }
    }

    fun open(context: Context) = context.startActivity(Intent(context, ApprovalActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))

    /** What the owner said while a question was open. True if it answered the question that was just asked out loud. */
    fun hear(context: Context, said: String): Boolean {
        val request = pending?.takeIf { it.question != null } ?: return false
        if (context.getSystemService(KeyguardManager::class.java).isDeviceLocked) return false
        // A no is always safe to take, whichever question it was meant for.
        if (Rules.yesNo(said) == false) { request.answer.complete(Answer.NO); return true }
        if (Hearing.answering?.second !== request) return false
        when (Rules.yesNo(said)) {
            true -> request.answer.complete(Answer.YES)
            false -> request.answer.complete(Answer.NO)
            // More than a yes or no is a change of plan, so this step ends and the new words go on as a request.
            null -> { if (said.isNotBlank()) request.answer.complete(Answer.NO); return false }
        }
        return true
    }

    /** Nothing was heard, so ask one more time. */
    fun again(context: Context) {
        val request = pending ?: return; val question = request.question ?: return
        if (request.repeated || context.getSystemService(KeyguardManager::class.java).isDeviceLocked) return
        request.repeated = true; Speaker.say(context, question)
        kotlin.concurrent.thread { val end = SystemClock.elapsedRealtime() + 30_000; while (pending === request && SystemClock.elapsedRealtime() < end) { if (Speaker.heard() == question) return@thread ListenService.follow(true); Thread.sleep(150) } }
    }

    fun cancel() { pending?.answer?.complete(Answer.NO) }

    /** The timed task this thread is running, if any. */
    val task = ThreadLocal<Int>()

    const val VOICE = "york-voice"
    const val TIMED = "york-timed"
}

class ApprovalActivity : Activity() {
    private var request: Approvals.Pending? = null
    private var hidden = false

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE or WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        setShowWhenLocked(true); setTurnScreenOn(true)
        show()
    }

    override fun onNewIntent(intent: Intent?) { super.onNewIntent(intent); show() }

    private fun show() {
        val asked = Approvals.pending ?: return finish()
        if (request !== asked) asked.answer.whenComplete { _, _ -> runOnUiThread { if (request === asked) finish() } }
        request = asked
        val ui = Ui(this)
        val column = ui.column().apply { setPadding(ui.dp(24), ui.dp(24), ui.dp(24), ui.dp(24)) }
        column.addView(ui.mark(), ui.size(56, 56, bottom = 24))
        hidden = getSystemService(KeyguardManager::class.java).isDeviceLocked
        if (hidden) {
            column.addView(ui.text("${Store.name} needs your approval", 28f, bold = true), ui.wide(bottom = 8))
            column.addView(ui.text("Unlock your phone to see what it's asking.", 17f, R.color.quiet))
            column.addView(View(this), LinearLayout.LayoutParams(0, 0, 1f))
            column.addView(guarded(ui, "Unlock to see it", true) { unlock() }, ui.wide(top = 24, bottom = 12))
        } else {
            column.addView(ui.text(asked.from, 15f, R.color.quiet), ui.wide(bottom = 4))
            column.addView(ui.text(asked.title, 28f, bold = true), ui.wide(bottom = 20))
            column.addView(ui.text(asked.body, 19f).apply { background = ui.shape(R.color.card, 20, R.color.line); setPadding(ui.dp(20), ui.dp(18), ui.dp(20), ui.dp(18)) }, ui.wide())
            asked.details?.let { all ->
                val more = ui.text(all, 15f, R.color.quiet).apply { visibility = View.GONE }
                lateinit var toggle: View
                toggle = ui.button("Show what's on the screen", false) { more.visibility = View.VISIBLE; toggle.visibility = View.GONE }
                column.addView(toggle, ui.wide(top = 12)); column.addView(more, ui.wide(top = 12))
            }
            column.addView(View(this), LinearLayout.LayoutParams(0, 0, 1f))
            column.addView(guarded(ui, asked.yes, true) { approve(asked, Approvals.Answer.YES) }, ui.wide(top = 24, bottom = 12))
            asked.wider?.let { wider -> column.addView(guarded(ui, wider, false) { approve(asked, Approvals.Answer.WIDER) }, ui.wide(bottom = 12)) }
        }
        column.addView(guarded(ui, "Don't do it", false) { answer(asked, Approvals.Answer.NO) }, ui.wide())
        setContentView(ui.inset(ScrollView(this).apply { isFillViewport = true; addView(column) }))
    }

    private fun guarded(ui: Ui, label: String, main: Boolean, action: () -> Unit) = ui.button(label, main, action).apply {
        if (Build.VERSION.SDK_INT >= 34) setAccessibilityDataSensitive(View.ACCESSIBILITY_DATA_SENSITIVE_YES)
        isEnabled = false; alpha = 0.45f
        postDelayed({ isEnabled = true; alpha = 1f }, 1_000)
    }

    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        val unsafe = MotionEvent.FLAG_WINDOW_IS_OBSCURED or MotionEvent.FLAG_WINDOW_IS_PARTIALLY_OBSCURED or INJECTED_BY_ACCESSIBILITY
        return if (event.flags and unsafe != 0) true else super.dispatchTouchEvent(event)
    }

    private fun approve(asked: Approvals.Pending, said: Approvals.Answer) {
        if (getSystemService(KeyguardManager::class.java).isDeviceLocked) show() else answer(asked, said)
    }

    private fun unlock() {
        val keyguard = getSystemService(KeyguardManager::class.java)
        if (!keyguard.isDeviceLocked) return show()
        keyguard.requestDismissKeyguard(this, object : KeyguardManager.KeyguardDismissCallback() {
            override fun onDismissSucceeded() = show()
            override fun onDismissError() = show()
        })
    }

    /** Unlocking with a fingerprint doesn't go through the button, so redraw when this screen is back in front. */
    override fun onWindowFocusChanged(focused: Boolean) {
        super.onWindowFocusChanged(focused)
        if (focused && hidden && !getSystemService(KeyguardManager::class.java).isDeviceLocked) show()
    }

    override fun onResume() { super.onResume(); Approvals.inFront = true; YorkService.approvalChanged() }
    override fun onPause() { Approvals.inFront = false; YorkService.approvalChanged(); super.onPause() }

    private fun answer(asked: Approvals.Pending, said: Approvals.Answer) { asked.answer.complete(said); finish() }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() { request?.let { answer(it, Approvals.Answer.NO) } }

    private companion object { const val INJECTED_BY_ACCESSIBILITY = 0x800 }
}
