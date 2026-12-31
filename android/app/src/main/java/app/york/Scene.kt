package app.york

import android.annotation.SuppressLint
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.webkit.JavascriptInterface
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import java.io.ByteArrayInputStream
import org.json.JSONObject

/**
 * The 3D view, with the character at a game table or alone. It's drawn by the pages in assets/game, which come with the app: nothing is ever loaded from the internet.
 * flat is shown instead when this phone can't draw 3D.
 */
@SuppressLint("SetJavaScriptEnabled", "ViewConstructor")
class Scene(context: Context, private val flat: View, patience: Long = 6_000, private val tapped: (Int) -> Unit = {}) : FrameLayout(context) {
    private val main = Handler(Looper.getMainLooper())
    private var web: WebView? = null
    private var ready = false
    private val waiting = ArrayList<String>()
    private val slow = Runnable { if (!ready) fall() }

    init {
        flat.visibility = View.GONE; addView(flat, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        try {
            web = WebView(context).apply {
                settings.javaScriptEnabled = true; settings.allowFileAccess = false; settings.allowContentAccess = false; settings.setGeolocationEnabled(false)
                setBackgroundColor(0); isVerticalScrollBarEnabled = false; isHorizontalScrollBarEnabled = false; webViewClient = Local(); addJavascriptInterface(Bridge(), "app")
                loadUrl("$HOST/index.html")
            }
            addView(web, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT)); main.postDelayed(slow, patience)
        } catch (_: Exception) { fall() }
    }

    private fun fall() { main.removeCallbacks(slow); web?.let { removeView(it); it.destroy() }; web = null; waiting.clear(); flat.visibility = View.VISIBLE }

    private fun run(code: String) { if (ready) web?.evaluateJavascript(code, null) else if (web != null) waiting += code }
    fun look(look: Look) = run("game.look(${look.scene()})")
    /** Has pictures taken for use over other apps. A newer look ends the older one's turn. */
    fun photograph(look: Look) { val id = Sprites.id(look); run("game.want('$id')"); if (!Sprites.has(look)) run("game.sheet(${look.scene()}, '$id')") }
    fun alone() = run("game.solo()")
    fun show(state: JSONObject) = run("game.show($state)")
    fun mood(name: String) = run("game.mood('$name')")
    fun talk(words: String) = run("game.talk(${words.length * 0.06})")

    fun resume() { web?.onResume() }
    fun pause() { web?.onPause() }
    fun close() { main.removeCallbacksAndMessages(null); web?.let { (it.parent as? ViewGroup)?.removeView(it); it.destroy() }; web = null }

    /** Calls come in on a thread of the web view's own. All it can send is a number, or pictures of the character. */
    private inner class Bridge {
        @JavascriptInterface fun ready() { main.post { if (web == null || ready) return@post; ready = true; main.removeCallbacks(slow); waiting.forEach { web?.evaluateJavascript(it, null) }; waiting.clear() } }
        @JavascriptInterface fun sheet(id: String, still: String, run: String, act: String) { Sprites.save(id, still, run, act) }
        @JavascriptInterface fun tapped(square: Int) { main.post { if (web != null) tapped.invoke(square) } }
    }

    private inner class Local : WebViewClient() {
        /** Answers every request itself, so no request can leave the phone. */
        override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse {
            val name = FILES.firstOrNull { "$HOST/$it" == request.url.toString() } ?: return WebResourceResponse("text/plain", "utf-8", 404, "Not found", emptyMap(), ByteArrayInputStream(ByteArray(0)))
            return WebResourceResponse(if (name.endsWith(".js")) "text/javascript" else "text/html", "utf-8", context.assets.open("game/$name"))
        }
        override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest) = true
        override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean { fall(); return true }
    }

    private companion object {
        /** A name that can't exist on the internet. */
        const val HOST = "https://game.invalid"
        val FILES = listOf("index.html", "scene.js", "character.js", "light.js", "sheet.js", "three.module.js", "three.core.js")
    }
}

/** The look with its colors written out, as the 3D view wants them. */
fun Look.scene(): JSONObject { val hex = { color: Int -> "#%06x".format(color and 0xFFFFFF) }
    return JSONObject().put("kind", kind.name).put("skin", hex(Look.SKINS[skin])).put("hair", hex(Look.COLORS[hair])).put("hairIndex", hair).put("outfit", hex(Look.COLORS[outfit])).put("extra", hex(Look.COLORS[extra])).put("style", style.name).put("hat", hat.name).put("gear", gear.name).put("eyes", eyes.name)
        .put("shape", shape.name).put("face", face.name).put("beard", beard.name).put("wear", wear.name).put("robe", robe) }
