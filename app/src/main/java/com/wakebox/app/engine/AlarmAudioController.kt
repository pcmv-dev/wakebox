package com.wakebox.app.engine

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.MediaPlayer
import android.media.RingtoneManager
import android.net.Uri
import android.os.Build
import android.os.VibrationAttributes
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import kotlin.math.roundToInt

interface AlarmAudioController {
    fun startLocalLoop(volumePct: Int, ringtoneUri: String? = null)
    fun startVibrateOnly()
    fun escalateVolume(escalationVolumePct: Int, ringtoneUri: String? = null)
    fun previewRingtone(ringtoneUri: String?, volumePct: Int)
    fun stopPreview()
    fun stop()
    fun isPlaying(): Boolean
}

class AndroidAlarmAudioController(private val context: Context) : AlarmAudioController {

    private val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private val vibrator: Vibrator = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        (context.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as VibratorManager).defaultVibrator
    } else {
        @Suppress("DEPRECATION")
        context.getSystemService(Context.VIBRATOR_SERVICE) as Vibrator
    }

    private var player: MediaPlayer? = null
    private var previewPlayer: MediaPlayer? = null
    private var savedVolume: Int? = null
    private var playing = false
    private var activeUri: String? = null

    @Synchronized
    override fun startLocalLoop(volumePct: Int, ringtoneUri: String?) {
        stopPreviewOnly()
        setAlarmVolumeExact(volumePct)
        if (playing && player?.isPlaying == true && activeUri == ringtoneUri) {
            return
        }
        stopPlayerOnly()
        if (ringtoneUri == "") {
            startVibration()
            playing = false
            activeUri = ringtoneUri
            return
        }
        val alarmAttrs = alarmAudioAttributes()
        val mp = createMediaPlayer(alarmAttrs, ringtoneUri) ?: run {
            startVibration()
            playing = false
            return
        }
        val started = runCatching {
            mp.isLooping = true
            mp.setVolume(1.0f, 1.0f)
            mp.start()
        }.isSuccess
        if (!started) {
            runCatching { mp.release() }
            startVibration()
            playing = false
            return
        }
        player = mp
        playing = true
        activeUri = ringtoneUri
    }

    @Synchronized
    override fun startVibrateOnly() {
        stopPreviewOnly()
        stopPlayerOnly()
        playing = false
        startVibration()
    }

    @Synchronized
    override fun escalateVolume(escalationVolumePct: Int, ringtoneUri: String?) {
        startLocalLoop(escalationVolumePct, ringtoneUri)
        startVibration()
    }

    @Synchronized
    override fun previewRingtone(ringtoneUri: String?, volumePct: Int) {
        if (playing) return
        stopPreviewOnly()
        setAlarmVolumeExact(volumePct)
        if (ringtoneUri == "") return
        val mp = createMediaPlayer(alarmAudioAttributes(), ringtoneUri) ?: return
        mp.isLooping = false
        mp.setVolume(1.0f, 1.0f)
        mp.setOnCompletionListener {
            synchronized(this) {
                stopPreview()
            }
        }
        mp.start()
        previewPlayer = mp
    }

    @Synchronized
    override fun stopPreview() {
        stopPreviewOnly()
        if (!playing) {
            restoreSavedVolume()
        }
    }

    @Synchronized
    override fun stop() {
        stopPreviewOnly()
        stopPlayerOnly()
        stopVibration()
        restoreSavedVolume()
        playing = false
        activeUri = null
    }

    @Synchronized
    override fun isPlaying(): Boolean = playing

    private fun setAlarmVolumeExact(targetPct: Int) {
        val clampedPct = targetPct.coerceIn(10, 100)
        val current = audioManager.getStreamVolume(AudioManager.STREAM_ALARM)
        if (savedVolume == null) {
            savedVolume = current
        }
        val max = audioManager.getStreamMaxVolume(AudioManager.STREAM_ALARM).coerceAtLeast(1)
        val targetIndex = (max * (clampedPct / 100.0)).roundToInt().coerceIn(1, max)
        runCatching {
            audioManager.setStreamVolume(AudioManager.STREAM_ALARM, targetIndex, 0)
        }
    }

    private fun restoreSavedVolume() {
        val prev = savedVolume ?: return
        runCatching {
            audioManager.setStreamVolume(AudioManager.STREAM_ALARM, prev, 0)
        }
        savedVolume = null
    }

    private fun alarmAudioAttributes(): AudioAttributes =
        AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_ALARM)
            .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
            .build()

    @SuppressLint("DiscouragedApi")
    private fun createMediaPlayer(attrs: AudioAttributes, ringtoneUri: String?): MediaPlayer? {
        if (!ringtoneUri.isNullOrBlank()) {
            preparedPlayer(attrs) { setDataSource(context, Uri.parse(ringtoneUri)) }?.let { return it }
        }
        val rawId = context.resources.getIdentifier("morning_alarm", "raw", context.packageName)
        if (rawId != 0) {
            preparedPlayer(attrs) {
                context.resources.openRawResourceFd(rawId).use { afd ->
                    setDataSource(afd.fileDescriptor, afd.startOffset, afd.length)
                }
            }?.let { return it }
        }
        return preparedPlayer(attrs) {
            val fallbackUri = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM)
                ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION)
            setDataSource(context, fallbackUri)
        }
    }

    /** A player that fails to load is released here; it holds native memory until then. */
    private fun preparedPlayer(attrs: AudioAttributes, setSource: MediaPlayer.() -> Unit): MediaPlayer? {
        val mp = runCatching { MediaPlayer() }.getOrNull() ?: return null
        return runCatching {
            mp.setAudioAttributes(attrs)
            mp.setSource()
            mp.prepare()
            mp
        }.getOrElse {
            mp.release()
            null
        }
    }

    private fun startVibration() {
        if (!vibrator.hasVibrator()) return
        val pattern = longArrayOf(0L, 600L, 400L, 600L, 800L)
        val effect = VibrationEffect.createWaveform(pattern, 0)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val attrs = VibrationAttributes.Builder()
                .setUsage(VibrationAttributes.USAGE_ALARM)
                .build()
            vibrator.vibrate(effect, attrs)
        } else {
            @Suppress("DEPRECATION")
            vibrator.vibrate(effect)
        }
    }

    private fun stopVibration() {
        runCatching { vibrator.cancel() }
    }

    private fun stopPlayerOnly() {
        player?.let { mp ->
            runCatching {
                if (mp.isPlaying) mp.stop()
                mp.reset()
                mp.release()
            }
        }
        player = null
    }

    private fun stopPreviewOnly() {
        previewPlayer?.let { mp ->
            runCatching {
                if (mp.isPlaying) mp.stop()
                mp.reset()
                mp.release()
            }
        }
        previewPlayer = null
    }
}
