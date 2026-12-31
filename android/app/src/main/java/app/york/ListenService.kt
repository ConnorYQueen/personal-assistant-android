package app.york

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.MediaRecorder
import android.media.ToneGenerator
import android.media.audiofx.AcousticEchoCanceler
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import org.vosk.Model
import kotlin.concurrent.thread

/** Waits for the wake phrase from any app, then hears one request. Android shows its microphone indicator the whole time. */
class ListenService : Service() {
    private val main = Handler(Looper.getMainLooper())
    @Volatile private var alive = false
    private var worker: Thread? = null
    private var hearing: Hearing? = null
    private var awake: PowerManager.WakeLock? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == OFF) { Store.handsFree = false; stopSelf(); return START_NOT_STICKY }
        val shown = notification(this, "Say \"Hey ${Store.wakeWord}\" to ask for something", true)
        val microphone = ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
        // The location type lets questions about here be answered with the app closed. Listening must work without it.
        try { try { startForeground(1, shown, if (Here.allowed(this)) microphone or ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION else microphone) } catch (error: Exception) { if (Here.allowed(this)) startForeground(1, shown, microphone) else throw error } }
        catch (_: Exception) { refused(this); stopSelf(); return START_NOT_STICKY }
        if (!Store.handsFree) { stopSelf(); return START_NOT_STICKY }
        if (intent?.action == TALK && alive) { if (!attending && !busy && !Store.paused) { attending = true; main.post { attend() } }; return START_NOT_STICKY }
        if (!alive) {
            alive = true
            Speaker.warm(this)
            awake = getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "york:listening").apply { setReferenceCounted(false) }
            worker = thread(name = "wake") { listen() }
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        alive = false; worker?.interrupt()
        hearing?.cancel(); hearing = null
        awake?.let { if (it.isHeld) it.release() }
        if (state != State.BLOCKED && state != State.BROKEN) state = State.OFF
        attending = false; settle(); Music.release(this)
        super.onDestroy()
    }

    private fun listen() {
        var model: Model? = null; var wake: Wake? = null; var word = ""; var mic: Mic? = null; var checked = 0L
        val sound = ShortArray(Wake.CHUNK)
        try {
            model = Wake.model(this)
            if (!Store.wakeChosen) Wake.spoken(Store.name)?.takeIf { Wake.knows(model, it) }?.let { Store.wakeWord = it }
            while (alive) {
                if (Store.paused || attending || busy || Speaker.speaking) {
                    mic?.release(); mic = null; wake?.restart()
                    if (Store.paused || busy) settle()
                    show(if (Store.paused) State.PAUSED else State.ON)
                    if (Store.paused) awake?.release()
                    Thread.sleep(if (Store.paused) 500 else 150); continue
                }
                awake?.acquire()
                next?.let { reply ->
                    next = null
                    if (mayFollow(reply)) { mic?.release(); mic = null; attending = true; main.post { attend(reply) } }
                }
                if (attending) continue
                val now = SystemClock.elapsedRealtime()
                if (mic != null && now - checked > 1_000) {
                    checked = now
                    if (mic.cleans != Music.loud(this)) { mic.release(); mic = null; wake?.restart() }
                    else show(if (mic.taken) State.TAKEN else State.ON)
                }
                if (word != Store.wakeWord) { wake?.close(); word = Store.wakeWord; wake = Wake(model, word) }
                if (mic == null) {
                    mic = microphone()
                    if (mic == null) { show(State.NO_MIC); Thread.sleep(2_000); continue }
                    checked = SystemClock.elapsedRealtime(); show(State.ON)
                }
                val count = mic.record.read(sound, 0, sound.size)
                if (count <= 0) { mic.release(); mic = null; Thread.sleep(500); continue }
                if (wake!!.hears(sound, count)) { mic.release(); mic = null; attending = true; main.post { attend(woke = true) } }
            }
        } catch (_: InterruptedException) {
        } catch (error: Throwable) { show(State.BROKEN); main.post { stopSelf() } }
        finally { mic?.release(); wake?.close(); model?.close() }
    }

    /** An old listener that is still finishing must not overwrite the state of a new one. */
    private fun show(now: State) { if (alive) state = now }

    /** cleans: this one removes the phone's own sound from what it hears, as in a speakerphone call. */
    private class Mic(val record: AudioRecord, val cleans: Boolean) {
        private val canceler = if (cleans && AcousticEchoCanceler.isAvailable()) try { AcousticEchoCanceler.create(record.audioSessionId)?.apply { enabled = true } } catch (_: RuntimeException) { null } else null
        /** Android gives silence to this app while a more important one uses the microphone. */
        val taken: Boolean get() = record.activeRecordingConfiguration?.isClientSilenced == true
        fun release() { canceler?.release(); record.release() }
    }

    /** While music plays from the phone itself, the ordinary microphone mostly hears the music. */
    private fun microphone(): Mic? = Music.loud(this).let { loud -> open(loud) ?: if (loud) open(false)?.let { Mic(it.record, true) } else null }

    private fun open(cleans: Boolean): Mic? = try {
        if (!Setup.has(this, Manifest.permission.RECORD_AUDIO)) null
        else AudioRecord.Builder().setAudioSource(if (cleans) MediaRecorder.AudioSource.VOICE_COMMUNICATION else MediaRecorder.AudioSource.VOICE_RECOGNITION)
            .setAudioFormat(AudioFormat.Builder().setSampleRate(Wake.RATE).setChannelMask(AudioFormat.CHANNEL_IN_MONO).setEncoding(AudioFormat.ENCODING_PCM_16BIT).build())
            // The call microphone would otherwise stop other apps from recording.
            .setBufferSizeInBytes(Wake.RATE * 2).setPrivacySensitive(false).build().let {
                it.takeIf { mic -> mic.state == AudioRecord.STATE_INITIALIZED }?.apply { startRecording() }?.let { mic -> Mic(mic, cleans) } ?: run { it.release(); null }
            }
    } catch (_: SecurityException) { null } catch (_: IllegalStateException) { null } catch (_: UnsupportedOperationException) { null }

    /** A song's words must not be taken for a reply, so with music on it only listens if it asked something. */
    private fun mayFollow(reply: Reply) = (Approvals.pending?.let { it.question != null && it.question == Speaker.heard() } ?: Store.follow) && !getSystemService(android.app.KeyguardManager::class.java).isDeviceLocked &&
        SystemClock.elapsedRealtime() - reply.at < 120_000 && (Approvals.pending?.question != null || if (reply.asked) chain < (if (Games.front) 400 else 8) else chain < 3 && !Music.on(this))

    /** reply is set when it listens for an answer without having heard the wake phrase. */
    private fun attend(reply: Reply? = null, woke: Boolean = false) {
        following = reply != null
        if (!alive || Store.paused || busy) { attending = false; return }
        val live = Store.untilStopped()
        chain = if (reply == null) 0 else chain + 1
        Speaker.quiet(); Speaker.warm(this)
        // While a question is open the music stops, so a lyric can't answer it.
        Music.hold(this, pause = YorkService.current?.busy != true || Approvals.pending != null)
        val tone = try { ToneGenerator(AudioManager.STREAM_MUSIC, 60).apply { startTone(ToneGenerator.TONE_PROP_BEEP, 120) } } catch (_: RuntimeException) { null }
        YorkService.stateChanged()
        // Wait for the tone to end so the phone doesn't hear itself.
        main.postDelayed({
            tone?.release()
            if (!alive || !live() || busy) { attending = false; Music.release(this); YorkService.stateChanged(); return@postDelayed }
            hearing = Hearing(this) { heard, problem ->
                hearing = null; attending = false; YorkService.stateChanged(); if (heard.isNotBlank()) Local.warm(this)
                val said = Rules.withoutWake(heard, Store.wakeWord)
                if (woke) { Stats.count(Stats.WOKE); if (heard.isBlank()) Stats.count(Stats.SILENT) }
                if (Approvals.pending?.question != null && (if (heard.isBlank()) (Hearing.answering?.second != null).also { if (it) Approvals.again(this) } else Approvals.hear(this, said))) {}
                else if (heard.isNotBlank()) { if (reply == null || reply.asked || !Rules.closes(said)) Chat.handle(this, said, aloud = true) }
                else if (problem != null && reply == null) { Chat.add(false, problem); Speaker.say(this, "I didn't catch that.") }
                // After the request is handled, so music that was just paused on request doesn't start again.
                main.postDelayed({ if (!attending) Music.release(this) }, 400)
            }.also { it.start() }
        }, 220)
    }

    enum class State(val note: String) {
        OFF("Off"), ON("Listening"), PAUSED("Paused until you let it work again"), NO_MIC("Waiting for the microphone"), TAKEN("Another app is using the microphone"),
        BLOCKED("Android stopped it. Open the app to start it again"), BROKEN("Something went wrong. Turn it off and on again")
    }

    companion object {
        private const val OFF = "off"
        private const val TALK = "talk"
        private class Reply(val asked: Boolean, val at: Long)
        @Volatile private var next: Reply? = null
        /** How many times in a row it has listened without the wake phrase. */
        private var chain = 0

        /** Listens again once the answer has been spoken. asked: the answer was a question or an offer. */
        fun follow(asked: Boolean) { next = Reply(asked, SystemClock.elapsedRealtime()) }
        fun settle() { next = null }
        /** Whether a question asked out loud can be answered out loud. */
        fun canAnswer(context: Context) = state == State.ON && !Store.paused && !busy && !context.getSystemService(android.app.KeyguardManager::class.java).isDeviceLocked

        private const val CHANNEL = "listening"
        @Volatile var state = State.OFF
            private set(value) { if (field != value) { field = value; Status.changed() } }
        /** True while a request is being heard after the wake phrase. */
        @Volatile var attending = false
            private set
        /** It listens by itself after an answer, rather than because it was called. */
        @Volatile var following = false
            private set
        /** The microphone button in the app is using the microphone. */
        @Volatile var busy = false

        /** Android only lets an app start using the microphone while it's open, so this is called whenever it is. */
        fun update(context: Context) {
            val intent = Intent(context, ListenService::class.java)
            if (!Store.handsFree || !Setup.has(context, Manifest.permission.RECORD_AUDIO)) { context.stopService(intent); state = State.OFF; return }
            // Not startForegroundService: Android closes the whole app if that is followed by a refused microphone.
            if (YorkService.current == null) { context.stopService(intent); state = State.OFF; return }
            try { context.startService(intent) } catch (_: IllegalStateException) { refused(context) } catch (_: SecurityException) { refused(context) }
        }

        private fun refused(context: Context) {
            state = State.BLOCKED
            context.getSystemService(NotificationManager::class.java).notify(2, notification(context, "Tap to start listening for \"Hey ${Store.wakeWord}\" again", false))
        }

        private fun notification(context: Context, text: String, running: Boolean): Notification {
            val manager = context.getSystemService(NotificationManager::class.java)
            manager.createNotificationChannel(NotificationChannel(CHANNEL, "Hands-free listening", NotificationManager.IMPORTANCE_LOW))
            if (running) manager.cancel(2)
            val open = PendingIntent.getActivity(context, 1, Intent(context, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
            val builder = Notification.Builder(context, CHANNEL).setSmallIcon(R.drawable.ic_mic).setContentTitle(Store.name).setContentText(text).setContentIntent(open).setOngoing(running).setAutoCancel(!running)
            if (running) builder.addAction(Notification.Action.Builder(null, "Talk", PendingIntent.getService(context, 3, Intent(context, ListenService::class.java).setAction(TALK), PendingIntent.FLAG_IMMUTABLE)).build())
            if (running) builder.addAction(Notification.Action.Builder(null, "Turn off listening", PendingIntent.getService(context, 2, Intent(context, ListenService::class.java).setAction(OFF), PendingIntent.FLAG_IMMUTABLE)).build())
            return builder.build()
        }
    }
}
