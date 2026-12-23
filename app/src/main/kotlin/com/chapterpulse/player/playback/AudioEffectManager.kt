package com.chapterpulse.player.playback

import android.media.audiofx.BassBoost
import android.media.audiofx.Equalizer
import android.media.audiofx.LoudnessEnhancer
import android.media.audiofx.Virtualizer
import com.chapterpulse.core.audio.SoundEffectPresets
import com.chapterpulse.core.model.AudioEffectConfig
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * In-process reactive bridge so UI/ViewModel updates immediately drive the live
 * Android AudioEffect chain hosted inside [PlaybackService].
 */
object AudioEffectBridge {
    private val _config = MutableStateFlow(
        SoundEffectPresets.toConfig(SoundEffectPresets.findById("vocal_clear")!!, enabled = true),
    )
    val config: StateFlow<AudioEffectConfig> = _config.asStateFlow()

    fun update(newConfig: AudioEffectConfig) {
        _config.value = newConfig
    }
}

/**
 * 原生 Android AudioEffect DSP 引擎：
 * 挂载到 ExoPlayer 的 audioSessionId，组合 Equalizer（多段均衡器）、BassBoost（低音增强）、
 * Virtualizer（空间环绕）与 LoudnessEnhancer（人声响度增强）。
 * 所有底层调用均具备异常容错，兼容不同安卓厂商 ROM。
 */
class AudioEffectManager {

    private var currentSessionId: Int = 0
    private var equalizer: Equalizer? = null
    private var bassBoost: BassBoost? = null
    private var virtualizer: Virtualizer? = null
    private var loudnessEnhancer: LoudnessEnhancer? = null
    private var latestConfig: AudioEffectConfig = AudioEffectBridge.config.value

    @Synchronized
    fun attachToSession(audioSessionId: Int) {
        if (audioSessionId <= 0 || audioSessionId == currentSessionId) return
        release()
        currentSessionId = audioSessionId

        equalizer = runCatching { Equalizer(0, audioSessionId) }.getOrNull()
        bassBoost = runCatching { BassBoost(0, audioSessionId) }.getOrNull()
        virtualizer = runCatching { Virtualizer(0, audioSessionId) }.getOrNull()
        loudnessEnhancer = runCatching { LoudnessEnhancer(audioSessionId) }.getOrNull()

        applyConfig(latestConfig)
    }

    @Synchronized
    fun applyConfig(config: AudioEffectConfig) {
        latestConfig = config
        if (currentSessionId <= 0) return

        // 1. Multi-band Equalizer (logarithmically mapped from our 5 canonical bands)
        equalizer?.let { eq ->
            runCatching {
                eq.enabled = config.enabled
                if (config.enabled) {
                    val bandCount = eq.numberOfBands.toInt()
                    val range = eq.bandLevelRange
                    val minMb = range.getOrNull(0)?.toInt() ?: -1500
                    val maxMb = range.getOrNull(1)?.toInt() ?: 1500
                    val centerFreqsHz = (0 until bandCount).map { band ->
                        // getCenterFreq returns milliHertz (mHz)
                        (eq.getCenterFreq(band.toShort()) / 1000).coerceAtLeast(20)
                    }
                    val mappedLevels = SoundEffectPresets.mapCanonicalBandsToDeviceBands(
                        canonicalLevelsMb = config.bandLevelsMb,
                        deviceCenterFreqsHz = centerFreqsHz,
                        minLevelMb = minMb,
                        maxLevelMb = maxMb,
                    )
                    for (band in 0 until bandCount) {
                        eq.setBandLevel(band.toShort(), mappedLevels[band])
                    }
                }
            }
        }

        // 2. Bass Boost
        bassBoost?.let { bass ->
            runCatching {
                val active = config.enabled && config.bassBoostStrength > 0
                bass.enabled = active
                if (active && bass.strengthSupported) {
                    bass.setStrength(config.bassBoostStrength.coerceIn(0, 1000).toShort())
                }
            }
        }

        // 3. Spatial Virtualizer
        virtualizer?.let { virt ->
            runCatching {
                val active = config.enabled && config.virtualizerStrength > 0
                virt.enabled = active
                if (active && virt.strengthSupported) {
                    virt.setStrength(config.virtualizerStrength.coerceIn(0, 1000).toShort())
                }
            }
        }

        // 4. Loudness Enhancer (great for speech/audiobooks in noisy environments)
        loudnessEnhancer?.let { loud ->
            runCatching {
                val active = config.enabled && config.loudnessGainMb > 0
                loud.enabled = active
                if (active) {
                    loud.setTargetGain(config.loudnessGainMb.coerceIn(0, 1000))
                }
            }
        }
    }

    @Synchronized
    fun release() {
        runCatching { equalizer?.release() }
        runCatching { bassBoost?.release() }
        runCatching { virtualizer?.release() }
        runCatching { loudnessEnhancer?.release() }
        equalizer = null
        bassBoost = null
        virtualizer = null
        loudnessEnhancer = null
        currentSessionId = 0
    }
}
