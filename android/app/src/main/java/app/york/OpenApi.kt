package app.york

import java.io.IOException
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit
import okhttp3.Call
import okhttp3.Callback
import okhttp3.ConnectionSpec
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

/** The provider answered with an error. detail is for sorting errors only and is never shown, because it can repeat the request. */
class ModelError(val code: Int, val detail: String) : Exception("Provider error $code")

/** The chat API that OpenAI made common and most other providers copy. */
class OpenApi(private val base: String, private val key: String, private val http: OkHttpClient = client) {
    class Info(val id: String, val name: String, val note: String)

    fun chat(body: JSONObject): CompletableFuture<JSONObject> = send(Request.Builder().url("$base/chat/completions").post(body.toString().toRequestBody("application/json".toMediaType())))

    /** Fails if the key is wrong. OpenRouter's model list is public, so it has a separate address for checking a key. */
    fun check(provider: Provider): CompletableFuture<JSONObject> = send(Request.Builder().url(base + if (provider == Provider.OPENROUTER) "/key" else "/models"))

    fun models(): CompletableFuture<List<Info>> = send(Request.Builder().url("$base/models")).thenApply { read(it) }

    private fun send(request: Request.Builder): CompletableFuture<JSONObject> {
        val future = CompletableFuture<JSONObject>()
        val call = http.newCall(request.header("Authorization", "Bearer $key").build())
        future.whenComplete { _, _ -> if (future.isCancelled) call.cancel() }
        call.enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) { future.completeExceptionally(e) }
            override fun onResponse(call: Call, response: Response) {
                try {
                    response.use {
                        val source = it.body!!.source()
                        if (source.request(MOST_BYTES + 1L)) throw IOException("The answer was too big.")
                        val text = source.readUtf8()
                        val json = try { JSONObject(text) } catch (_: JSONException) { try { JSONObject().put("data", JSONArray(text)) } catch (_: JSONException) { null } }
                        // Some providers report an error inside an answer that says it succeeded.
                        val inside = json?.opt("error")?.takeIf { error -> error != JSONObject.NULL }
                        if (!it.isSuccessful || inside != null) throw ModelError(if (it.isSuccessful) (inside as? JSONObject)?.optInt("code") ?: 0 else it.code, text.take(2_000))
                        json?.optJSONObject("usage")?.optDouble("cost")?.takeIf { cost -> !cost.isNaN() }?.let(Trial::spent)
                        future.complete(json ?: throw ModelError(0, "not JSON"))
                    }
                } catch (error: Exception) { future.completeExceptionally(error) }
            }
        })
        return future
    }

    companion object {
        private const val MOST_BYTES = 8_000_000
        /** Never follows a redirect, so the key only goes to the address it was saved for. */
        val client: OkHttpClient by lazy { OkHttpClient.Builder().connectionSpecs(listOf(ConnectionSpec.MODERN_TLS)).followRedirects(false).followSslRedirects(false).connectTimeout(15, TimeUnit.SECONDS).readTimeout(90, TimeUnit.SECONDS).callTimeout(120, TimeUnit.SECONDS).build() }
        private val otherKinds = Regex("embed|whisper|tts|image|dall-e|moderation|transcri|audio|realtime|rerank|imagen|veo|sora|guard|ocr", RegexOption.IGNORE_CASE)

        /** Leaves out models that can't chat, or that say they can't use tools. */
        fun read(answer: JSONObject): List<Info> {
            val list = answer.optJSONArray("data") ?: answer.optJSONArray("models") ?: return emptyList()
            return (0 until list.length()).mapNotNull { list.optJSONObject(it) }.mapNotNull { model ->
                val id = model.optString("id").ifBlank { return@mapNotNull null }
                val can = model.optJSONArray("supported_parameters")
                if (if (can != null) (0 until can.length()).none { can.optString(it) == "tools" } else otherKinds.containsMatchIn(id)) return@mapNotNull null
                val price = model.optJSONObject("pricing"); val cost = { name: String -> price?.optString(name)?.toDoubleOrNull()?.times(1_000_000) }
                val into = cost("prompt"); val out = cost("completion")
                val money = { value: Double -> "$" + java.math.BigDecimal(value).setScale(2, java.math.RoundingMode.HALF_UP).stripTrailingZeros().toPlainString() }
                Info(id, model.optString("name").ifBlank { id.removePrefix("models/") }, when {
                    into == null || out == null || into < 0 || out < 0 -> ""
                    into == 0.0 && out == 0.0 -> "Free"
                    else -> "${money(into)} in, ${money(out)} out per million tokens"
                })
            }.distinctBy { it.id }
        }
    }
}
