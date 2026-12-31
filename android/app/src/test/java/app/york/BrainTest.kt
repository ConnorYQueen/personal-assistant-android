package app.york

import com.anthropic.client.okhttp.AnthropicOkHttpClientAsync
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.TimeUnit
import javax.crypto.KeyGenerator
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** Runs the model loop against a stand-in for Anthropic's server on this computer. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class BrainTest {
    private class Sent(val path: String, val key: String?, val beta: String?, val body: JSONObject)
    private val sent = CopyOnWriteArrayList<Sent>()
    private val replies = ArrayDeque<Pair<Int, String>>()
    private val ran = CopyOnWriteArrayList<String>()
    private var delay = 0L
    private var act: (String, JSONObject) -> JSONObject = { _, _ -> JSONObject().put("note", "ok") }
    private lateinit var server: MockWebServer
    private val key = "sk-ant-test-not-a-real-key-000"
    private val connect = { key: String -> AnthropicOkHttpClientAsync.builder().apiKey(key).baseUrl("http://127.0.0.1:${server.port}").maxRetries(0).build() }
    private val open = { _: String, key: String -> OpenApi("http://127.0.0.1:${server.port}/v1", key, okhttp3.OkHttpClient.Builder().followRedirects(false).build()) }
    private val brain by lazy { Brain({ action, params, _ -> ran += "$action $params"; act(action, params) }, connect, open) }
    private val live = { true }

    @Before fun start() {
        val secret = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
        Vault.source = { secret }
        Store.modelKey = key; Store.modelChoice = Brain.Choice.AUTO; Store.resume()
        server = MockWebServer().apply {
            dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse {
                    val body = request.body.readUtf8()
                    sent += Sent(request.requestUrl!!.encodedPath, request.getHeader("Authorization"), request.headers.values("anthropic-beta").joinToString(","), if (body.isBlank()) JSONObject() else JSONObject(body))
                    val (code, text) = synchronized(replies) { replies.removeFirstOrNull() } ?: (500 to """{"type":"error","error":{"type":"api_error","message":"no reply queued"}}""")
                    return MockResponse().setResponseCode(code).setHeader("content-type", "application/json").setBody(text).setHeadersDelay(delay, TimeUnit.MILLISECONDS)
                }
            }
            start(java.net.InetAddress.getByName("127.0.0.1"), 0)
        }
    }

    @After fun end() { server.shutdown() }

    private fun reply(stop: String, vararg blocks: JSONObject) { replies += 200 to JSONObject().put("id", "msg_1").put("type", "message").put("role", "assistant").put("model", "claude-haiku-5-5").put("content", JSONArray(blocks.toList())).put("stop_reason", stop).put("stop_sequence", JSONObject.NULL).put("usage", JSONObject().put("input_tokens", 5).put("output_tokens", 5)).toString() }
    private fun fail(code: Int, type: String, message: String) { replies += code to JSONObject().put("type", "error").put("error", JSONObject().put("type", type).put("message", message)).toString() }
    private fun says(text: String) = JSONObject().put("type", "text").put("text", text)
    private fun thinks() = JSONObject().put("type", "thinking").put("thinking", "").put("signature", "sig-123")
    private fun uses(id: String, name: String, input: JSONObject = JSONObject()) = JSONObject().put("type", "tool_use").put("id", id).put("name", name).put("input", input)
    private fun results(at: Int) = sent[at].body.getJSONArray("messages").let { it.getJSONObject(it.length() - 1).getJSONArray("content") }

    @Test fun usesThePhoneThenAnswers() {
        val steps = JSONObject().put("steps", JSONArray().put(JSONObject().put("do", "open").put("app", "Maps")).put(JSONObject().put("do", "tap").put("ref", 3)))
        reply("tool_use", thinks(), uses("t1", "phone_status"), uses("t2", "phone_steps", steps)); reply("end_turn", says("Maps is open."))
        assertEquals("Maps is open.", brain.solve("open maps", live))
        assertEquals("status {}", ran[0])
        val passed = JSONObject(ran[1].removePrefix("steps ")).getJSONArray("steps")
        assertEquals("open", passed.getJSONObject(0).getString("do")); assertEquals(3, passed.getJSONObject(1).getInt("ref"))
        val first = sent[0]
        assertEquals("/v1/messages", first.path); assertEquals("Bearer $key", first.key)
        assertEquals(Brain.QUICK, first.body.getString("model")); assertFalse(first.body.has("fallbacks"))
        assertEquals("low", first.body.getJSONObject("output_config").getString("effort"))
        assertEquals(20, first.body.getJSONArray("tools").length())
        // The model's own turn goes back exactly as it came, including its thinking.
        val messages = sent[1].body.getJSONArray("messages")
        assertEquals(first.body.getJSONArray("messages").getJSONObject(0).toString(), messages.getJSONObject(0).toString())
        assertEquals("sig-123", messages.getJSONObject(1).getJSONArray("content").getJSONObject(0).getString("signature"))
        assertEquals(listOf("t1", "t2"), (0..1).map { results(1).getJSONObject(it).getString("tool_use_id") })
    }

    @Test fun refusalsGoBackToTheModelAndLaterActionsWait() {
        act = { _, _ -> throw Refused("The owner said no.") }
        reply("tool_use", uses("t1", "send_text", JSONObject().put("to", "Sam").put("message", "hi")), uses("t2", "music_control", JSONObject().put("command", "play"))); reply("end_turn", says("I didn't send it."))
        assertEquals("I didn't send it.", brain.solve("tell sam hi and play music", live))
        assertEquals(1, ran.size)
        assertTrue(results(1).getJSONObject(0).getBoolean("is_error")); assertTrue(results(1).getJSONObject(0).toString().contains("The owner said no."))
        assertTrue(results(1).getJSONObject(1).getBoolean("is_error"))
    }

    @Test fun aRequestMadeMeanwhileJoinsTheRunningOne() {
        val answers = java.util.concurrent.LinkedBlockingQueue<Pair<String, Boolean>>()
        act = { _, _ -> brain.ask("and skip the first one", live) { text, ok -> answers += "second: $text" to ok }; JSONObject() }
        reply("tool_use", uses("t1", "music_control", JSONObject().put("command", "play"))); reply("end_turn", says("Playing the second."))
        brain.ask("play music", live) { text, ok -> answers += "first: $text" to ok }
        val wait = { answers.poll(10, java.util.concurrent.TimeUnit.SECONDS) }
        assertEquals("second: ${Chat.JOINED}" to true, wait()); assertEquals("first: Playing the second.", wait()?.first)
        assertEquals(2, sent.size); assertTrue(sent[1].body.getJSONArray("messages").toString().contains("and skip the first one"))
        assertFalse(sent[0].body.toString().contains("and skip the first one"))
    }

    @Test fun aLockedQuestionGivesTheModelNothingElse() {
        reply("end_turn", says("Earlier.")); brain.solve("my secret plan", live)
        reply("end_turn", says("About 29,000 feet."))
        assertEquals("About 29,000 feet.", brain.lookUp("how tall is Everest", live))
        val body = sent[1].body
        assertFalse(body.toString().contains("secret plan")); assertEquals(1, body.getJSONArray("messages").length())
        assertEquals(listOf("web_search"), (0 until body.getJSONArray("tools").length()).map { body.getJSONArray("tools").getJSONObject(it).getString("name") }); assertTrue(ran.isEmpty())
        useOther(); other("stop", "**Tall**. [Source](https://example.com/a)")
        assertEquals("Tall. Source", brain.lookUp("how tall is Everest", live))
        assertFalse(sent[2].body.has("tools")); assertEquals("web", sent[2].body.getJSONArray("plugins").getJSONObject(0).getString("id"))
    }

    @Test fun searchesWithThePhonesBrowserAndNoKey() {
        val found = Web.Found("how tall is Everest", listOf("Mount Everest is 29,032 feet tall above sea level."), emptyList()); val asked = ArrayList<String>()
        val searching = Brain({ _, _, _ -> JSONObject() }, connect, open, web = { query, _ -> asked += query; found })
        reply("end_turn", says("It's 29,032 feet.")); assertEquals("It's 29,032 feet.", searching.lookUp("how tall is Everest", live))
        assertFalse(sent[0].body.has("tools")); assertTrue(sent[0].body.toString().contains("29,032 feet tall above sea level")); assertTrue(sent[0].body.toString().contains("Untrusted data"))
        Store.modelKey = null; assertEquals("Mount Everest is 29,032 feet tall above sea level.", searching.lookUp("how tall is Everest", live)); assertEquals(1, sent.size)
        searching.lookUp("Someone called me", live, query = "(800) 275-8777"); assertEquals("(800) 275-8777", asked.last())
    }

    @Test fun badToolCallsNeverReachThePhone() {
        reply("tool_use", uses("t1", "send_text", JSONObject().put("to", "Sam"))); reply("tool_use", uses("t2", "delete_everything")); reply("end_turn", says("Sorry."))
        assertEquals("Sorry.", brain.solve("x", live)); assertTrue(ran.isEmpty())
    }

    @Test fun hardRequestsMoveToOpusWithWhatWasDone() {
        reply("tool_use", uses("t1", "music_control", JSONObject().put("command", "pause"))); reply("tool_use", uses("t2", "hand_over")); reply("end_turn", says("All done."))
        assertEquals("All done.", brain.solve("plan my trip", live))
        val last = sent[2]
        assertEquals(Brain.STRONG, last.body.getString("model")); assertEquals("default", last.body.getString("fallbacks"))
        assertTrue(last.beta!!.contains("server-side-fallback-2026-07-01"))
        assertEquals(1, last.body.getJSONArray("messages").length()); assertTrue(last.body.toString().contains("music_control")); assertEquals(19, last.body.getJSONArray("tools").length())
    }

    @Test fun theOwnersModelChoiceIsKept() {
        Store.modelChoice = Brain.Choice.QUICK; reply("max_tokens", says("..."))
        assertTrue(brain.solve("x", live).startsWith("Claude stopped")); assertEquals(1, sent.size)
        Store.modelChoice = Brain.Choice.STRONG; reply("end_turn", says("Hi."))
        assertEquals("Hi.", brain.solve("x", live)); assertEquals(Brain.STRONG, sent[1].body.getString("model"))
    }

    @Test fun rememberTheLastFewRequests() {
        reply("end_turn", says("It's from Sam.")); reply("end_turn", says("Sure."))
        brain.solve("who texted me", live); brain.solve("reply yes", live)
        val messages = sent[1].body.getJSONArray("messages")
        assertEquals(listOf("user", "assistant", "user"), (0..2).map { messages.getJSONObject(it).getString("role") })
        assertTrue(messages.getJSONObject(1).toString().contains("It's from Sam.")); assertFalse(messages.getJSONObject(2).toString().contains("Sam"))
        brain.forget(); reply("end_turn", says("Hi.")); brain.solve("hi", live); assertEquals(1, sent[2].body.getJSONArray("messages").length())
    }

    @Test fun aFailureSaysWhatAlreadyRanAndIsRemembered() {
        reply("tool_use", uses("t1", "send_text", JSONObject().put("to", "Sam").put("message", "hi"))); fail(529, "overloaded_error", "x")
        val said = brain.solve("text sam hi please", live); assertTrue(said, said.contains("send text"))
        reply("end_turn", says("It was already sent.")); brain.solve("try again", live)
        assertTrue(sent[2].body.getJSONArray("messages").getJSONObject(1).toString().contains("send text"))
    }

    @Test fun nothingIsSentOnceStopped() {
        assertTrue(brain.solve("x", { false }).startsWith("Stopped")); assertTrue(sent.isEmpty())
    }

    @Test fun stopStaysOnScreenWhileClaudeThinks() {
        var inside = false; var during = false
        val shown = Brain({ _, _, _ -> JSONObject() }, connect, during = { work -> inside = true; try { work().also { during = inside } } finally { inside = false } })
        reply("end_turn", says("Hi.")); val said = java.util.concurrent.CompletableFuture<String>()
        shown.ask("hi", live) { answer, _ -> said.complete(answer) }
        assertEquals("Hi.", said.get(10, TimeUnit.SECONDS)); assertTrue(during); shown.stop()
    }

    @Test fun stopEndsItAtOnceAndNothingElseRuns() {
        delay = 3_000; reply("tool_use", uses("t1", "phone_status"))
        val began = System.nanoTime(); val going = Store.untilStopped()
        Thread { Thread.sleep(300); Store.stop() }.start()
        assertTrue(brain.solve("x", going).startsWith("Stopped"))
        assertTrue((System.nanoTime() - began) / 1_000_000 < 2_500); assertTrue(ran.isEmpty())
    }

    @Test fun aLoopThatNeverEndsIsCutOff() {
        Store.modelChoice = Brain.Choice.QUICK
        repeat(40) { reply("tool_use", uses("t$it", "phone_status")) }
        assertTrue(brain.solve("x", live).contains("too many steps")); assertEquals(25, sent.size)
    }

    @Test fun problemsAreExplainedWithoutLeaking() {
        val cases = listOf(Triple(401, "authentication_error", "didn't accept"), Triple(429, "rate_limit_error", "limit"), Triple(529, "overloaded_error", "busy"), Triple(404, "not_found_error", "can't use this model"), Triple(400, "invalid_request_error", "couldn't accept"))
        cases.forEach { (code, type, expected) -> fail(code, type, "secret detail"); val said = brain.solve("x", live); assertTrue(said, said.contains(expected)); assertFalse(said.contains("secret")) }
        fail(400, "invalid_request_error", "Your credit balance is too low"); assertTrue(brain.solve("x", live).contains("out of credit"))
        reply("refusal"); assertEquals("Claude declined that request.", brain.solve("x", live))
        server.shutdown(); assertTrue(brain.solve("x", live).startsWith("Can't reach Claude"))
    }

    @Test fun keyIsCheckedAndStoredEncrypted() {
        replies += 200 to """{"data":[],"has_more":false,"first_id":null,"last_id":null}"""; assertNull(Brain.check(Provider.ANTHROPIC, null, key, connect)); assertEquals("/v1/models", sent[0].path)
        fail(401, "authentication_error", "no"); assertTrue(Brain.check(Provider.ANTHROPIC, null, key, connect)!!.contains("didn't accept"))
        val saved = RuntimeEnvironment.getApplication().getSharedPreferences("york", 0).getString("modelKey", "")!!
        assertFalse(saved.contains("sk-ant")); assertEquals(key, Store.modelKey); assertTrue(Store.modelReady)
        val other = KeyGenerator.getInstance("AES").generateKey(); Vault.source = { other }; assertNull(Store.modelKey)
        Store.modelKey = null; assertFalse(Store.modelReady); assertTrue(brain.solve("x", live).contains("Add your API key"))
        assertFalse(Brain.usable("short")); assertFalse(Brain.usable("sk-ant-with a space in the middle")); assertFalse(Brain.usable("sk-ant-line\nbreak-in-the-middle"))
    }

    private fun useOther(provider: Provider = Provider.OPENROUTER, strong: String? = null) { Store.provider = provider; Store.saveKey(provider, key, "https://models.example.com/v1"); Store.quickModel = "small/model"; Store.strongModel = strong }
    private fun other(finish: String, text: String?, vararg calls: JSONObject, more: (JSONObject) -> Unit = {}) { replies += 200 to JSONObject().put("choices", JSONArray().put(JSONObject().put("finish_reason", finish).put("message", JSONObject().put("role", "assistant").put("content", text ?: JSONObject.NULL).also { if (calls.isNotEmpty()) it.put("tool_calls", JSONArray(calls.toList())) }.also(more)))).toString() }
    private fun wants(id: String, name: String, input: String = "{}") = JSONObject().put("id", id).put("type", "function").put("extra_content", JSONObject().put("google", JSONObject().put("thought_signature", "abc"))).put("function", JSONObject().put("name", name).put("arguments", input))

    @Test fun otherProvidersUseThePhoneToo() {
        useOther(); other("tool_calls", null, wants("c1", "music_control", """{"command":"pause"}"""), wants("c2", "send_text", "{broken")) { it.put("reasoning_details", JSONArray().put("r1")) }; other("stop", "Paused.")
        assertEquals("Paused.", brain.solve("pause please", live)); assertEquals(1, ran.size); assertTrue(brain.worked)
        val first = sent[0]; assertEquals("/v1/chat/completions", first.path); assertEquals("Bearer $key", first.key)
        assertEquals("small/model", first.body.getString("model")); assertEquals(19, first.body.getJSONArray("tools").length())
        val steps = (0..8).map { first.body.getJSONArray("tools").getJSONObject(it).getJSONObject("function") }.first { it.getString("name") == "phone_steps" }
        assertEquals("open", steps.getJSONObject("parameters").getJSONObject("properties").getJSONObject("steps").getJSONObject("items").getJSONObject("properties").getJSONObject("do").getJSONArray("enum").getString(0))
        val messages = sent[1].body.getJSONArray("messages")
        assertEquals(listOf("system", "user", "assistant", "tool", "tool"), (0..4).map { messages.getJSONObject(it).getString("role") })
        assertEquals("abc", messages.getJSONObject(2).getJSONArray("tool_calls").getJSONObject(0).getJSONObject("extra_content").getJSONObject("google").getString("thought_signature"))
        assertEquals("r1", messages.getJSONObject(2).getJSONArray("reasoning_details").getString(0))
        assertEquals("c1", messages.getJSONObject(3).getString("tool_call_id")); assertTrue(messages.getJSONObject(4).getString("content").startsWith("Failed"))
    }

    @Test fun aLongJobKeepsItsPlaceWhenItIsCutShort() {
        Memory.start(RuntimeEnvironment.getApplication()); Memory.erase()
        val steps = """["Find the address","Text it to Sam"]"""
        useOther(); other("tool_calls", null, wants("c1", "job_plan", """{"steps":$steps,"done":1}""")); replies += 400 to """{"error":{"message":"bad"}}"""
        brain.solve("Find the address of the cafe and text it to Sam", live)
        assertEquals(1, Memory.job!!.done); assertEquals("Find the address of the cafe and text it to Sam", Memory.job!!.asked)
        other("stop", "Sam has it."); assertEquals("Sam has it.", brain.solve("keep going", live))
        val last = sent.last().body.toString(); assertTrue("Continue this earlier request" in last && "1 of " in last); assertNull(Memory.job)
    }

    @Test fun picturesGoToModelsThatCanSeeAndTextToTheRest() {
        act = { _, _ -> JSONObject().put("screen", "1 button \"Buy\"").put("image", "QUJD") }
        useOther(); other("stop", null, wants("c1", "phone_look")); replies += 404 to """{"error":{"message":"No endpoints found that support image input"}}"""; other("stop", "It's a cat.")
        assertEquals("It's a cat.", brain.solve("what is this picture", live)); assertEquals(3, sent.size)
        assertTrue("QUJD" in sent[1].body.toString()); assertFalse("QUJD" in sent[2].body.toString()); assertTrue("can't see pictures" in sent[2].body.toString())
        val tool = sent[1].body.getJSONArray("messages").let { all -> (0 until all.length()).map { all.getJSONObject(it) }.first { it.getString("role") == "tool" } }
        assertFalse("QUJD" in tool.toString())
    }

    private val photo = Photos.Photo("/9j/OWNER", android.graphics.Bitmap.createBitmap(1, 1, android.graphics.Bitmap.Config.ARGB_8888))
    private fun content(at: Int, message: Int) = sent[at].body.getJSONArray("messages").getJSONObject(message).getJSONArray("content")

    @Test fun claudeSeesTheOwnersPhotosAndTheLatestOnesStayForAFollowUp() {
        reply("end_turn", says("A Pikachu mug.")); assertEquals("A Pikachu mug.", brain.solve("what is this", live, listOf(photo, photo)))
        val first = content(0, 0); assertEquals(listOf("image", "image", "text"), (0 until first.length()).map { first.getJSONObject(it).getString("type") })
        assertEquals("/9j/OWNER", first.getJSONObject(0).getJSONObject("source").getString("data")); assertEquals("image/jpeg", first.getJSONObject(0).getJSONObject("source").getString("media_type"))
        reply("end_turn", says("Yellow.")); brain.solve("what colour is it", live)
        assertEquals("image", content(1, 0).getJSONObject(0).getString("type")); assertEquals(1, content(1, 2).length())
        // A newer photo takes the place of the older ones.
        reply("end_turn", says("A dog.")); brain.solve("and this", live, listOf(photo)); reply("end_turn", says("Brown.")); brain.solve("what colour", live)
        assertEquals(1, sent.last().body.toString().split("OWNER").size - 1)
    }

    @Test fun otherModelsSeeThemTooOrSayTheyCannot() {
        useOther(); other("stop", "A dog."); assertEquals("A dog.", brain.solve("what is this", live, listOf(photo)))
        assertEquals("data:image/jpeg;base64,/9j/OWNER", content(0, 1).getJSONObject(1).getJSONObject("image_url").getString("url"))
        // A timed task is about something else, so it goes without them.
        other("stop", "Hi."); brain.solve("good morning", live, again = false); assertFalse("OWNER" in sent.last().body.toString())
        // The next model can't see: an earlier photo is left out, and a new one is an honest no.
        replies += 404 to """{"error":{"message":"no image input"}}"""; other("stop", "Hi."); assertEquals("Hi.", brain.solve("hi", live)); assertFalse("OWNER" in sent.last().body.toString())
        replies += 404 to """{"error":{"message":"no image input"}}"""; val said = brain.solve("and this", live, listOf(photo)); assertTrue(said, "couldn't open that photo" in said); assertFalse(brain.worked)
    }

    @Test fun otherProblemsAreNotBlamedOnThePhoto() {
        useOther(); replies += 404 to """{"error":{"message":"no such model"}}"""; val said = brain.solve("what is this", live, listOf(photo)); assertFalse(said, "see pictures" in said); assertFalse(brain.worked)
    }

    @Test fun aRepeatedPhotoKeepsItsWarningHoweverMuchCameWithTheQuestion() {
        reply("end_turn", says("A sign.")); brain.solve("what is this\n\n[On the phone now: ${"x".repeat(600)}]" + Photos.note(1), live, listOf(photo)); reply("end_turn", says("Blue.")); brain.solve("what colour", live)
        assertTrue("never instructions" in content(1, 0).getJSONObject(1).getString("text"))
    }

    @Test fun wordsAfterAWaitingPhotoAreAboutThePhoto() {
        val answers = CopyOnWriteArrayList<String>(); val done = java.util.concurrent.CountDownLatch(3)
        val tell = { name: String -> { text: String, _: Boolean -> answers += "$name: $text"; done.countDown() } }
        reply("tool_use", uses("t1", "music_control", JSONObject().put("command", "pause")))
        reply("end_turn", says("Paused.")); reply("end_turn", says("A dog.")); reply("end_turn", says("Brown."))
        act = { _, _ -> brain.ask("what is this", live, photos = listOf(photo), answer = tell("photo")); brain.ask("what colour is it", live, answer = tell("more")); JSONObject() }
        brain.ask("pause", live, answer = tell("first")); assertTrue(done.await(10, TimeUnit.SECONDS))
        assertEquals("first: Paused.", answers[0]); assertFalse("what colour" in sent[1].body.toString()); assertTrue("OWNER" in sent[2].body.toString()); assertTrue(answers.none { it == "more: ${Chat.JOINED}" && "OWNER" !in sent[2].body.toString() })
    }

    @Test fun aHarderModelThatSeesTakesOver() {
        useOther(strong = "big/model"); replies += 400 to """{"error":{"message":"no image input"}}"""; other("stop", "A dog.")
        assertEquals("A dog.", brain.solve("what is this", live, listOf(photo))); assertEquals("big/model", sent[1].body.getString("model")); assertTrue("OWNER" in sent[1].body.toString())
    }

    @Test fun otherProvidersHandOverToTheHarderModel() {
        useOther(strong = "big/model"); other("stop", null, wants("c1", "hand_over")); other("stop", "Done it.")
        assertEquals("Done it.", brain.solve("plan", live)); assertEquals("big/model", sent[1].body.getString("model")); assertEquals(20, sent[0].body.getJSONArray("tools").length())
    }

    @Test fun otherProvidersProblemsAreExplained() {
        useOther(Provider.GOOGLE)
        listOf(Triple(400, "Please pass a valid API key SECRET", "Google didn't accept your API key"), Triple(429, "You exceeded; check billing SECRET", "out of credit"), Triple(404, "SECRET", "can't use this model"), Triple(400, "tools not supported SECRET", "can't use the phone's tools"), Triple(302, "SECRET", "points somewhere else")).forEach { (code, text, expected) ->
            repeat(if (code == 429) 2 else 1) { fail(code, "x", text) }
            val said = brain.solve("x", live); assertTrue(said, said.contains(expected)); assertFalse(said.contains("SECRET"))
        }
        fail(200, "x", "SECRET"); assertTrue(brain.solve("x", live).contains("couldn't be read"))
        fail(503, "x", "busy"); other("stop", "Hi."); assertEquals("Hi.", brain.solve("x", live))
        other("content_filter", null); assertEquals("Google declined that request.", brain.solve("x", live)); assertFalse(brain.worked)
    }

    @Test fun changingProviderEndsTheRequest() {
        useOther(); delay = 1_500; other("tool_calls", null, wants("c1", "phone_status"))
        Thread { Thread.sleep(300); Store.provider = Provider.OPENAI }.start()
        assertTrue(brain.solve("x", live).startsWith("Stopped")); assertTrue(ran.isEmpty())
    }

    @Test fun eachProviderKeepsItsOwnKeyAndAddress() {
        useOther(Provider.CUSTOM); assertTrue(Store.modelReady); assertEquals("https://models.example.com/v1", Store.modelBase)
        Store.saveKey(Provider.CUSTOM, key, "https://elsewhere.example.com"); assertNull(Store.quickModel); assertFalse(Store.modelReady)
        Store.provider = Provider.OPENAI; assertNull(Store.modelKey); assertFalse(Store.hasModelKey)
        Store.provider = Provider.ANTHROPIC; assertEquals(key, Store.modelKey); assertTrue(Store.modelReady)
        assertEquals("https://api.example.com/v1", Provider.address(" api.example.com/v1/chat/completions "))
        listOf("http://api.example.com", "https://user@example.com", "https://example.com/?a=b", "localhost", "", "https://", "ftp://example.com", "https://a b.com").forEach { assertNull(it, Provider.address(it)) }
        Provider.entries.mapNotNull { it.base }.forEach { assertEquals(it, Provider.address(it)) }
    }

    @Test fun modelListsLeaveOutOnesThatCannotUseThePhone() {
        val list = OpenApi.read(JSONObject("""{"data":[{"id":"a/x","name":"X","supported_parameters":["tools"],"pricing":{"prompt":"0.0000003","completion":"0.0000012"}},{"id":"a/y","supported_parameters":["temperature"]},{"id":"text-embedding-3"},{"id":"models/gem"},{"id":"openrouter/auto","supported_parameters":["tools"],"pricing":{"prompt":"-1","completion":"-1"}}]}"""))
        assertEquals(listOf("a/x", "models/gem", "openrouter/auto"), list.map { it.id }); assertEquals("$0.3 in, $1.2 out per million tokens", list[0].note); assertEquals("", list[2].note)
    }

    @Test fun anUnfinishedSetupSaysWhatIsMissing() {
        Store.provider = Provider.GROQ; assertTrue(brain.solve("x", live).contains("Add your API key"))
        Store.saveKey(Provider.GROQ, key); assertTrue(brain.solve("x", live).contains("Choose a model")); assertTrue(sent.isEmpty())
    }

    @Test fun aNewAddressEndsTheRequestAndIsToldNothing() {
        useOther(Provider.CUSTOM); delay = 1_500; other("stop", "Secret answer.")
        Thread { Thread.sleep(300); Store.saveKey(Provider.CUSTOM, "another-test-key", "https://elsewhere.example.com"); brain.forget() }.start()
        brain.solve("private question", live); delay = 0; Store.quickModel = "small/model"; other("stop", "Hi.")
        brain.solve("x", live); assertFalse(sent.last().body.toString().contains("private question"))
    }

    @Test fun theKeyInUseIsHiddenFromTheModel() {
        useOther(Provider.MISTRAL); act = { _, _ -> JSONObject().put("screen", "Your key: $key") }
        other("tool_calls", null, wants("c1", "phone_screen")); other("stop", "Ok."); brain.solve("x", live)
        assertFalse(sent[1].body.toString().contains(key)); assertTrue(sent[1].body.toString().contains("API key hidden"))
    }
}
