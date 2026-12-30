package io.github.nutthawutkongsopa.ultrakaraoke.player

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.drawable.Icon
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.MediaMetadata
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.net.wifi.WifiManager
import android.os.PowerManager

/** The playing song; `title` is empty when there is none. `seen`: it has a picture, or a second screen shows it. */
data class Song(val title: String = "", val artist: String = "", val playing: Boolean = false, val seen: Boolean = false)

/**
 * While the player is behind another app: keeps Android from stopping it, and shows its buttons in the
 * notifications, on the lock screen and to headsets. The player itself runs on in its own thread.
 */
class PlayOn : Service() {
    private val audio by lazy { getSystemService(AudioManager::class.java) }
    private val cpu by lazy { getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "ultrakaraoke:play") }
    @Suppress("DEPRECATION") // its successor only works while the screen is on
    private val wifi by lazy { (applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager).createWifiLock(WifiManager.WIFI_MODE_FULL_HIGH_PERF, "ultrakaraoke:play") }
    private lateinit var session: MediaSession
    /** Paused for something short, such as a call: go on after it. */
    private var interrupted = false

    private val focus = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
        .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build())
        .setOnAudioFocusChangeListener { change ->
            when (change) {
                AudioManager.AUDIOFOCUS_GAIN -> if (interrupted) play()
                AudioManager.AUDIOFOCUS_LOSS_TRANSIENT -> {
                    interrupted = song.playing
                    MainActivity.command(PAUSE)
                }
                AudioManager.AUDIOFOCUS_LOSS -> pause()
            }
        }.build()

    /** Headphones pulled out, or a TV that went to sleep. */
    private val quiet = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) = pause()
    }

    private fun play() {
        interrupted = false
        if (audio.requestAudioFocus(focus) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED) MainActivity.command(PLAY)
    }

    private fun pause() {
        interrupted = false
        MainActivity.command(PAUSE)
    }

    override fun onBind(intent: Intent?) = null

    override fun onCreate() {
        super.onCreate()
        getSystemService(NotificationManager::class.java)
            .createNotificationChannel(NotificationChannel(CHANNEL, t("เพลงที่กำลังเล่น", "Now playing"), NotificationManager.IMPORTANCE_LOW))
        session = MediaSession(this, "Ultra Karaoke").apply {
            setCallback(object : MediaSession.Callback() {
                override fun onPlay() = play()
                override fun onPause() = pause()
                override fun onSkipToNext() = MainActivity.command(NEXT)
                override fun onSkipToPrevious() = MainActivity.command(PREVIOUS)
                override fun onStop() = end()
            })
            isActive = true
        }
        registerReceiver(quiet, IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY).apply { if (isTv(this@PlayOn)) addAction(Intent.ACTION_SCREEN_OFF) })
        running = this
        show()
        // refused when the app has been away for too long already
        if (runCatching { startForeground(1, note()) }.isFailure) return end()
        if (audio.requestAudioFocus(focus) != AudioManager.AUDIOFOCUS_REQUEST_GRANTED) pause() // during a call
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            "play" -> play()
            "pause" -> pause()
            "next" -> MainActivity.command(NEXT)
            "previous" -> MainActivity.command(PREVIOUS)
            "end" -> end()
        }
        return START_NOT_STICKY
    }

    private fun note(): Notification {
        fun button(icon: Int, label: String, action: String) = Notification.Action.Builder(
            Icon.createWithResource(this, icon), label,
            PendingIntent.getService(this, 0, Intent(this, PlayOn::class.java).setAction(action), PendingIntent.FLAG_IMMUTABLE),
        ).build()
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        return Notification.Builder(this, CHANNEL).setSmallIcon(android.R.drawable.ic_media_play)
            .setContentTitle(song.title).setContentText(song.artist).setContentIntent(open).setOngoing(true).setVisibility(Notification.VISIBILITY_PUBLIC)
            .addAction(button(android.R.drawable.ic_media_previous, t("เพลงก่อนหน้า", "Previous"), "previous"))
            .addAction(if (song.playing) button(android.R.drawable.ic_media_pause, t("พัก", "Pause"), "pause") else button(android.R.drawable.ic_media_play, t("เล่น", "Play"), "play"))
            .addAction(button(android.R.drawable.ic_media_next, t("เพลงถัดไป", "Next"), "next"))
            .addAction(button(android.R.drawable.ic_menu_close_clear_cancel, t("หยุด", "Stop"), "end"))
            .setStyle(Notification.MediaStyle().setMediaSession(session.sessionToken).setShowActionsInCompactView(0, 1, 2))
            .build()
    }

    /** `song` has changed. */
    private fun show() {
        session.setMetadata(MediaMetadata.Builder().putString(MediaMetadata.METADATA_KEY_TITLE, song.title).putString(MediaMetadata.METADATA_KEY_ARTIST, song.artist).build())
        session.setPlaybackState(PlaybackState.Builder()
            .setActions(PlaybackState.ACTION_PLAY or PlaybackState.ACTION_PAUSE or PlaybackState.ACTION_PLAY_PAUSE or PlaybackState.ACTION_SKIP_TO_NEXT or PlaybackState.ACTION_SKIP_TO_PREVIOUS or PlaybackState.ACTION_STOP)
            .setState(if (song.playing) PlaybackState.STATE_PLAYING else PlaybackState.STATE_PAUSED, PlaybackState.PLAYBACK_POSITION_UNKNOWN, 1f).build())
        if (song.playing != cpu.isHeld) if (song.playing) cpu.acquire() else cpu.release() // `onDestroy` lets go at the latest
        if (song.playing != wifi.isHeld) if (song.playing) wifi.acquire() else wifi.release()
    }

    /** Nothing more to play, or told to stop. */
    private fun end() {
        MainActivity.left(false)
        stopSelf()
    }

    override fun onTaskRemoved(intent: Intent?) = end()

    override fun onDestroy() {
        running = null
        unregisterReceiver(quiet)
        audio.abandonAudioFocusRequest(focus)
        session.release()
        if (cpu.isHeld) cpu.release()
        if (wifi.isHeld) wifi.release()
        super.onDestroy()
    }

    companion object {
        private const val CHANNEL = "play"
        // as in `command` of player/src/app/android.rs
        const val PAUSE = 0
        const val PLAY = 1
        const val NEXT = 2
        const val PREVIOUS = 3

        private var running: PlayOn? = null
        val on get() = running != null
        var song = Song()
            private set

        /** On the main thread. */
        fun now(s: Song) {
            song = s
            running?.run {
                if (s.title.isEmpty()) return end()
                show()
                getSystemService(NotificationManager::class.java).notify(1, note())
            }
        }
    }
}
