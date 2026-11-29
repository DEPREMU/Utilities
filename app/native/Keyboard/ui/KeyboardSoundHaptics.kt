package com.package.name.keyboard.ui

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.SoundPool
import android.os.Build
import android.os.Handler
import android.os.SystemClock
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.provider.Settings
import android.view.HapticFeedbackConstants
import android.view.View
import com.package.name.R
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

class KeyboardSoundHaptics(
    context: Context,
    private val coroutineScope: CoroutineScope,
    private val themeManager: KeyboardThemeManager,
    private val uiHandler: Handler,
) {
    private val appContext = context.applicationContext
    private var soundPool: SoundPool? = null
    private var keyClickSoundId: Int = 0
    private val isSoundLoaded = AtomicBoolean(false)
    private var vibrator: Vibrator? = null
    private var audioManager: AudioManager? = null
    private var soundHapticJob: Job? = null

    @Volatile
    private var cachedSoundEffectsEnabled: Boolean = true

    @Volatile
    private var lastSoundSettingCheckMs: Long = 0L

    var vibrationDurationMs: Int = 0
    var soundEnabled: Boolean = true
    var soundVolume: Float = 1f
    var soundRate: Float = 1f
    var vibrationPattern: LongArray? = null
    var vibrationPatternRepeat: Int = -1
    var vibrationAmplitude: Int = -1

    fun init() {
        val audioAttributes = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_ASSISTANCE_SONIFICATION)
            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
            .build()

        val pool = SoundPool.Builder()
            .setMaxStreams(MAX_SOUND_STREAMS)
            .setAudioAttributes(audioAttributes)
            .build()
        pool.setOnLoadCompleteListener { _, sampleId, status ->
            if (status == 0 && sampleId == keyClickSoundId) {
                isSoundLoaded.set(true)
            }
        }
        soundPool = pool

        keyClickSoundId = runCatching {
            pool.load(appContext, R.raw.key_press, 1)
        }.getOrDefault(0)

        audioManager = appContext.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
        vibrator = resolveVibrator()
    }

    fun cancel() {
        soundHapticJob?.cancel()
        soundHapticJob = null
    }

    fun release() {
        cancel()
        isSoundLoaded.set(false)
        keyClickSoundId = 0
        runCatching { soundPool?.release() }
        soundPool = null
        vibrator = null
        audioManager = null
    }

    fun playKeyFeedback(view: View, key: String) {
        soundHapticJob?.cancel()
        soundHapticJob = coroutineScope.launch(Dispatchers.Default) {
            performVibration(view, key)
            playClickSoundIfEnabled()
        }
    }

    private fun performVibration(view: View, key: String) {
        if (!themeManager.isVibrationEnabled) return
        val activeVibrator = vibrator?.takeIf { it.hasVibrator() } ?: return

        val pattern = vibrationPattern
        if (pattern != null) {
            runCatching {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    activeVibrator.vibrate(VibrationEffect.createWaveform(pattern, vibrationPatternRepeat))
                } else {
                    @Suppress("DEPRECATION")
                    activeVibrator.vibrate(pattern, vibrationPatternRepeat)
                }
            }
            return
        }

        if (vibrationDurationMs > 0) {
            runCatching {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    val amplitude = if (vibrationAmplitude >= 0) {
                        vibrationAmplitude
                    } else {
                        when (key.lowercase(Locale.ROOT)) {
                            "enter", "backspace", "space" -> SPECIAL_KEY_AMPLITUDE
                            else -> DEFAULT_KEY_AMPLITUDE
                        }
                    }
                    activeVibrator.vibrate(
                        VibrationEffect.createOneShot(vibrationDurationMs.toLong(), amplitude),
                    )
                } else {
                    @Suppress("DEPRECATION")
                    activeVibrator.vibrate(vibrationDurationMs.toLong())
                }
            }
            return
        }

        if (vibrationDurationMs < 0) {
            uiHandler.post { view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP) }
        }
    }

    private fun playClickSoundIfEnabled() {
        if (!shouldPlayKeyClickSound()) return

        runCatching {
            val pool = soundPool
            if (keyClickSoundId != 0 && isSoundLoaded.get() && pool != null) {
                pool.play(keyClickSoundId, soundVolume, soundVolume, 1, 0, soundRate)
            } else {
                audioManager?.playSoundEffect(AudioManager.FX_KEY_CLICK)
            }
        }
    }

    private fun shouldPlayKeyClickSound(): Boolean {
        if (!themeManager.isSoundEnabled || !soundEnabled || soundVolume <= 0f) return false
        val am = audioManager ?: return false

        val now = SystemClock.elapsedRealtime()
        if (now - lastSoundSettingCheckMs >= SOUND_SETTING_CACHE_TTL_MS) {
            cachedSoundEffectsEnabled = runCatching {
                Settings.System.getInt(
                    appContext.contentResolver,
                    Settings.System.SOUND_EFFECTS_ENABLED,
                    1,
                ) == 1
            }.getOrDefault(true)
            lastSoundSettingCheckMs = now
        }
        if (!cachedSoundEffectsEnabled) return false

        val systemVolume = runCatching { am.getStreamVolume(AudioManager.STREAM_SYSTEM) }.getOrDefault(0)
        val musicVolume = runCatching { am.getStreamVolume(AudioManager.STREAM_MUSIC) }.getOrDefault(0)
        return systemVolume > 0 || musicVolume > 0
    }

    private fun resolveVibrator(): Vibrator? {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val vm = appContext.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as? VibratorManager
            vm?.defaultVibrator
        } else {
            @Suppress("DEPRECATION")
            appContext.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
        }
    }

    private companion object {
        private const val MAX_SOUND_STREAMS = 1
        private const val SPECIAL_KEY_AMPLITUDE = 60
        private const val DEFAULT_KEY_AMPLITUDE = 30
        private const val SOUND_SETTING_CACHE_TTL_MS = 2_000L
    }
}
