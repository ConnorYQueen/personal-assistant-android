package app.york.speedtest

import com.google.ai.edge.litertlm.*
import java.io.File
import java.util.concurrent.CountDownLatch

/** The model on this phone. It hears sound itself and answers in text. Nothing leaves the phone. */
class Brain(model: File, cache: File, gpu: Boolean) : AutoCloseable {
    private val engine = Engine(EngineConfig(modelPath = model.path, backend = if (gpu) Backend.GPU() else Backend.CPU(), audioBackend = Backend.CPU(), maxNumTokens = 4_096, cacheDir = cache.path))
    private var chat: Conversation? = null

    /** firstMs: from the end of the speech to the first words or handover. */
    class Reply(val text: String, val jobs: List<String>, val firstMs: Long, val allMs: Long, val error: String?)

    private val jobs = ArrayList<String>()

    /** Stands in for the assistant that works the apps. In this test nothing is really done. */
    private val helper = object : OpenApiTool {
        override fun getToolDescriptionJsonString() = """{"name":"do_task","description":"Hands work in the phone's apps to a helper that can operate them: ordering, texting, calls, music, timers, anything in an app.","parameters":{"type":"object","properties":{"request":{"type":"string","description":"Everything the owner asked for, with every name, place, number and detail, in their own words."}},"required":["request"]}}"""
        override fun execute(paramsJsonString: String): String { heard(paramsJsonString); return """{"status":"in progress, not done yet","say":"Tell the owner you are on it, in a few words. Never say it is done, sent or ordered."}""" }
    }
    @Volatile private var onJob: (() -> Unit)? = null
    private fun heard(job: String) { synchronized(jobs) { jobs += (try { org.json.JSONObject(job).optString("request") } catch (_: Exception) { "" }).ifBlank { job } }; onJob?.invoke() }

    fun load() { engine.initialize(); fresh() }

    fun fresh() {
        chat?.close()
        chat = engine.createConversation(ConversationConfig(systemInstruction = Contents.of(RULES), tools = listOf(tool(helper)), maxOutputToken = 160))
    }

    /** Blocks until the whole answer is there. words gets each new bit of text as it's written. */
    fun ask(wav: ByteArray, words: (String) -> Unit): Reply {
        val open = chat ?: error("Not loaded"); val start = System.nanoTime(); fun ms() = (System.nanoTime() - start) / 1_000_000
        var first = -1L; var error: String? = null; val text = StringBuilder(); val done = CountDownLatch(1); synchronized(jobs) { jobs.clear() }
        onJob = { if (first < 0) first = ms() }
        open.sendMessageStream(Contents.of(Content.AudioBytes(wav)), object : MessageCallback {
            override fun onMessage(message: Message) { val more = message.toString(); if (more.isNotEmpty()) { if (first < 0) first = ms(); text.append(more); words(more) } }
            override fun onDone() = done.countDown()
            override fun onError(throwable: Throwable) { error = throwable.message ?: throwable.javaClass.simpleName; done.countDown() }
        })
        done.await(); onJob = null
        return Reply(text.toString().trim(), synchronized(jobs) { jobs.toList() }, if (first < 0) ms() else first, ms(), error)
    }

    override fun close() { chat?.close(); chat = null; engine.close() }

    companion object {
        const val RULES = "You are a friendly voice assistant on the owner's phone. You hear them speak. Talk like a person: one or two short sentences, no lists, no symbols. If they want something done on the phone, call do_task with every detail they gave. If a needed detail is missing, ask for it. Otherwise just chat."
    }
}
