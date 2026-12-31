package app.york

import android.content.Context
import android.os.SystemClock
import android.util.AtomicFile
import java.io.File
import java.time.LocalDate
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import org.json.JSONArray
import org.json.JSONObject

/** How each request went and how long it took, for the Diagnostics screen. Kept encrypted on this phone, and never sent anywhere. */
object Stats {
    enum class Kind { QUICK, TASK, TIMED }
    enum class End(val label: String) {
        OWN("Done on its own"), HELPED("Done with your OK or answer"), ASKED("Ended with a question to you"),
        COULDNT("Couldn't do it"), STOPPED("Stopped, turned down or not answered")
    }
    const val PHONE = "The phone itself"
    const val WOKE = "woke"; const val SILENT = "silent"; const val LOST = "lost"

    /** One thing the owner wanted. Answering its question carries on with the same one. Times are in milliseconds, and -1 is not known. */
    class One internal constructor(val at: Long, val kind: Kind, var by: String, val words: String) {
        /** From the owner's last word until the app decided they were done. */ var heard = -1L; internal set
        /** Until there was something to say. */ var first = -1L; internal set
        /** Until that could be heard. */ var voice = -1L; internal set
        /** All of it, without the time spent waiting for the owner. */ var total = 0L; internal set
        /** Using apps and the phone. */ var phone = 0L; internal set
        var actions = 0; internal set
        var slips = 0; internal set
        var yes = 0; internal set
        var no = 0; internal set
        var silent = 0; internal set
        var replies = 0; internal set
        var asked = false; internal set
        var end = End.STOPPED; internal set
        var why = ""; internal set
        var cost = -1.0; internal set
        /** The owner's own verdict, which counts for more than the app's. */ var worked: Boolean? = null; internal set
        var note = ""; internal set
        internal var began = SystemClock.elapsedRealtime(); internal var ended = 0L; internal var waited = 0L; internal var kept = true
        /** The last thing it asked for was turned down or not answered. */ internal var refused = false

        val result: End get() = when (worked) {
            false -> End.COULDNT
            true -> if (end == End.OWN || end == End.HELPED) end else if (yes > 0 || replies > 0) End.HELPED else End.OWN
            null -> end
        }

        /** There is something to tell the owner now. */
        fun first() = synchronized(Stats) { if (first < 0) first = maxOf(0, SystemClock.elapsedRealtime() - began - waited) }
        fun spoke(wait: Long) = synchronized(Stats) { if (voice < 0) { voice = wait; later() } }

        fun close(ok: Boolean, answer: String, live: Boolean) = synchronized(Stats) {
            if (!open.remove(this)) return@synchronized
            ended = SystemClock.elapsedRealtime(); total += maxOf(0, ended - began - waited)
            asked = live && Rules.wantsReply(answer)
            end = when {
                !live || refused -> End.STOPPED
                !ok || couldnt(answer) -> End.COULDNT
                asked -> End.ASKED
                yes > 0 || replies > 0 -> End.HELPED
                else -> End.OWN
            }
            why = if (end == End.COULDNT && Store.remembers && !Memory.secret(answer)) answer.replace('\n', ' ').take(200) else ""
            if (kept) { if (this !in all) all += this; last = this; later() }
        }
        /** It became part of another request, so it isn't one of its own. */
        fun drop() = synchronized(Stats) { open.remove(this) }.let { }

        internal fun json() = JSONObject().put("t", at).put("k", kind.name).put("b", by).put("w", words).put("h", heard).put("f", first).put("v", voice).put("a", total).put("p", phone).put("n", actions).put("s", slips)
            .put("y", yes).put("x", no).put("q", silent).put("r", replies).put("e", end.name).put("c", cost).put("i", why).put("m", note).apply { worked?.let { put("o", it) } }
    }

    private fun read(from: JSONObject) = One(from.getLong("t"), Kind.valueOf(from.getString("k")), from.getString("b"), from.optString("w")).apply {
        heard = from.optLong("h", -1); first = from.optLong("f", -1); voice = from.optLong("v", -1); total = from.optLong("a"); phone = from.optLong("p"); actions = from.optInt("n"); slips = from.optInt("s")
        yes = from.optInt("y"); no = from.optInt("x"); silent = from.optInt("q"); replies = from.optInt("r"); end = End.valueOf(from.getString("e")); cost = from.optDouble("c", -1.0); why = from.optString("i"); note = from.optString("m")
        worked = if (from.has("o")) from.getBoolean("o") else null
    }

    private val sorry = Regex("\\b(?:i|we) (?:still )?(?:cant|cannot|can not|couldnt|could not|wasnt able|was not able|am not able|im not able|am unable|im unable|dont have access|didnt do it)\\b|\\bsomething went wrong\\b|^(?:sorry|unfortunately)\\b")
    /** The answer itself says that it didn't work out. */
    fun couldnt(answer: String) = answer.trim().split(Regex("(?<=[.!?])\\s+")).take(2).any { sorry.containsMatchIn(Rules.simple(it)) }

    private val open = ArrayList<One>()
    private val all = ArrayList<One>()
    /** Things that aren't requests, counted by day. */
    private val counts = HashMap<String, Int>()
    private var last: One? = null
    private var file: AtomicFile? = null
    private var loaded = false; private var locked = false; private var due = false
    private val work = Executors.newSingleThreadScheduledExecutor { Thread(it, "stats").apply { isDaemon = true } }

    fun start(context: Context) {
        synchronized(this) { file = AtomicFile(File(context.filesDir, "stats")); loaded = false; locked = false; open.clear(); all.clear(); counts.clear(); last = null }
        work.execute { load() }
    }

    @Synchronized private fun load() {
        if (loaded && !locked) return; loaded = true; locked = false; val from = file ?: return
        if (!from.baseFile.exists()) return
        try {
            val saved = JSONObject(Vault.unlock(String(from.readFully())) ?: throw IllegalStateException())
            val list = saved.getJSONArray("all"); val old = (0 until list.length()).map { read(list.getJSONObject(it)) }; val days = saved.getJSONObject("counts").let { all -> all.keys().asSequence().associateWith { all.getInt(it) } }
            all.addAll(0, old); days.forEach { (day, count) -> counts.merge(day, count, Int::plus) }
        } catch (_: Exception) { locked = true } // The phone may only have failed to unlock it this once, so the file is left alone and tried again.
    }

    private fun later() { if (due) return; due = true; work.schedule({ save() }, 1, TimeUnit.SECONDS) }
    /** Held while the file is written, so erasing it can't be undone by a save that had already begun. Always taken before the lock on this. */
    private val disk = Any()
    internal fun save() = synchronized(disk) { write() }
    private fun write() {
        val (to, text) = synchronized(this) {
            due = false; load(); if (locked) return; val to = file ?: return
            val old = System.currentTimeMillis() - KEEP_DAYS * 86_400_000L; all.removeAll { it.at < old }; while (all.size > MOST) all.removeAt(0)
            val first = LocalDate.now().minusDays(KEEP_DAYS).toString(); counts.keys.removeAll { it.substringBefore('|') < first }
            to to JSONObject().put("all", JSONArray(all.map { it.json() })).put("counts", JSONObject(counts as Map<*, *>)).toString()
        }
        try { val out = to.startWrite(); try { out.write(Vault.lock(text).toByteArray()); to.finishWrite(out) } catch (error: Exception) { to.failWrite(out) } } catch (_: java.io.IOException) { }
    }

    /** Also the way out if the file can't be opened any more. */
    fun erase() { synchronized(disk) { synchronized(this) { file?.delete(); loaded = true; locked = false; all.clear(); counts.clear(); last = null } }; Status.changed() }
    val unreadable: Boolean get() = synchronized(this) { load(); locked }

    /** Call when a request starts. A reply to a question carries on with the request that asked it. */
    fun begin(words: String, kind: Kind, by: String): One = synchronized(this) {
        val now = SystemClock.elapsedRealtime(); val waited = Hearing.waited
        val old = last?.takeIf { it.asked && it.kind == Kind.TASK && kind == Kind.TASK && it !in open && now - it.ended < REPLY_MS && (waited < 0 || ListenService.following) && Trial.running == null }
        val one = old?.apply { replies += 1; asked = false; refused = false; began = now; this.waited = 0 }
            ?: One(System.currentTimeMillis(), kind, by, if (Store.remembers && !Memory.secret(words)) words.take(120) else "").apply { heard = waited; kept = Trial.running == null }
        open += one; one
    }

    /** The app can't always tell which of several requests a step belongs to. The model takes them in turn, so it's then counted for the oldest one it still has. */
    private fun now(): One? = when (Thread.currentThread().name) {
        Approvals.TIMED -> open.lastOrNull { it.kind == Kind.TIMED }
        Approvals.VOICE -> open.lastOrNull { it.kind == Kind.TASK && it.by == PHONE }
        else -> open.firstOrNull { it.kind == Kind.TASK && it.by != PHONE }
    } ?: open.firstOrNull { it.kind != Kind.QUICK } ?: open.lastOrNull()

    /** A step that the owner turned down or stopped didn't fail. */
    fun <T> acting(count: Int, live: () -> Boolean, act: () -> T): T {
        val one = synchronized(this) { now() } ?: return act()
        val began = SystemClock.elapsedRealtime(); val (before, turned) = synchronized(this) { one.waited to one.no + one.silent }; var fine = false
        try { return act().also { fine = true } } finally { synchronized(this) { one.phone += maxOf(0, SystemClock.elapsedRealtime() - began - (one.waited - before)); one.actions += count; if (!fine && live() && one.no + one.silent == turned) one.slips += 1 } }
    }

    /** Call when a question to the owner opens, and what it gives back when it closes. yes is null without an answer, and late means that the time ran out. */
    fun asking(): (yes: Boolean?, late: Boolean) -> Unit {
        val one = synchronized(this) { now() } ?: return { _, _ -> }; val began = SystemClock.elapsedRealtime()
        return { yes, late -> synchronized(this) { one.waited += SystemClock.elapsedRealtime() - began; if (yes != null || late) one.refused = yes != true; if (yes == true) one.yes += 1 else if (yes == false) one.no += 1 else if (late) one.silent += 1 } }
    }

    fun spent(dollars: Double) = synchronized(this) { if (dollars >= 0) now()?.let { it.cost = maxOf(0.0, it.cost) + dollars } }.let { }
    fun count(what: String) = synchronized(this) { counts.merge("${LocalDate.now()}|$what", 1, Int::plus); later() }
    /** A timed task that never got to run. */
    fun missed(words: String, why: String) = begin(words, Kind.TIMED, PHONE).close(false, why, !why.startsWith("Skipped"))

    /** The owner said the answer they just got was wrong. */
    fun wrong(note: String) { synchronized(this) { last?.takeIf { it !in open && it.kind != Kind.TIMED && SystemClock.elapsedRealtime() - it.ended < REPLY_MS } }?.let { mark(it, false, if (Store.remembers && !Memory.secret(note)) note else "") } }
    fun mark(one: One, worked: Boolean?, note: String = one.note) { synchronized(this) { one.worked = worked; one.note = if (worked == false) note.trim().take(300) else ""; later() }; Status.changed() }

    /** Newest first, from the last days of them, skipping the newest ones on request so two stretches can be compared. */
    fun list(days: Int, skip: Int = 0): List<One> = synchronized(this) { load(); val zone = java.time.ZoneId.systemDefault(); val today = LocalDate.now()
        val from = today.minusDays(days + skip - 1L).atStartOfDay(zone).toInstant().toEpochMilli(); val until = today.minusDays(skip - 1L).atStartOfDay(zone).toInstant().toEpochMilli()
        all.filter { it.at in from until until }.sortedByDescending { it.at } }
    fun counted(what: String, days: Int): Int = synchronized(this) { load(); val from = LocalDate.now().minusDays(days - 1L).toString(); counts.filterKeys { it.endsWith("|$what") && it.substringBefore('|') >= from }.values.sum() }

    /** Out of the ones that could have worked: a request the owner stopped, or that waits for their answer, is neither. */
    fun rate(list: List<One>): Int? { val fair = list.filter { it.result != End.STOPPED && it.result != End.ASKED }; return if (fair.isEmpty()) null else Math.round(100f * fair.count { it.result != End.COULDNT } / fair.size) }
    /** The value that this share of them stays under. The middle one is what usually happens. */
    fun at(share: Double, values: List<Long>): Long? = values.sorted().let { if (it.isEmpty()) null else it[(Math.ceil(share * it.size).toInt() - 1).coerceIn(it.indices)] }
    /** From the last word the owner said until they heard something back. */
    fun reply(one: One): Long? = if (one.heard >= 0 && one.first >= 0 && one.voice >= 0) one.heard + one.first + one.voice else null

    private const val KEEP_DAYS = 60L
    private const val MOST = 800
    private const val REPLY_MS = 120_000L
}
