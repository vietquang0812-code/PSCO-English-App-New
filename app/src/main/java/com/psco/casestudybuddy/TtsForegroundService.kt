package com.psco.casestudybuddy

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import android.os.Binder
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.speech.tts.Voice
import android.support.v4.media.MediaMetadataCompat
import android.support.v4.media.session.MediaSessionCompat
import android.support.v4.media.session.PlaybackStateCompat
import androidx.core.app.NotificationCompat
import androidx.media.app.NotificationCompat.MediaStyle
import androidx.media.session.MediaButtonReceiver
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale

class TtsForegroundService : Service(), TextToSpeech.OnInitListener {

    companion object {
        const val CHANNEL_ID = "psco_tts_playback_v2"
        const val NOTIF_ID = 1001
        const val ACTION_PLAY_PAUSE = "com.psco.casestudybuddy.PLAY_PAUSE"
        const val ACTION_NEXT = "com.psco.casestudybuddy.NEXT"
        const val ACTION_PREV = "com.psco.casestudybuddy.PREV"
        const val ACTION_STOP = "com.psco.casestudybuddy.STOP"
    }

    inner class LocalBinder : Binder() {
        fun getService(): TtsForegroundService = this@TtsForegroundService
    }

    private val binder = LocalBinder()
    private val mainHandler = Handler(Looper.getMainLooper())
    private var tts: TextToSpeech? = null
    private var ttsReady = false
    private var wakeLock: PowerManager.WakeLock? = null
    private lateinit var mediaSession: MediaSessionCompat
    private lateinit var audioManager: AudioManager
    private var currentTitle = "PSCO Case Study Buddy"
    private var isPlayingState = false
    private var silentTrack: AudioTrack? = null
    private val pendingSleepRunnables = mutableMapOf<String, Runnable>()

    var onUtteranceDone: ((String) -> Unit)? = null
    var onMediaAction: ((String) -> Unit)? = null
    var onTtsReady: (() -> Unit)? = null

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
        audioManager = getSystemService(Context.AUDIO_SERVICE) as AudioManager
        val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
        wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "PSCOBuddy::TtsWakeLock")

        mediaSession = MediaSessionCompat(this, "PscoTtsSession").apply {
            setCallback(object : MediaSessionCompat.Callback() {
                override fun onPlay() { onMediaAction?.invoke("play") }
                override fun onPause() { onMediaAction?.invoke("pause") }
                override fun onSkipToNext() { onMediaAction?.invoke("next") }
                override fun onSkipToPrevious() { onMediaAction?.invoke("prev") }
                override fun onStop() { onMediaAction?.invoke("stop") }
            })
            isActive = true
        }

        tts = TextToSpeech(this, this)
        val notif = buildNotification()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(NOTIF_ID, notif, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK)
        } else {
            startForeground(NOTIF_ID, notif)
        }
    }

    override fun onInit(status: Int) {
        if (status == TextToSpeech.SUCCESS) {
            ttsReady = true
            tts?.setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build()
            )
            tts?.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                override fun onStart(utteranceId: String?) {}
                override fun onDone(utteranceId: String?) {
                    utteranceId?.let { mainHandler.post { onUtteranceDone?.invoke(it) } }
                }
                @Deprecated("Deprecated in Java")
                override fun onError(utteranceId: String?) {
                    utteranceId?.let { mainHandler.post { onUtteranceDone?.invoke(it) } }
                }
            })
            mainHandler.post { onTtsReady?.invoke() }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        MediaButtonReceiver.handleIntent(mediaSession, intent)
        when (intent?.action) {
            ACTION_PLAY_PAUSE -> onMediaAction?.invoke("toggle")
            ACTION_NEXT -> onMediaAction?.invoke("next")
            ACTION_PREV -> onMediaAction?.invoke("prev")
            ACTION_STOP -> onMediaAction?.invoke("stop")
        }
        return START_STICKY
    }

    private fun startSilentAudioKeepAlive() {
        try {
            if (silentTrack != null) {
                if (silentTrack?.playState != AudioTrack.PLAYSTATE_PLAYING) {
                    silentTrack?.play()
                }
                return
            }
            val sampleRate = 8000
            val minBuf = AudioTrack.getMinBufferSize(
                sampleRate,
                AudioFormat.CHANNEL_OUT_MONO,
                AudioFormat.ENCODING_PCM_16BIT
            ).coerceAtLeast(1600)
            val silence = ByteArray(minBuf)
            val track = AudioTrack.Builder()
                .setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                        .build()
                )
                .setAudioFormat(
                    AudioFormat.Builder()
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setSampleRate(sampleRate)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                        .build()
                )
                .setBufferSizeInBytes(minBuf)
                .setTransferMode(AudioTrack.MODE_STATIC)
                .build()
            track.write(silence, 0, silence.size)
            track.setLoopPoints(0, silence.size / 2, -1)
            track.setVolume(0.0f)
            track.play()
            silentTrack = track
        } catch (_: Exception) {}
    }

    private fun stopSilentAudioKeepAlive() {
        try {
            silentTrack?.pause()
        } catch (_: Exception) {}
    }

    fun getVoicesJson(): String {
        val arr = JSONArray()
        if (!ttsReady) return arr.toString()
        try {
            val allVoices = tts?.voices ?: return arr.toString()
            val enVoices = allVoices
                .filter { it.locale.language.equals("en", ignoreCase = true) }
                .sortedWith(compareBy<Voice> { it.isNetworkConnectionRequired }.thenBy { it.locale.toString() }.thenBy { it.name })
            for (v in enVoices) {
                val obj = JSONObject()
                obj.put("name", v.name)
                obj.put("locale", v.locale.toString())
                obj.put("network", v.isNetworkConnectionRequired)
                val lower = v.name.lowercase()
                // Common Google/Samsung male voice identifiers
                val isLikelyMale = listOf(
                    "male", "-iom-", "-iol-", "-gbd-", "-rjs-", "-aud-", "-iog-", "-tpd-", "-tpe-",
                    "x-sfg", "x-iol", "x-iom", "x-gbd", "x-rjs", "x-aud", "david", "mark", "guy",
                    "ryan", "andrew", "daniel", "arthur", "oliver", "alex", "man", "_m_"
                ).any { lower.contains(it) }
                obj.put("male", isLikelyMale)
                arr.put(obj)
            }
        } catch (_: Exception) {}
        return arr.toString()
    }

    fun speak(utteranceId: String, text: String, lang: String, rate: Float, pitch: Float, voiceName: String) {
        if (!ttsReady) {
            onUtteranceDone?.invoke(utteranceId)
            return
        }
        if (wakeLock?.isHeld == false) {
            wakeLock?.acquire(120 * 60 * 1000L)
        }
        requestAudioFocus()
        startSilentAudioKeepAlive()

        if (lang.lowercase().startsWith("vi")) {
            tts?.language = Locale("vi", "VN")
        } else {
            var matched: Voice? = null
            if (voiceName.isNotBlank()) {
                matched = tts?.voices?.firstOrNull { it.name == voiceName }
            }
            if (matched != null) {
                tts?.voice = matched
            } else {
                tts?.language = Locale.US
            }
        }
        tts?.setSpeechRate(rate.coerceIn(0.4f, 1.5f))
        tts?.setPitch(pitch.coerceIn(0.5f, 1.5f))
        tts?.speak(text, TextToSpeech.QUEUE_FLUSH, null, utteranceId)
    }

    fun scheduleSleep(sleepId: String, ms: Long) {
        if (wakeLock?.isHeld == false) {
            wakeLock?.acquire(120 * 60 * 1000L)
        }
        val r = Runnable {
            pendingSleepRunnables.remove(sleepId)
            onUtteranceDone?.invoke(sleepId)
        }
        pendingSleepRunnables[sleepId] = r
        mainHandler.postDelayed(r, ms.coerceAtLeast(10L))
    }

    fun stopSpeaking() {
        tts?.stop()
        pendingSleepRunnables.values.forEach { mainHandler.removeCallbacks(it) }
        pendingSleepRunnables.clear()
    }

    fun updateMediaState(title: String, playing: Boolean) {
        currentTitle = title.ifBlank { "PSCO Case Study Buddy" }
        isPlayingState = playing
        if (playing) {
            if (wakeLock?.isHeld == false) wakeLock?.acquire(120 * 60 * 1000L)
            requestAudioFocus()
            startSilentAudioKeepAlive()
        } else {
            stopSilentAudioKeepAlive()
            if (wakeLock?.isHeld == true) {
                try { wakeLock?.release() } catch (_: Exception) {}
            }
        }

        val state = if (playing) PlaybackStateCompat.STATE_PLAYING else PlaybackStateCompat.STATE_PAUSED
        val actions = PlaybackStateCompat.ACTION_PLAY_PAUSE or
            PlaybackStateCompat.ACTION_PLAY or
            PlaybackStateCompat.ACTION_PAUSE or
            PlaybackStateCompat.ACTION_SKIP_TO_NEXT or
            PlaybackStateCompat.ACTION_SKIP_TO_PREVIOUS or
            PlaybackStateCompat.ACTION_STOP

        mediaSession.isActive = true
        mediaSession.setPlaybackState(
            PlaybackStateCompat.Builder()
                .setActions(actions)
                .setState(state, PlaybackStateCompat.PLAYBACK_POSITION_UNKNOWN, 1.0f)
                .build()
        )
        mediaSession.setMetadata(
            MediaMetadataCompat.Builder()
                .putString(MediaMetadataCompat.METADATA_KEY_TITLE, currentTitle)
                .putString(MediaMetadataCompat.METADATA_KEY_ARTIST, "PSCO Effortless English & Anki")
                .putString(MediaMetadataCompat.METADATA_KEY_ALBUM, "Tokyo MOU Case Studies")
                .putLong(MediaMetadataCompat.METADATA_KEY_DURATION, -1L)
                .build()
        )
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.notify(NOTIF_ID, buildNotification())
    }

    private fun requestAudioFocus() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val req = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
                .setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                        .build()
                ).build()
            audioManager.requestAudioFocus(req)
        }
    }

    private fun buildNotification(): Notification {
        val openAppIntent = PendingIntent.getActivity(
            this, 0,
            Intent(this, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            },
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val togglePi = PendingIntent.getService(
            this, 1,
            Intent(this, TtsForegroundService::class.java).setAction(ACTION_PLAY_PAUSE),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val prevPi = PendingIntent.getService(
            this, 2,
            Intent(this, TtsForegroundService::class.java).setAction(ACTION_PREV),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val nextPi = PendingIntent.getService(
            this, 3,
            Intent(this, TtsForegroundService::class.java).setAction(ACTION_NEXT),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val stopPi = PendingIntent.getService(
            this, 4,
            Intent(this, TtsForegroundService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        val playPauseIcon = if (isPlayingState) android.R.drawable.ic_media_pause else android.R.drawable.ic_media_play
        val playPauseTitle = if (isPlayingState) "Tạm dừng" else "Phát"

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setContentTitle(currentTitle)
            .setContentText(if (isPlayingState) "Đang phát nền · Tắt màn hình vẫn đọc" else "Đang tạm dừng")
            .setContentIntent(openAppIntent)
            .setOngoing(isPlayingState)
            .setOnlyAlertOnce(true)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .addAction(android.R.drawable.ic_media_previous, "Trước", prevPi)
            .addAction(playPauseIcon, playPauseTitle, togglePi)
            .addAction(android.R.drawable.ic_media_next, "Sau", nextPi)
            .addAction(android.R.drawable.ic_menu_close_clear_cancel, "Dừng", stopPi)
            .setStyle(
                MediaStyle()
                    .setMediaSession(mediaSession.sessionToken)
                    .setShowActionsInCompactView(0, 1, 2)
            )
            .build()
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val ch = NotificationChannel(CHANNEL_ID, "PSCO Audio Player", NotificationManager.IMPORTANCE_LOW)
            ch.setShowBadge(false)
            ch.lockscreenVisibility = Notification.VISIBILITY_PUBLIC
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            nm.createNotificationChannel(ch)
        }
    }

    override fun onBind(intent: Intent?): IBinder = binder

    override fun onDestroy() {
        stopSpeaking()
        try { silentTrack?.release() } catch (_: Exception) {}
        tts?.shutdown()
        mediaSession.release()
        if (wakeLock?.isHeld == true) {
            try { wakeLock?.release() } catch (_: Exception) {}
        }
        super.onDestroy()
    }
}
