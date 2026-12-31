package app.york

import android.accessibilityservice.AccessibilityService
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.os.Build
import android.os.SystemClock
import android.util.Base64
import android.view.Display
import java.io.ByteArrayOutputStream
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit

/**
 * A picture of the open app, for what its text doesn't say: photos, charts and buttons with no label.
 * Everything that can be tapped is marked with the same number the text uses. A tap still goes to that button itself, never to a spot on the picture.
 */
class Sight(private val service: AccessibilityService) {
    private class Shot(val bitmap: Bitmap?, val error: Int)

    /** JPEG as base64. Blocks for up to a few seconds. */
    fun look(reading: Screen.Reading): String {
        if (reading.packageName == Rules.GOOGLE || Rules.sensitive(reading.packageName, label(reading.packageName)) || reading.items.any { it.node.isPassword } || Rules.mentionsCodes(reading.items.joinToString("\n") { it.raw }))
            throw Refused("${Store.name} doesn't take pictures of screens with passwords, codes, money or health details. Use the text instead.")
        val root = service.rootInActiveWindow ?: throw Refused("${Store.name} can't see this screen.")
        if (root.packageName?.toString() != reading.packageName) throw Refused("The screen changed. Try again.")
        val frame = Rect().also(root::getBoundsInScreen)
        var shot = take(root.windowId)
        if (shot.error == AccessibilityService.ERROR_TAKE_SCREENSHOT_INTERVAL_TIME_SHORT) { SystemClock.sleep(1_100); shot = take(root.windowId) }
        val whole = shot.bitmap ?: throw Refused("This app doesn't allow pictures of its screen. Use the text instead.")
        // The app may have been swapped for another one while the picture was taken.
        if (service.rootInActiveWindow?.packageName?.toString() != reading.packageName) throw Refused("The screen changed. Try again.")
        return encode(mark(whole, reading, frame))
    }

    private fun label(name: String) = try { service.packageManager.run { getApplicationLabel(getApplicationInfo(name, 0)).toString() } } catch (_: Exception) { "" }

    private fun take(window: Int): Shot {
        val done = CompletableFuture<Shot>()
        val callback = object : AccessibilityService.TakeScreenshotCallback {
            override fun onSuccess(result: AccessibilityService.ScreenshotResult) {
                done.complete(Shot(try { Bitmap.wrapHardwareBuffer(result.hardwareBuffer, result.colorSpace)?.copy(Bitmap.Config.ARGB_8888, true) } catch (_: Exception) { null } finally { result.hardwareBuffer.close() }, 0))
            }
            override fun onFailure(code: Int) { done.complete(Shot(null, code)) }
        }
        // The app's own window alone, so nothing lying over it, such as a message that just arrived, gets into the picture.
        if (Build.VERSION.SDK_INT >= 34) service.takeScreenshotOfWindow(window, { it.run() }, callback)
        else (service as YorkService).clearly { service.takeScreenshot(Display.DEFAULT_DISPLAY, { it.run() }, callback); SystemClock.sleep(200) }
        return try { done.get(4, TimeUnit.SECONDS) } catch (_: java.util.concurrent.TimeoutException) { throw Refused("The phone didn't give a picture in time. Use the text instead.") }
    }

    private fun mark(whole: Bitmap, reading: Screen.Reading, frame: Rect): Bitmap {
        val canvas = Canvas(whole)
        // A window's picture starts at the window's own corner. The older kind covers the whole display.
        if (Build.VERSION.SDK_INT >= 34) canvas.translate(-frame.left.toFloat(), -frame.top.toFloat())
        val size = maxOf(22f, whole.width / 38f)
        val box = Paint().apply { style = Paint.Style.STROKE; strokeWidth = size / 9; color = Color.MAGENTA }
        val back = Paint().apply { color = Color.MAGENTA }
        val ink = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; textSize = size; isFakeBoldText = true }
        reading.items.forEachIndexed { index, item ->
            val at = Rect().also(item.node::getBoundsInScreen)
            // Hidden in the text, so hidden here too.
            if (item.label != item.raw) canvas.drawRect(at, Paint().apply { color = Color.BLACK })
            if (at.isEmpty || !(item.clickable || item.node.isEditable)) return@forEachIndexed
            canvas.drawRect(at, box)
            val number = "${index + 1}"; val wide = ink.measureText(number) + size / 3
            canvas.drawRect(at.left.toFloat(), at.top.toFloat(), at.left + wide, at.top + size * 1.15f, back)
            canvas.drawText(number, at.left + size / 6, at.top + size * 0.95f, ink)
        }
        return whole
    }

    companion object {
        /** Big enough to read, and small enough to send quickly. */
        const val LONGEST = 1_280
        private const val MOST_BYTES = 600_000

        fun encode(picture: Bitmap, longest: Int = LONGEST, most: Int = MOST_BYTES): String {
            val scale = minOf(1f, longest.toFloat() / maxOf(picture.width, picture.height))
            val small = if (scale == 1f) picture else Bitmap.createScaledBitmap(picture, maxOf(1, (picture.width * scale).toInt()), maxOf(1, (picture.height * scale).toInt()), true)
            for (quality in listOf(75, 50, 30)) {
                val out = ByteArrayOutputStream(); small.compress(Bitmap.CompressFormat.JPEG, quality, out)
                if (out.size() <= most) return Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP)
            }
            throw Refused("The picture was too big to send. Use the text instead.")
        }
    }
}
