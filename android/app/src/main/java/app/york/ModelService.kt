package app.york

import android.app.Service
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.os.Looper
import android.os.Message
import android.os.Messenger
import android.os.Process
import android.os.RemoteException
import com.google.ai.edge.litertlm.Backend
import com.google.ai.edge.litertlm.Content
import com.google.ai.edge.litertlm.Contents
import com.google.ai.edge.litertlm.Conversation
import com.google.ai.edge.litertlm.ConversationConfig
import com.google.ai.edge.litertlm.Engine
import com.google.ai.edge.litertlm.EngineConfig
import com.google.ai.edge.litertlm.MessageCallback
import com.google.ai.edge.litertlm.OpenApiTool
import com.google.ai.edge.litertlm.tool
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** Runs the model that's on this phone. It has a process of its own, so if it crashes or runs out of memory the assistant carries on. What it writes is only ever shown and spoken: it's never an instruction or an approval. */
class ModelService : Service() {
    private val thread = HandlerThread("model").apply { start() }
    private val work = Handler(thread.looper)
    private var engine: Engine? = null
    @Volatile private var chat: Conversation? = null
    /** The newest request that was called off. */
    @Volatile private var dropped = -1
    @Volatile private var passed = false
    /** Tells the app at once, so the online model can start while this one is still finishing. */
    @Volatile private var onPass: (() -> Unit)? = null

    private val pass = object : OpenApiTool {
        override fun getToolDescriptionJsonString() = """{"name":"pass_on","description":"Hands what the owner just said to a smarter helper that can look things up and use the phone's apps.","parameters":{"type":"object","properties":{"reason":{"type":"string","description":"fact, news, task or unsure"}},"required":["reason"]}}"""
        override fun execute(paramsJsonString: String): String { passed = true; onPass?.invoke(); return "" }
    }

    private val door = Messenger(Handler(Looper.getMainLooper()) { message ->
        val back = message.replyTo; val id = message.arg1; val data = message.data
        when (message.what) {
            LOAD -> work.post { reply(back, if (load(data.getString("model")!!, data.getString("cache")!!, data.getBoolean("gpu"))) READY else FAILED, id) }
            ASK -> work.post { answer(back, id, data) }
            // Not on the worker, which is busy with the very answer to end.
            DROP -> { dropped = maxOf(dropped, id); try { chat?.cancelProcess() } catch (_: Exception) { } }
        }
        true
    })

    override fun onBind(intent: Intent): IBinder = door.binder

    private fun reply(back: Messenger, what: Int, id: Int, text: String = "") = try { back.send(Message.obtain(null, what, id, 0).apply { data = Bundle().apply { putString("text", text) } }) } catch (_: RemoteException) { }

    private fun load(model: String, cache: String, gpu: Boolean): Boolean = engine != null || try {
        val made = Engine(EngineConfig(modelPath = model, backend = if (gpu) Backend.GPU() else Backend.CPU(), maxNumTokens = TOKENS, cacheDir = cache))
        try { made.initialize(); engine = made; true } catch (error: Throwable) { try { made.close() } catch (_: Throwable) { }; throw error }
    } catch (_: Throwable) { false }

    /** Blocks until all of it is written. An empty answer means someone else should answer. */
    private fun answer(back: Messenger, id: Int, data: Bundle) {
        if (id <= dropped) return
        val text = try {
            val with = engine ?: error("Not loaded")
            if (chat == null || data.getBoolean("fresh")) { chat?.close(); chat = null; chat = with.createConversation(ConversationConfig(systemInstruction = Contents.of(data.getString("rules")!!), tools = listOf(tool(pass)), maxOutputToken = 90)) }
            passed = false; onPass = { reply(back, ANSWER, id) }; val said = StringBuilder(); var failed = false; val done = CountDownLatch(1)
            chat!!.sendMessageStream(Contents.of(Content.Text(data.getString("text")!!)), object : MessageCallback {
                override fun onMessage(message: com.google.ai.edge.litertlm.Message) { said.append(message.toString()) }
                override fun onDone() = done.countDown()
                override fun onError(throwable: Throwable) { failed = true; done.countDown() }
            })
            // A model that has hung can only be ended with its process. The app notices, and the online model answers.
            if (!done.await(30, TimeUnit.SECONDS)) Process.killProcess(Process.myPid())
            if (passed || failed || id <= dropped) "" else said.toString()
        } catch (_: Exception) { "" }
        // What it couldn't answer would only confuse the next answer.
        if (text.isBlank()) { try { chat?.close() } catch (_: Exception) { }; chat = null }
        reply(back, ANSWER, id, text)
    }

    /** Nobody needs it now. Only ending the process gives back all of the memory. */
    override fun onDestroy() {
        super.onDestroy()
        // At once, so a new one can't start in a process that is about to end.
        Process.killProcess(Process.myPid())
    }

    companion object {
        const val PROCESS = ":model"
        const val LOAD = 1; const val ASK = 2; const val DROP = 3
        const val READY = 11; const val FAILED = 12; const val ANSWER = 13
        private const val TOKENS = 2_048
    }
}
