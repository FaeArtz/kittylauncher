package art.faeartz.kittylauncher.sound

import art.faeartz.kittylauncher.ui.tr
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.Handler
import android.os.Looper
import android.util.Log
import androidx.core.content.ContextCompat
import art.faeartz.kittylauncher.KittyApp
import art.faeartz.kittylauncher.Native
import art.faeartz.kittylauncher.wayland.LinuxService
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/** Ton aus Linux: startet den Server (native/crates/kitty-sound) und regelt, wann er auf dem Handy zu hören ist. */
class LinuxSound(private val app: KittyApp) : SoundFocus.Phone {
    private val main = Handler(Looper.getMainLooper())
    private val audio = app.getSystemService(AudioManager::class.java)
    private val focus = SoundFocus(this)
    private val request = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
        .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build())
        .setAcceptsDelayedFocusGain(true)
        .setOnAudioFocusChangeListener({ change ->
            when (change) {
                AudioManager.AUDIOFOCUS_GAIN -> focus.gained()
                AudioManager.AUDIOFOCUS_LOSS -> focus.lost()
                AudioManager.AUDIOFOCUS_LOSS_TRANSIENT -> focus.lostForNow()
                // Nur leiser (Navigation spricht): das macht Android selbst
            }
        }, main)
        .build()
    private val unplugged = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) = focus.lost()
    }
    private var listening = false

    /** Läuft Linux gerade? Nur dann läuft auch der Server. */
    @Volatile private var linux = false

    fun linuxRuns(on: Boolean) { linux = on; apply() }

    /** Nach dem Umschalten in den Einstellungen. Nicht im Hauptthread: Schließen wartet auf Android. */
    fun apply() {
        app.scope.launch(Dispatchers.IO) {
            synchronized(this@LinuxSound) {
                if (linux && app.prefs.sound) {
                    if (!Native.soundStart(app.proot.soundSocket.path, this@LinuxSound)) Log.e("kitty-sound", "sound server does not start")
                } else Native.soundStop()
            }
        }
    }

    fun resume() = focus.resume()

    /** Aus dem Ton-Thread, Name und Signatur fest in src/sound.rs. */
    @Suppress("unused") fun audible(on: Boolean) {
        main.post {
            if (on != listening) {
                listening = on
                if (on) ContextCompat.registerReceiver(app, unplugged, IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY), ContextCompat.RECEIVER_NOT_EXPORTED)
                else app.unregisterReceiver(unplugged)
            }
            focus.audible(on)
        }
    }

    override fun ask() = when (audio.requestAudioFocus(request)) {
        AudioManager.AUDIOFOCUS_REQUEST_GRANTED -> SoundFocus.Answer.YES
        AudioManager.AUDIOFOCUS_REQUEST_DELAYED -> SoundFocus.Answer.LATER
        else -> SoundFocus.Answer.NO
    }
    override fun giveBack() { audio.abandonAudioFocusRequest(request) }
    override fun silence(on: Boolean) = Native.soundSilence(on)
    override fun showMuted(on: Boolean) { if (linux) LinuxService.showMuted(app, on) }
}
