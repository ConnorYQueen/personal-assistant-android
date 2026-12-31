package app.york

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioFocusRequest
import android.media.AudioManager
import java.util.concurrent.atomic.AtomicReference

/** What the phone is playing, apart from the assistant's own voice. */
object Music {
    private val held = AtomicReference<AudioFocusRequest?>()
    private fun audio(context: Context) = context.getSystemService(AudioManager::class.java)

    fun playing(context: Context): Boolean = audio(context).let { audio ->
        // Android counts the assistant's voice as music too, so while it talks, look for another app's sound.
        audio.isMusicActive && (!Speaker.speaking || audio.activePlaybackConfigurations.any { it.audioAttributes.usage == AudioAttributes.USAGE_MEDIA })
    }

    /** Also true while the music is only waiting for the owner to finish talking. */
    fun on(context: Context) = held.get() != null || playing(context)

    /** The phone can hear itself unless the sound goes to headphones, a car or another speaker. */
    fun loud(context: Context) = playing(context) && audio(context).getDevices(AudioManager.GET_DEVICES_OUTPUTS).none { it.type in AWAY }

    @Volatile private var stopped = false
    /** Pauses or lowers the music while the owner talks. */
    fun hold(context: Context, pause: Boolean) {
        // Music that was only turned down can still be stopped.
        if (held.get() != null) { if (!pause || stopped) return } else if (!playing(context)) return
        release(context)
        val request = AudioFocusRequest.Builder(if (pause) AudioManager.AUDIOFOCUS_GAIN_TRANSIENT else AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
            .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ASSISTANT).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
            .setOnAudioFocusChangeListener {}.build()
        if (audio(context).requestAudioFocus(request) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED) { held.set(request); stopped = pause }
    }

    fun release(context: Context) { held.getAndSet(null)?.let { audio(context).abandonAudioFocusRequest(it) } }

    private val AWAY = setOf(AudioDeviceInfo.TYPE_WIRED_HEADPHONES, AudioDeviceInfo.TYPE_WIRED_HEADSET, AudioDeviceInfo.TYPE_USB_HEADSET, AudioDeviceInfo.TYPE_BLUETOOTH_A2DP, AudioDeviceInfo.TYPE_BLE_HEADSET, AudioDeviceInfo.TYPE_BLE_SPEAKER)
}
