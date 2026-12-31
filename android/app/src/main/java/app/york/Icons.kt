package app.york

import android.accessibilityservice.AccessibilityService
import android.graphics.Bitmap
import android.graphics.Rect
import android.graphics.RectF
import android.os.Build
import android.view.accessibility.AccessibilityNodeInfo
import java.util.concurrent.Executors
import kotlin.math.abs
import kotlin.math.max

/** The home screen's pages, told apart by the icons on them. Only kept in memory. */
class Pages {
    private val known = ArrayList<Set<Int>>(); private var at = -1
    fun forget() { known.clear(); at = -1 }
    /** Which way the pages moved to get here: -1 is to the left, which shows the next one. 0 is the same page. */
    fun turned(icons: Set<Int>): Float {
        // Too little to tell pages apart by, such as a page with only widgets.
        if (icons.size < 3) return 0f
        val same = known.indexOfFirst { alike(it, icons) }; val before = at
        // A page changes a little when an app is added or a badge appears.
        if (same >= 0) { known[same] = icons; at = same; return if (before < 0 || same == before) 0f else if (same > before) -1f else 1f }
        if (before < 0) { known += icons; at = 0; return 0f }
        // Never seen: from the first of several it can only be further left, otherwise it's the next one.
        if (before == 0 && known.size > 1) { known.add(0, icons); at = 0; return 1f }
        at = before + 1; known.add(at, icons); if (known.size > 30) forget(); return -1f
    }
    private fun alike(a: Set<Int>, b: Set<Int>) = a.count { it in b } * 2 > maxOf(a.size, b.size)
}

/** Borrows a picture of one home screen icon for the character to kick. The picture is never saved or sent, and the home screen itself isn't changed. */
object Icons {
    private val OTHER = Regex("overview|recents|task_view|snapshot|apps_view|all_apps|apps_list|drawer|search_results")
    private val work = Executors.newSingleThreadExecutor { Thread(it, "icons") }
    val able get() = Build.VERSION.SDK_INT >= 34

    /** Gives an icon, or null if none can be lifted cleanly. done runs on the worker. */
    fun find(service: AccessibilityService, home: String, done: (Icon?) -> Unit) {
        if (!able) return done(null)
        work.execute {
            try {
                val root = service.rootInActiveWindow?.takeIf { it.packageName == home } ?: return@execute done(null)
                val metrics = service.resources.displayMetrics; val all = spots(root, metrics.density, metrics.widthPixels, metrics.heightPixels); val frame = Rect(); root.window?.getBoundsInScreen(frame)
                if (all.isEmpty()) return@execute done(null)
                service.takeScreenshotOfWindow(root.windowId, work, object : AccessibilityService.TakeScreenshotCallback {
                    override fun onSuccess(shot: AccessibilityService.ScreenshotResult) {
                        val made = try { shot.hardwareBuffer.use { buffer -> Bitmap.wrapHardwareBuffer(buffer, shot.colorSpace)?.let { whole -> all.shuffled().take(4).firstNotNullOfOrNull { (at, name) -> lift(whole, Rect(at).apply { offset(-frame.left, -frame.top) }, at, name) } } } } catch (_: Exception) { null } catch (_: OutOfMemoryError) { null }
                        done(made)
                    }
                    override fun onFailure(code: Int) = done(null)
                })
            } catch (_: Exception) { done(null) }
        }
    }

    /** Where the icons are, as the launcher itself describes them. */
    private fun spots(root: AccessibilityNodeInfo, density: Float, wide: Int, high: Int): List<Pair<Rect, String>> {
        // The app drawer, the recent apps and search are in the launcher too. Nothing is lifted from those, or from widgets.
        val found = ArrayList<Pair<Rect, String>>(); val queue = ArrayDeque<AccessibilityNodeInfo>(); queue += root; var count = 0
        while (queue.isNotEmpty() && count++ < 400) {
            val node = queue.removeFirst(); if (!node.isVisibleToUser) continue; if (node.isEditable || node.isImportantForAccessibility && OTHER.containsMatchIn(node.viewIdResourceName?.substringAfter("/").orEmpty())) return emptyList()
            if (node.className?.contains("Widget") == true) continue; val at = Rect(); node.getBoundsInScreen(at)
            if (node.isClickable && node.childCount == 0 && !(node.text ?: node.contentDescription).isNullOrBlank() && at.width() in (40 * density).toInt()..(130 * density).toInt() && at.height() in (40 * density).toInt()..(150 * density).toInt() && at.left >= 0 && at.right <= wide && at.centerY() in high * 15 / 100..high * 82 / 100) found += at to (node.text ?: node.contentDescription).toString()
            for (i in 0 until node.childCount) node.getChild(i)?.let { queue += it }
        }
        return found
    }

    /** Which icons are showing, as numbers that can't be read back, to notice that another page is in front. Null when it's the app drawer, a folder or search. done runs on the worker. */
    fun page(service: AccessibilityService, home: String, done: (Set<Int>?) -> Unit) = work.execute {
        done(try {
            val root = service.rootInActiveWindow?.takeIf { it.packageName == home }; val high = service.resources.displayMetrics.heightPixels; val wide = service.resources.displayMetrics.widthPixels
            val found = HashSet<Int>(); val queue = ArrayDeque<AccessibilityNodeInfo>(); root?.let { queue += it }; var count = 0; var other = root == null; val at = Rect()
            while (!other && queue.isNotEmpty() && count++ < 400) {
                val node = queue.removeFirst(); if (!node.isVisibleToUser) continue; val id = node.viewIdResourceName?.substringAfter("/").orEmpty()
                if (node.isEditable || node.isImportantForAccessibility && OTHER.containsMatchIn(id) || id == "folder_content" || id == "folder_footer") { other = true; continue }
                if (node.className?.contains("Widget") == true) continue; node.getBoundsInScreen(at)
                // The row at the bottom is the same on every page.
                if (node.isClickable && node.childCount == 0 && at.centerX() in 0 until wide && at.centerY() in high * 8 / 100..high * 82 / 100) (node.text ?: node.contentDescription)?.let { found += it.toString().filterNot(Char::isDigit).hashCode() }
                for (i in 0 until node.childCount) node.getChild(i)?.let { queue += it }
            }
            found.takeUnless { other }
        } catch (_: Exception) { null })
    }

    private fun lift(whole: Bitmap, at: Rect, place: Rect, name: String): Icon? {
        if (at.left < 0 || at.top < 0 || at.right > whole.width || at.bottom > whole.height) return null
        val part = Bitmap.createBitmap(whole, at.left, at.top, at.width(), at.height()).copy(Bitmap.Config.ARGB_8888, false) ?: return null
        val pixels = IntArray(part.width * part.height); part.getPixels(pixels, 0, part.width, 0, 0, part.width, part.height); val (icon, cover) = cut(pixels, part.width, part.height) ?: return null
        return Icon(Bitmap.createBitmap(icon, part.width, part.height, Bitmap.Config.ARGB_8888), Bitmap.createBitmap(cover, part.width, part.height, Bitmap.Config.ARGB_8888), RectF(place), name)
    }

    /** Guesses the wallpaper behind an icon from the edges around it. What differs from that is the icon. Null when the wallpaper is too busy for that to look right. */
    fun cut(pixels: IntArray, w: Int, h: Int): Pair<IntArray, IntArray>? {
        if (w < 16 || h < 16) return null
        fun edge(count: Int, at: (Int) -> Int) = Array(3) { c -> FloatArray(count) { i -> var sum = 0; var n = 0; for (k in max(0, i - 5)..minOf(count - 1, i + 5)) { sum += at(k) shr (16 - c * 8) and 255; n++ }; sum / n.toFloat() } }
        val top = edge(w) { pixels[it] }; val low = edge(w) { pixels[(h - 1) * w + it] }; val left = edge(h) { pixels[it * w] }; val right = edge(h) { pixels[it * w + w - 1] }
        // Edges that aren't smooth mean a picture behind the icons, or a label that runs into the edge.
        var rough = 0f; for (c in 0..2) { for (i in 0 until w) { rough += abs((pixels[i] shr (16 - c * 8) and 255) - top[c][i]) + abs((pixels[(h - 1) * w + i] shr (16 - c * 8) and 255) - low[c][i]) }; for (i in 0 until h) rough += abs((pixels[i * w] shr (16 - c * 8) and 255) - left[c][i]) + abs((pixels[i * w + w - 1] shr (16 - c * 8) and 255) - right[c][i]) }
        if (rough / (6 * (w + h)) > 7f) return null
        val icon = IntArray(w * h); val cover = IntArray(w * h); var full = 0
        for (y in 0 until h) for (x in 0 until w) {
            val u = x / (w - 1f); val v = y / (h - 1f); var color = 0; var far = 0f; val at = y * w + x
            for (c in 0..2) {
                val fill = (left[c][y] * (1 - u) + right[c][y] * u + top[c][x] * (1 - v) + low[c][x] * v - (top[c][0] * (1 - u) * (1 - v) + top[c][w - 1] * u * (1 - v) + low[c][0] * (1 - u) * v + low[c][w - 1] * u * v)).coerceIn(0f, 255f)
                color = color shl 8 or fill.toInt(); far = max(far, abs((pixels[at] shr (16 - c * 8) and 255) - fill))
            }
            cover[at] = 0xFF shl 24 or color; val t = ((far - 16) / 26).coerceIn(0f, 1f); val solid = t * t * (3 - 2 * t); if (solid > 0.5f) full++
            icon[at] = (solid * 255).toInt() shl 24 or (pixels[at] and 0xFFFFFF)
        }
        return if (full / (w * h).toFloat() in 0.1f..0.82f) icon to cover else null
    }
}
