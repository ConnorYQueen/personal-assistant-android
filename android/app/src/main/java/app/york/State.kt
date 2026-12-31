package app.york

import android.app.Application
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.speech.tts.TextToSpeech
import android.speech.tts.Voice
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArraySet
import java.util.concurrent.atomic.AtomicInteger

class YorkApp : Application() {
    override fun onCreate() { super.onCreate()
        // The model on the phone runs in a process of its own, which needs none of this and must not touch the saved files.
        if (getProcessName().endsWith(ModelService.PROCESS)) return
        Store.start(this); Rules.self = packageName; Rules.settingsApps = try { Device.settingsApps(this) } catch (_: RuntimeException) { emptySet() }; Memory.start(this); Stats.start(this); HeadsUp.start(this); Sprites.start(this) }
}

object Store {
    private lateinit var app: Context
    private var opened: android.content.SharedPreferences? = null
    /** Opened on first use, because Android keeps it shut from a restart until the first unlock and alarms have to work before that. */
    private val prefs: android.content.SharedPreferences get() = opened ?: app.getSharedPreferences("york", Context.MODE_PRIVATE).also { opened = it }
    /** Only the times of timers and alarms, readable before the first unlock. */
    private var early: android.content.SharedPreferences? = null
    fun start(context: Context) { app = context.applicationContext; opened = null; early = context.createDeviceProtectedStorageContext().getSharedPreferences("bells", Context.MODE_PRIVATE) }

    var pairing: Pairing?
        get() = prefs.getString("url", null)?.let { Pairing(it, prefs.getString("token", "")!!, prefs.getString("pin", "")!!) }
        set(value) { prefs.edit().putString("url", value?.url).putString("token", value?.token).putString("pin", value?.pin).apply() }

    var apps: Set<String>
        get() = (prefs.getStringSet("apps", null) ?: setOf(Rules.SPOTIFY)).filterNot(Rules::neverUse).toSet()
        set(value) { val still = trusted.intersect(value); prefs.edit().putStringSet("apps", value.toSet()).putStringSet("trusted", still).apply() }

    /** Trusted apps are always a part of the apps York may use, so turning an app off also ends its trust. */
    var trusted: Set<String>
        get() = (prefs.getStringSet("trusted", null) ?: setOf(Rules.SPOTIFY)).intersect(apps)
        set(value) { prefs.edit().putStringSet("trusted", value.intersect(apps)).apply() }

    /** Texts the owner said a timed task may send every time, by task, number and exact message. */
    private var repeats: Set<String>
        get() = prefs.getStringSet("repeats", null).orEmpty()
        set(value) { prefs.edit().putStringSet("repeats", value.toSet()).apply() }
    fun sendsAlone(task: Int) = repeats.any { it.startsWith("$task|") }
    fun mayRepeat(task: Int, number: String, message: String) = "$task|$number|$message" in repeats
    @Synchronized fun allowRepeat(task: Int, number: String, message: String) { repeats += "$task|$number|$message" }
    @Synchronized fun endRepeats(task: Int) { repeats = repeats.filterNot { it.startsWith("$task|") }.toSet(); Status.changed() }

    /** What the owner calls the assistant. It's shown and spoken in the app; Android fixes the name under the icon. */
    var name: String
        get() = prefs.getString("name", null) ?: APP
        set(value) { prefs.edit().putString("name", value.filterNot(Char::isISOControl).trim().take(24).ifBlank { null }).apply(); Status.changed() }
    const val APP = "Personal Assistant"

    var wakeWord: String
        get() = prefs.getString("wake", null) ?: Wake.WORDS.first()
        set(value) { prefs.edit().putString("wake", value).apply(); Status.changed() }

    /** False if it was named before the wake phrase followed the name. */
    val wakeChosen: Boolean get() = prefs.contains("wake") || name == APP

    /** Off until the owner turns it on, because it keeps the microphone open. */
    var handsFree: Boolean
        get() = prefs.getBoolean("handsFree", false)
        set(value) { prefs.edit().putBoolean("handsFree", value).apply(); Status.changed() }

    /** What it may answer while the phone is locked. Nothing until the owner chooses. */
    var whileLocked: Set<Lookup.Kind>
        get() = prefs.getStringSet("whileLocked", null).orEmpty().mapNotNull { saved -> Lookup.Kind.entries.firstOrNull { it.name == saved } }.toSet()
        set(value) { prefs.edit().putStringSet("whileLocked", value.map { it.name }.toSet()).apply(); Status.changed() }

    /** The character: how it looks, how big it is, and whether it shows over other apps. */
    private var made: Look? = null
    var look: Look
        get() = made ?: Look.from(prefs.getString("look", null)).also { made = it }
        set(value) { made = value; prefs.edit().putString("look", value.json().toString()).apply(); Status.changed() }
    /** Whether it changes into a bathrobe late at night. Off unless the owner wants it, because the clothes they picked should stay on. */
    var robe: Boolean
        get() = prefs.getBoolean("robe", false)
        set(value) { prefs.edit().putBoolean("robe", value).apply() }
    var gameLevel: Int
        get() = prefs.getInt("gameLevel", 1).coerceIn(0, 2)
        set(value) { prefs.edit().putInt("gameLevel", value).apply() }
    var buddySize: Int
        get() = prefs.getInt("buddySize", 1).coerceIn(0, 2)
        set(value) { prefs.edit().putInt("buddySize", value).apply() }
    /** Whether the character runs around and points while the assistant uses apps. It can still pop up when called. */
    var buddyInApps: Boolean
        get() = prefs.getBoolean("buddyInApps", true)
        set(value) { prefs.edit().putBoolean("buddyInApps", value).apply(); Status.changed(); YorkService.stateChanged() }
    /** Told to run in the background: the character stays off the screen, even when called, until it's asked where it is or to show itself. */
    var background: Boolean
        get() = prefs.getBoolean("background", false)
        set(value) { prefs.edit().putBoolean("background", value).apply(); Status.changed() }
    /** Whether the character lives on the home screen, and comes and goes through doors and windows. Off until the owner turns it on. */
    var alive: Boolean
        get() = prefs.getBoolean("alive", false)
        set(value) { prefs.edit().putBoolean("alive", value).apply { if (value) putBoolean("background", false) }.apply(); Status.changed(); YorkService.stateChanged() }
    /** Whether it may tell or use the phone's own number. Android can allow this without asking, so the app asks too. */
    var knowsNumber: Boolean
        get() = prefs.getBoolean("knowsNumber", false)
        set(value) { prefs.edit().putBoolean("knowsNumber", value).apply(); Status.changed() }
    /** Whether it may open the phone's own settings and read them. It can never change them. */
    var readsSettings: Boolean
        get() = prefs.getBoolean("readsSettings", false)
        set(value) { prefs.edit().putBoolean("readsSettings", value).apply(); Status.changed() }
    var kicks: Boolean
        get() = prefs.getBoolean("kicks", true)
        set(value) { prefs.edit().putBoolean("kicks", value).apply(); Status.changed() }
    var spirit: Spirit
        get() = Spirit.entries.firstOrNull { it.name == prefs.getString("spirit", null) } ?: Spirit.CHEERFUL
        set(value) { prefs.edit().putString("spirit", value.name).apply(); Status.changed() }
    /** The version whose first opening already asked for permissions. */
    var asked: Int
        get() = prefs.getInt("asked", 0)
        set(value) { prefs.edit().putInt("asked", value).apply() }
    var buddy: Boolean
        get() = prefs.getBoolean("buddy", true)
        set(value) { prefs.edit().putBoolean("buddy", value).apply(); YorkService.stateChanged() }

    /** Apps whose notifications may be read. */
    var noticeApps: Set<String>
        get() = prefs.getStringSet("noticeApps", null).orEmpty()
        set(value) { prefs.edit().putStringSet("noticeApps", value.toSet()).apply(); Status.changed() }
    /** Timers and alarms, used by Handy only. */
    var bells: String
        get() = early!!.getString("bells", null) ?: "[]"
        set(value) { early!!.edit().putString("bells", value).commit() }
    /** Saved places the phone is in, used by Places only. */
    var inside: Set<String>
        get() = prefs.getStringSet("inside", null).orEmpty()
        set(value) { prefs.edit().putStringSet("inside", value.toSet()).apply() }

    /** Whether the model on this phone answers everyday chat, whether its file is here and checked, and its download if there is one. */
    var local: Boolean get() = prefs.getBoolean("local", false); set(value) { prefs.edit().putBoolean("local", value).apply(); Status.changed() }
    var localReady: Boolean get() = prefs.getBoolean("localReady", false); set(value) { prefs.edit().putBoolean("localReady", value).apply() }
    var localDownload: Long get() = prefs.getLong("localDownload", -1); set(value) { prefs.edit().putLong("localDownload", value).apply() }
    var localGpu: Boolean get() = prefs.getBoolean("localGpu", true); set(value) { prefs.edit().putBoolean("localGpu", value).apply() }
    var localTrouble: String get() = prefs.getString("localTrouble", "")!!; set(value) { prefs.edit().putString("localTrouble", value).apply() }
    /** Sends notes and the personality along with requests. */
    var remembers: Boolean
        get() = prefs.getBoolean("remembers", true)
        set(value) { prefs.edit().putBoolean("remembers", value).apply(); Status.changed() }
    /** Lets the owner's own model pick lasting facts out of their requests. */
    var learns: Boolean
        get() = prefs.getBoolean("learns", true)
        set(value) { prefs.edit().putBoolean("learns", value).apply(); Status.changed() }

    /** Where the weather is for. */
    var place: Lookup.Place?
        get() = prefs.getString("place", null)?.split('|')?.let { if (it.size == 3) Lookup.Place(it[0], it[1].toDoubleOrNull() ?: return null, it[2].toDoubleOrNull() ?: return null) else null }
        set(value) { prefs.edit().putString("place", value?.let { "${it.name.replace('|', ' ')}|${it.latitude}|${it.longitude}" }).apply(); Status.changed() }

    /** Where the phone was last, and when. */
    val here: Lookup.Place? get() = prefs.getString("here", null)?.split('|')?.let { if (it.size == 3) Lookup.Place(it[0], it[1].toDoubleOrNull() ?: return null, it[2].toDoubleOrNull() ?: return null) else null }
    val hereAt: Long get() = prefs.getLong("hereAt", 0)
    /** The owner agreed that a locked phone may give the weather, and so the city, of wherever it is. */
    var lockedHere: Boolean
        get() = prefs.getBoolean("lockedHere", false)
        set(value) { prefs.edit().putBoolean("lockedHere", value).apply(); Status.changed() }
    fun found(at: Lookup.Place?, seen: Long = System.currentTimeMillis()) { prefs.edit().putString("here", at?.let { "${it.name.replace('|', ' ')}|${it.latitude}|${it.longitude}" }).putLong("hereAt", seen).apply() }

    /** Listens for a reply after an answer, without the wake phrase. Only while hands-free listening is on. */
    /** Off: questions before buying, sending or deleting are only asked out loud. */
    var showsApprovals: Boolean
        get() = prefs.getBoolean("showsApprovals", false)
        set(value) { prefs.edit().putBoolean("showsApprovals", value).apply(); Status.changed() }
    var follow: Boolean
        get() = prefs.getBoolean("follow", true)
        set(value) { prefs.edit().putBoolean("follow", value).apply(); Status.changed() }

    /** True when a model runs the phone directly with the owner's API key, instead of the agent on a VPS. That's how it starts, except on a phone that was paired before this was the default. */
    var direct: Boolean
        get() = prefs.getBoolean("direct", !prefs.contains("url"))
        set(value) { prefs.edit().putBoolean("direct", value).apply(); Status.changed() }

    /** False until the owner picks one, which is also when they're told what it will be sent. */
    val providerChosen: Boolean get() = prefs.contains("provider")
    var provider: Provider
        get() = Provider.entries.firstOrNull { it.name == prefs.getString("provider", null) } ?: Provider.ANTHROPIC
        set(value) { synchronized(modelLock) { prefs.edit().putString("provider", value.name).apply(); modelVersion.incrementAndGet() }; Status.changed() }

    /** Changes with the provider, key or address, so a request can tell that it belongs to an earlier one. */
    val modelVersion = java.util.concurrent.atomic.AtomicInteger()
    private val modelLock = Any()
    class ModelSetup(val provider: Provider, val base: String?, val key: String?, val version: Int)
    /** Read together, so a key is never paired with another address. */
    fun modelSetup() = synchronized(modelLock) { ModelSetup(provider, modelBase, modelKey, modelVersion.get()) }

    /** Only used by Provider.CUSTOM. */
    val customBase: String? get() = prefs.getString("customBase", null)
    val modelBase: String? get() = if (provider == Provider.CUSTOM) customBase else provider.base

    private fun keyName(of: Provider) = if (of == Provider.ANTHROPIC) "modelKey" else "modelKey.${of.name}"

    /** Saved together with the address it belongs to, so a key can't end up being sent somewhere else. */
    fun saveKey(of: Provider, key: String?, base: String? = null) {
        val locked = key?.let(Vault::lock)
        synchronized(modelLock) {
        val edit = prefs.edit().putString(keyName(of), locked)
        if (of == Provider.CUSTOM) { if (base != customBase) edit.remove("quick.${of.name}").remove("strong.${of.name}"); edit.putString("customBase", base) }
        edit.apply(); keyed.remove(of); modelVersion.incrementAndGet()
        }
        Status.changed()
    }

    /** Each provider has its own key, kept only in encrypted form. Never log it or show it. */
    var modelKey: String?
        get() = prefs.getString(keyName(provider), null)?.let(Vault::unlock)
        set(value) = saveKey(provider, value, customBase)
    private val keyed: MutableSet<Provider> = ConcurrentHashMap.newKeySet()
    /** Remembers a yes, so drawing a screen doesn't unlock the key each time. */
    val hasModelKey: Boolean get() = provider.let { it in keyed || (modelKey != null).also { yes -> if (yes) keyed.add(it) } }
    val modelReady: Boolean get() = hasModelKey && (provider == Provider.ANTHROPIC || (quickModel != null && modelBase != null))

    /** The model for most requests, and an optional one for harder requests. Anthropic uses modelChoice instead. */
    var quickModel: String?
        get() = prefs.getString("quick.${provider.name}", null)
        set(value) { prefs.edit().putString("quick.${provider.name}", value).apply(); Status.changed() }
    var strongModel: String?
        get() = prefs.getString("strong.${provider.name}", null)
        set(value) { prefs.edit().putString("strong.${provider.name}", value).apply(); Status.changed() }

    /** How each name the owner taught it is written and said. */
    var names: Map<String, String>
        get() = Names.read(prefs.getString("names", null) ?: "{}")
        set(value) { prefs.edit().putString("names", org.json.JSONObject(value).toString()).apply(); Status.changed() }

    /** The kinds of heads-up that are on, used by HeadsUp only. */
    /** Searches now go to Bing. Whoever agreed to these two before that agreed to something else, so they're off until the owner turns them on again. */
    fun askAgain() {
        if (prefs.getBoolean("bingAsked", false)) return
        headsUps = headsUps - HeadsUp.Kind.CALLER.name; whileLocked = whileLocked - Lookup.Kind.SEARCH
        prefs.edit().putBoolean("bingAsked", true).apply()
    }

    var headsUps: Set<String>
        get() = prefs.getStringSet("headsUps", null) ?: HeadsUp.Kind.entries.filter { it.first }.map { it.name }.toSet()
        set(value) { prefs.edit().putStringSet("headsUps", value).apply(); Status.changed() }
    var lastMorning: String
        get() = prefs.getString("lastMorning", null).orEmpty()
        set(value) { prefs.edit().putString("lastMorning", value).apply() }
    fun headsUpCount(day: String): Int = if (prefs.getString("headsUpDay", null) == day) prefs.getInt("headsUpCount", 0) else 0
    fun countHeadsUp(day: String) { val now = headsUpCount(day); prefs.edit().putString("headsUpDay", day).putInt("headsUpCount", now + 1).apply() }

    /** Used by Trial only. */
    var trials: String
        get() = prefs.getString("trials", null) ?: "{}"
        set(value) { prefs.edit().putString("trials", value).apply(); Status.changed() }

    /** Used by Tasks only. */
    var tasksText: String
        get() = prefs.getString("tasks", null) ?: "[]"
        set(value) { prefs.edit().putString("tasks", value).apply(); Status.changed() }
    fun nextTaskId(): Int = (prefs.getInt("taskId", 0) + 1).also { prefs.edit().putInt("taskId", it).apply() }

    /** One of the voices in the app, or the name of one of the phone's own. Voices that need the internet are no longer used. */
    val voice: String get() = prefs.getString("voice", null)?.takeUnless { prefs.getString("voiceLabel", "")!!.endsWith("(uses the internet)") } ?: Own.all.first().id
    val voiceLabel: String get() = Own.of(voice)?.label ?: prefs.getString("voiceLabel", null) ?: "A voice on this phone"
    fun saveVoice(name: String, label: String) { prefs.edit().putString("voice", name).putString("voiceLabel", label).apply(); Status.changed() }

    var modelChoice: Brain.Choice
        get() = Brain.Choice.entries.firstOrNull { it.name == prefs.getString("model", null) } ?: Brain.Choice.AUTO
        set(value) { prefs.edit().putString("model", value.name).apply(); Status.changed() }

    val paused: Boolean get() = prefs.getBoolean("paused", false)
    private val stops = AtomicInteger()

    fun stop() { stops.incrementAndGet(); prefs.edit().putBoolean("paused", true).commit(); Status.changed() }
    /** Ends what is running or waiting now, but unlike Stop it leaves the assistant ready for the next request. */
    fun drop() { drops.incrementAndGet() }
    private val drops = AtomicInteger()
    /** For what the owner asks for directly. Timed tasks use untilStopped, so "never mind" doesn't end one that's waiting its turn. */
    fun untilDropped(): () -> Boolean { val going = untilStopped(); val began = drops.get(); return { going() && drops.get() == began } }
    fun resume() { prefs.edit().putBoolean("paused", false).commit(); Status.changed() }

    /** True until the next Stop, even if York is resumed afterwards. */
    fun untilStopped(): () -> Boolean { val began = stops.get(); return { !paused && stops.get() == began } }
}

object Status {
    private val main = Handler(Looper.getMainLooper())
    val watchers = CopyOnWriteArraySet<() -> Unit>()
    @Volatile var link = "Not connected"
        set(value) { field = value; changed() }
    val ready: Boolean get() = if (Store.direct) Store.modelReady else link == "Connected"
    val note: String get() = if (!Store.direct) link else if (Store.modelReady) "Ready" else if (Store.hasModelKey) "No model chosen yet" else "No API key yet"
    /** False when the VPS says it has no agent to pass requests to. */
    @Volatile var agent = true
        set(value) { field = value; changed() }
    /** True if there's a model or an agent for requests the phone can't do by itself. */
    val canThink: Boolean get() = ready && (Store.direct || agent)
    fun changed() { main.post { watchers.forEach { it() } } }
}

object Speaker {
    private var engine: TextToSpeech? = null
    private var ready = false
    private var waiting: (() -> Unit)? = null
    private var listing: (() -> Unit)? = null
    private var asked = 0L
    private val count = java.util.concurrent.atomic.AtomicInteger()
    private val main = Handler(Looper.getMainLooper())

    /** began: the first sound of it can be heard. */
    fun say(context: Context, text: String, began: () -> Unit = {}) { val mine = Said(text); said = mine; speak(context, text, Store.voice, mine, began) }
    private class Said(val text: String) { /** When all of it had been spoken. 0 if it was cut off, shortened, or couldn't be said. */ @Volatile var ended = 0L }
    @Volatile private var said: Said? = null
    /** The last thing said out loud, if it was said to the end, so a yes counts only for that. Null after two minutes. */
    fun heard(): String? = said?.takeIf { it.ended > 0 && SystemClock.elapsedRealtime() - it.ended < 120_000 }?.text
    /** Tests have no speaker, so they say when it's done. */
    internal fun finished() { said?.ended = SystemClock.elapsedRealtime().coerceAtLeast(1) }

    /** Lets the owner hear a voice before choosing it. */
    fun preview(context: Context, voice: String) = speak(context, "Hi, I'm ${Store.name}. This is how I sound.", voice)

    /** A quick word that the request was heard. An answer that comes right after it waits for it to finish. */
    fun ack(context: Context) { Own.of(Store.voice)?.let { hush(); Talk.ack(context, it) { phone(context, Talk.ACK, null) } } ?: speak(context, Talk.ACK, Store.voice).also { acked = SystemClock.elapsedRealtime() } }
    @Volatile private var acked = 0L

    /** Loads the voice early, so the answer starts sooner. */
    fun warm(context: Context) { Own.of(Store.voice)?.let { Talk.warm(context, it) } }

    /** Lets the owner check how a name will sound. */
    fun tryName(context: Context, sound: String) = speak(context, sound, Store.voice)

    @Synchronized private fun speak(context: Context, written: String, voice: String, mine: Said? = null, began: () -> Unit = {}) {
        val text = Names.say(written, Store.names)
        val done = { if (text.length <= 600) mine?.ended = SystemClock.elapsedRealtime().coerceAtLeast(1) }
        val own = Own.of(voice) ?: return phone(context, text, voice, began, done).also { Talk.quiet() }
        hush()
        Talk.say(context, if (text.length > 600) text.take(600) + ". The rest is on screen." else text, own, done, began) { phone(context, text, null, began, done) }
    }

    /** One of the phone's own voices. Also the backup if the ones in the app can't run. */
    @Synchronized private fun phone(context: Context, text: String, voice: String?, began: () -> Unit = {}, done: () -> Unit = {}) {
        val id = "york${count.incrementAndGet()}"
        asked = SystemClock.elapsedRealtime()
        val short = if (text.length > 600) text.take(600) + ". The rest is on screen." else text
        start(context, { waiting = it }) { engine?.let { it.setOnUtteranceProgressListener(object : android.speech.tts.UtteranceProgressListener() {
            override fun onStart(one: String?) { if (one == id) began() }
            override fun onDone(one: String?) { if (one == id) done() }
            @Deprecated("Deprecated in Java") override fun onError(one: String?) = Unit
        }); (it.voices.orEmpty().filter { one -> !one.isNetworkConnectionRequired }.let { some -> some.firstOrNull { one -> one.name == voice } ?: some.firstOrNull { one -> one.name == it.defaultVoice?.name } ?: some.filter { one -> one.locale.language == java.util.Locale.getDefault().language }.maxByOrNull(Voice::getQuality) })?.let { one -> it.voice = one }; it.setAudioAttributes(android.media.AudioAttributes.Builder().setUsage(android.media.AudioAttributes.USAGE_ASSISTANT).setContentType(android.media.AudioAttributes.CONTENT_TYPE_SPEECH).build()); it.speak(short, if (SystemClock.elapsedRealtime() - acked < 3_000) TextToSpeech.QUEUE_ADD else TextToSpeech.QUEUE_FLUSH, null, id) } }
    }

    /** The phone's own voices that speak its language and work offline, best sounding first. */
    @Synchronized fun voices(context: Context, answer: (List<Voice>) -> Unit) = start(context, { listing = it }) {
        val language = java.util.Locale.getDefault().language
        val list = try { engine?.voices.orEmpty() } catch (_: Exception) { emptySet() }
            .filter { !it.isNetworkConnectionRequired && it.locale.language == language && TextToSpeech.Engine.KEY_FEATURE_NOT_INSTALLED !in it.features.orEmpty() }
            .sortedWith(compareBy<Voice>({ it.locale.country != java.util.Locale.getDefault().country }, { -it.quality }, { it.locale.country }, { it.name }))
        main.post { answer(list) }
    }

    /** Asking for the voices waits separately, so speech or Stop in the meantime doesn't lose it. */
    private fun start(context: Context, wait: (() -> Unit) -> Unit, work: () -> Unit) {
        if (engine == null) { wait(work); engine = TextToSpeech(context.applicationContext) { status -> started(status == TextToSpeech.SUCCESS) } }
        else if (ready) work() else wait(work)
    }

    @Synchronized private fun started(ok: Boolean) {
        ready = ok
        if (!ok) { waiting = null; main.post { synchronized(this) { engine?.shutdown(); engine = null; val list = listing; listing = null; list?.invoke() } }; return }
        main.post { synchronized(this) { val work = listOfNotNull(listing, waiting); listing = null; waiting = null; work.forEach { it() } } }
    }

    /** True while it talks, so it doesn't listen to its own voice. */
    val speaking: Boolean @Synchronized get() = Talk.speaking || (waiting != null && SystemClock.elapsedRealtime() - asked < 10_000) || (ready && (engine?.isSpeaking == true || SystemClock.elapsedRealtime() - asked < 700))

    @Synchronized fun quiet() { acked = 0; Talk.quiet(); hush() }
    @Synchronized private fun hush() { waiting = null; if (ready) engine?.stop() }
}

open class Refused(message: String) : Exception(message)
/** The song wasn't in the results and nothing was tapped, so another way of finding it is still safe. */
class NoSong(message: String) : Refused(message)
