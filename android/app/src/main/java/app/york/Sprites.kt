package app.york

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Base64
import android.view.View
import java.io.File
import java.util.concurrent.Executors

/**
 * Pictures of the character in every pose it needs over other apps, taken by assets/game/sheet.js whenever the look changes and kept in the app's private storage.
 * The first look comes with the app, so there's always something to show.
 */
object Sprites {
    class Sheet(val id: String, val look: Look, val stills: Bitmap, val runs: Bitmap)

    const val COLUMNS = 8; const val ROWS = 7; const val TURNS = 12; const val STEPS = 8; const val ACT_ROWS = 8
    /** Goes up when the character is drawn differently, so old pictures are taken again. */
    private const val EDITION = 3
    private const val MOST = 12_000_000

    private val main = Handler(Looper.getMainLooper())
    private val work = Executors.newSingleThreadExecutor()
    private lateinit var app: Context
    private var sheet: Sheet? = null
    private var loading = ""
    private var studio: Scene? = null
    private var taking = ""
    /** How often each look was tried, and when it may be tried again. */
    private val tries = HashMap<String, Pair<Int, Long>>()
    private var known: Pair<Look, String>? = null
    private var checked = 0L
    private var used = 0L
    private val now get() = SystemClock.uptimeMillis()
    /** The pictures take a lot of memory, so they're let go when the character hasn't been seen for a while. */
    private val rest = object : Runnable { override fun run() { if (now - played >= REST_MS) { acts = null; things = null }; if (now - used >= REST_MS) sheet = null else main.postDelayed(this, REST_MS) } }

    fun start(context: Context) { app = context.applicationContext; loading = ""; taking = ""; tries.clear(); known = null; checked = 0 }

    fun id(look: Look): String = java.security.MessageDigest.getInstance("SHA-256").digest("$EDITION ${look.scene()}".toByteArray()).take(8).joinToString("") { "%02x".format(it) }
    private val folder get() = File(app.filesDir, "character").apply { mkdirs() }
    private fun files(id: String) = listOf("still", "run", "act").map { File(folder, "$id-$it.webp") }
    fun has(look: Look) = look == Look() || files(id(look)).all { it.exists() }
    /** The owner's character, in its robe or not. */
    private fun ours(look: Look) = look.copy(robe = false) == Store.look

    /**
     * The pictures for this look. Until they're ready it gives the ones from before, or null at the very start. Call on the main thread; it's quick enough for every frame.
     * Only the look that's in use now is ever fetched, so a view that's slow to notice a change can't undo it.
     */
    fun of(look: Look): Sheet? {
        used = now; val id = known?.takeIf { it.first == look }?.second ?: id(look).also { known = look to it; checked = 0 }
        if (sheet?.id == id || loading.isNotEmpty() || !ours(look) || now < checked) return sheet
        checked = now + CHECK_MS
        // Without the robe's pictures it wears its usual clothes.
        val best = listOf(look, look.copy(robe = false)).firstOrNull(::has); if (best != look) want(look)
        if (best != null) load(best) else if (sheet == null) load(Look())
        return sheet
    }

    // The pictures for the home screen are only read while it's living there. They stay in the graphics memory, where the phone allows it.
    private var acts: Pair<String, Bitmap>? = null; private var things: Bitmap? = null; private var reading = false; private var played = 0L
    private val quick = BitmapFactory.Options().apply { if (android.os.Build.FINGERPRINT != "robolectric") inPreferredConfig = Bitmap.Config.HARDWARE }
    /** What the character does on the home screen, in the same look as the pictures from of(). Null while it's being read. Main thread. */
    fun acts(look: Look): Bitmap? { played = now; val shown = of(look) ?: return null; acts?.takeIf { it.first == shown.id }?.let { return it.second }; read(shown); return null }
    fun props(): Bitmap? { played = now; if (things == null) sheet?.let(::read); return things }
    private fun read(shown: Sheet) {
        if (reading) return; reading = true
        work.execute {
            val open = { name: String -> app.assets.open("figure/$name.webp").use { BitmapFactory.decodeStream(it, null, quick) } }
            val one = try { if (shown.look == Look()) open("act") else BitmapFactory.decodeFile(files(shown.id)[2].path, quick) } catch (_: Exception) { null } catch (_: OutOfMemoryError) { null }
            val two = things ?: try { open("props") } catch (_: Exception) { null } catch (_: OutOfMemoryError) { null }
            main.post { if (one != null) acts = shown.id to one; if (two != null) things = two; if (one == null) main.postDelayed({ reading = false }, 5_000) else reading = false }
        }
    }

    private fun load(look: Look) {
        val id = id(look); if (loading.isNotEmpty() || sheet?.id == id) return; loading = id
        work.execute {
            val made = try { val (one, two) = files(id); val still = if (look == Look()) app.assets.open("figure/still.webp").use(BitmapFactory::decodeStream) else BitmapFactory.decodeFile(one.path); val run = if (look == Look()) app.assets.open("figure/run.webp").use(BitmapFactory::decodeStream) else BitmapFactory.decodeFile(two.path); if (still != null && run != null) Sheet(id, look, still, run) else null } catch (_: Exception) { null } catch (_: OutOfMemoryError) { null }
            if (made == null && look != Look()) files(id).forEach { it.delete() }
            main.post { if (loading == id) { loading = ""; if (made != null) { sheet = made; main.removeCallbacks(rest); main.postDelayed(rest, REST_MS) } } }
        }
    }

    /** Keeps what the 3D view photographed. Any thread. */
    fun save(id: String, still: String, run: String, act: String) {
        if (!Regex("[0-9a-f]{16}").matches(id) || still.length > MOST || run.length > MOST || act.length > MOST) return
        work.execute {
            try {
                val old = folder.listFiles().orEmpty()
                for ((file, text) in files(id).zip(listOf(still, run, act))) { val bytes = Base64.decode(text.substringAfter("base64,"), Base64.DEFAULT); val part = File(folder, "${file.name}.part"); part.writeBytes(bytes); if (!part.renameTo(file)) return@execute }
                // Only the newest few looks are kept, and always the one in use, however old its pictures are.
                val mine = listOf(id, id(Store.look), id(Store.look.copy(robe = true)))
                old.filter { file -> mine.none { file.name.startsWith(it) } }.sortedByDescending { it.lastModified() }.drop(12).forEach { it.delete() }
            } catch (_: Exception) { }
            main.post { checked = 0; if (taking == id) close() }
        }
    }

    /** Takes the pictures out of sight, for when the look was changed by voice or its page was closed early. A few tries for each look, with a wait between them. */
    fun want(look: Look) = main.post {
        val id = id(look); if (taking == id || !ours(look) || has(look) || look.robe && taking.isNotEmpty()) return@post
        val (count, next) = tries[id] ?: (0 to 0L); if (count >= TRIES || now < next) return@post
        close(); taking = id; tries[id] = count + 1 to now + AGAIN_MS
        studio = Scene(app, View(app), patience = 30_000).apply { measure(View.MeasureSpec.makeMeasureSpec(64, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(64, View.MeasureSpec.EXACTLY)); layout(0, 0, 64, 64); photograph(look) }
        main.postDelayed(closing, LONGEST_MS)
    }
    private val closing = Runnable { close() }
    private fun close() { main.removeCallbacks(closing); studio?.close(); studio = null; taking = "" }

    private const val CHECK_MS = 1_000L
    private const val REST_MS = 60_000L
    private const val LONGEST_MS = 150_000L
    private const val AGAIN_MS = 180_000L
    private const val TRIES = 3
}
