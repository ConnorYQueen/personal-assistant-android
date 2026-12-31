package app.york

import android.graphics.Bitmap
import android.graphics.Canvas
import app.york.Stats.End
import app.york.Stats.Kind
import java.io.File
import java.time.Duration
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit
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
import org.robolectric.shadows.ShadowSystemClock

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w412dp-h900dp-xhdpi")
class StatsTest {
    private val app get() = RuntimeEnvironment.getApplication()
    private val key = Vault.source

    @Before fun start() { val made = javax.crypto.KeyGenerator.getInstance("AES").apply { init(256) }.generateKey(); Vault.source = { made }; Store.resume(); Store.direct = false; Store.remembers = true; Stats.erase() }
    @After fun end() { Stats.erase(); Vault.source = key; Store.remembers = true }

    private fun pass(ms: Long) = ShadowSystemClock.advanceBy(Duration.ofMillis(ms))
    private fun ask(words: String = "order lunch", kind: Kind = Kind.TASK) = Stats.begin(words, kind, "Model")

    @Test fun aCrashFreeAnswerIsNotAlwaysASuccess() {
        fun end(answer: String, ok: Boolean = true, live: Boolean = true) = ask().run { close(ok, answer, live); pass(200_000); result }
        assertEquals(End.OWN, end("Your order is in.")); assertEquals(End.OWN, end("Redbone by Childish Gambino is playing."))
        listOf("I couldn't find that restaurant.", "Sorry, that isn't on the menu.", "The page opened. I can't see a price on it.", "I wasn't able to open it.", "Something went wrong (IOException).").forEach { assertEquals(it, End.COULDNT, end(it)) }
        assertEquals(End.COULDNT, end("Lost it.", ok = false)); assertEquals(End.ASKED, end("Which size do you want?")); assertEquals(End.STOPPED, end("Done.", live = false))
        assertEquals("2 of 8 fair ones", 25, Stats.rate(Stats.list(1)))
    }

    @Test fun answeringItsQuestionIsStillTheSameTask() {
        val one = ask(); pass(3_000); one.first(); one.close(true, "Which size?", true); pass(20_000)
        val next = ask("large"); assertSame(one, next); pass(2_000); next.close(true, "It's in your cart.", true)
        assertEquals(End.HELPED, one.result); assertEquals("not the time the owner took", 5_000L, one.total); assertEquals(1, one.replies); assertEquals(1, Stats.list(1).size)
        assertNotSame(one, ask("what's new")); val late = ask(); late.close(true, "Which one?", true); pass(130_000); assertNotSame(late, ask("something else"))
    }

    @Test fun approvalsAreCountedAndWaitingForThemIsNot() {
        val one = ask(); pass(1_000)
        val asking = CompletableFuture.supplyAsync { try { Approvals.ask(app, "Send it?", "Hi", "Send", { true }, 60) } catch (_: Refused) { null } }
        val end = System.nanoTime() + 5_000_000_000; while (Approvals.pending == null) { assertTrue(System.nanoTime() < end); Thread.sleep(5) }
        pass(10_000); Approvals.pending!!.answer.complete(Approvals.Answer.YES); assertEquals(Approvals.Answer.YES, asking.get(5, TimeUnit.SECONDS))
        one.close(true, "Sent.", true); assertEquals(End.HELPED, one.result); assertEquals(1, one.yes); assertTrue("${one.total}", one.total < 2_000)
        val two = ask(); Stats.asking()(false, false); two.close(true, "OK, I left it.", true); assertEquals(End.STOPPED, two.result)
        val three = ask(); Stats.asking()(null, true); three.close(true, "Nobody answered.", true); assertEquals(End.STOPPED, three.result); assertEquals(1, three.silent)
    }

    @Test fun phoneStepsBelongToTheTaskAndNotToAQuickAnswer() {
        val task = ask(); val quick = ask("battery", Kind.QUICK); Stats.acting(4, { true }) { pass(700) }; try { Stats.acting(1, { true }) { throw Refused("no") } } catch (_: Refused) { }
        quick.close(true, "80 percent.", true); pass(300); task.close(true, "Done.", true)
        assertEquals(0, quick.actions); assertEquals(5, task.actions); assertEquals(1, task.slips); assertEquals(700L, task.phone); assertEquals(1_000L, task.total)
    }

    @Test fun theOwnersVerdictWinsAndItIsAllKept() {
        val one = ask("what's small, blue and black"); one.close(true, "That's Pikachu.", true); assertEquals(100, Stats.rate(Stats.list(1)))
        Stats.mark(one, false, "It's not Pikachu"); assertEquals(End.COULDNT, one.result); Stats.count(Stats.LOST); Stats.save()
        assertFalse("encrypted", "Pikachu" in File(app.filesDir, "stats").readText())
        Stats.start(app); val back = Stats.list(1).single(); assertEquals("It's not Pikachu", back.note); assertEquals(false, back.worked); assertEquals("what's small, blue and black", back.words); assertEquals(1, Stats.counted(Stats.LOST, 1))
        Stats.mark(back, true); assertEquals(End.OWN, back.result); Stats.mark(back, null); assertNull(back.worked); Stats.erase(); assertTrue(Stats.list(30).isEmpty()); assertFalse(File(app.filesDir, "stats").exists())
    }

    @Test fun aNoOrAStopIsNotAFailedStep() {
        fun refuse(live: Boolean, yes: Boolean?, late: Boolean) = try { Stats.acting(1, { live }) { Stats.asking()(yes, late); throw Refused("no") } } catch (_: Refused) { }
        val one = ask(); refuse(true, false, false); refuse(true, null, true); assertEquals(0, one.slips); assertEquals(1, one.no); assertEquals(1, one.silent)
        val two = ask().also { one.close(true, "OK.", true) }; refuse(false, null, false); assertEquals("stopped is not unanswered", 0, two.silent); assertEquals(0, two.slips)
        two.close(true, "Stopped.", false); val three = ask(); Stats.asking()(true, false); Stats.asking()(false, false); three.close(true, "I left the order.", true); assertEquals("a no at the end", End.STOPPED, three.result)
    }

    @Test fun anAdditionDoesNotTakeOverTheRunningTask() {
        val task = ask(); val added = ask("and fries"); Stats.asking()(false, false); Stats.acting(2, { true }) { }; added.drop(); task.close(true, "OK, I left it.", true)
        assertEquals(End.STOPPED, task.result); assertEquals(2, task.actions); assertEquals(1, Stats.list(1).size)
    }

    @Test fun waitingForAnOkIsNotReplyTime() { val one = ask(); pass(500); val done = Stats.asking(); pass(9_000); done(true, false); pass(500); one.first(); assertEquals(1_000L, one.first) }

    @Test fun aFileThatCannotBeOpenedIsKeptAndTriedAgain() {
        ask("kept").close(true, "Done.", true); Stats.save(); val good = Vault.source; val before = File(app.filesDir, "stats").readText()
        Vault.source = { throw IllegalStateException() }; Stats.start(app); assertTrue(Stats.unreadable); ask("new").close(true, "Done.", true); Stats.save(); assertEquals(before, File(app.filesDir, "stats").readText())
        Vault.source = good; assertFalse(Stats.unreadable); assertEquals(setOf("kept", "new"), Stats.list(1).map { it.words }.toSet())
    }

    @Test fun secretsAreNotKept() { val one = ask("remember my password is hunter22"); one.close(false, "Your password is hunter22", true); assertEquals("", one.words + one.why) }

    @Test fun wordsAreNotKeptWithMemoryOff() { Store.remembers = false; val one = ask("text Ann about the surprise"); one.close(false, "Ann isn't in your contacts.", true); assertEquals("", one.words); assertEquals("", one.why) }

    @Test fun theMiddleAndTheSlowOnes() { val all = (1L..10L).toList(); assertEquals(5L, Stats.at(0.5, all)); assertEquals(9L, Stats.at(0.9, all)); assertNull(Stats.at(0.5, emptyList())) }

    @Test fun aRealRequestIsRecorded() {
        val service = Robolectric.buildService(YorkService::class.java).get(); YorkService::class.java.getDeclaredMethod("onServiceConnected").apply { isAccessible = true }.invoke(service)
        try {
            Chat.handle(app, "skip this song"); val end = System.nanoTime() + 20_000_000_000
            while (Stats.list(1).isEmpty()) { shadowOf(app.mainLooper).idle(); assertTrue(System.nanoTime() < end); Thread.sleep(10) }
            val one = Stats.list(1).single(); assertEquals(End.OWN, one.result); assertEquals(Stats.PHONE, one.by); assertEquals("skip this song", one.words)
        } finally { service.onDestroy() }
    }

    @Test fun looks() { fill(); shoot("diagnostics-a", 0); shoot("diagnostics-b", 1_500); shoot("diagnostics-c", 3_300) }
    @Test @Config(qualifiers = "w412dp-h900dp-night-xhdpi") fun looksAtNight() { fill(); shoot("diagnostics-night", 0) }
    @Test fun looksEmpty() = shoot("diagnostics-empty", 0)

    private fun fill() {
        val answers = listOf("Your order is ready to review.", "It's 72 and sunny.", "I couldn't find that song.", "Playing it now.", "Done.", "Which size?")
        repeat(24) { index -> val kind = if (index % 3 == 1) Kind.QUICK else Kind.TASK; val one = Stats.begin(listOf("Get two hot dogs from Mapz with mustard", "Will it rain tomorrow", "Play the new one", "Text Sam I'm late")[index % 4], kind, if (kind == Kind.QUICK) Stats.PHONE else "The agent on your VPS")
            one.heard = 900; pass(400L + index * 90); one.first(); one.spoke(210); if (kind == Kind.TASK) Stats.acting(3, { true }) { pass(1_500) }; if (index % 8 == 0) Stats.asking()(true, false); one.close(true, answers[index % 6], index != 7); pass(200_000) }
        Stats.mark(Stats.list(1)[1], false, "Wrong song"); repeat(9) { Stats.count(Stats.WOKE) }; Stats.count(Stats.SILENT)
    }
    private fun shoot(name: String, at: Int) {
        val view = Robolectric.buildActivity(DiagnosticsActivity::class.java).setup().get().window.decorView; shadowOf(app.mainLooper).idleFor(1, TimeUnit.SECONDS)
        (Fixtures.find(view) { it is android.widget.ScrollView } as android.widget.ScrollView).scrollTo(0, at)
        val picture = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888); view.draw(Canvas(picture)); File("build/screens").mkdirs()
        File("build/screens/$name.png").outputStream().use { picture.compress(Bitmap.CompressFormat.PNG, 90, it) }
    }
}
