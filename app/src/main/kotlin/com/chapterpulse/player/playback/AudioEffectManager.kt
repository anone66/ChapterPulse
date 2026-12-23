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
 * Defaults to flat (zero DSP intervention) for maximum Bluetooth / OEM stability.
 */
object AudioEffectBridge {
    private val _config = MutableStateFlow(
        SoundEffectPresets.toConfig(SoundEffectPresets.findById("flat")!!, enabled = true),
    )
    val config: StateFlow<AudioEffectConfig> = _config.asStateFlow()

    fun update(newConfig: AudioEffectConfig) {
        _config.value = newConfig
    }
}

/**
 * 原生 Android AudioEffect DSP 引擎（惰性按需挂载，蓝牙安全模式）：
 * - 当处于原声平衡或关闭状态时，不创建任何底层 AudioEffect 实例，避免蓝牙 A2DP/LE Audio 管道冲突；
 * - 仅在对应效果参数非零时才按需创建 Equalizer / BassBoost / Virtualizer / LoudnessEnhancer；
 * - 全部底层调用包裹 Throwable 容错，兼容不同安卓厂商 ROM 与蓝牙耳机芯片。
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
        releaseEffectsOnly()
        currentSessionId = audioSessionId
        applyConfig(latestConfig)
    }

    @Synchronized
    fun applyConfig(config: AudioEffectConfig) {
        latestConfig = config
        if (currentSessionId <= 0) return

        val needsEq = config.enabled && config.bandLevelsMb.any { it != 0 }
        val needsBass = config.enabled && config.bassBoostStrength > 0
        val needsVirtualizer = config.enabled && config.virtualizerStrength > 0
        val needsLoudness = config.enabled && config.loudnessGainMb > 0

        if (!needsEq && !needsBass && !needsVirtualizer && !needsLoudness) {
            releaseEffectsOnly()
            return
        }

        // 1. Equalizer (lazy)
        if (needsEq) {
            runCatching {
                val eq = equalizer ?: Equalizer(0, currentSessionId).also { equalizer = it }
                eq.enabled = true
                val bandCount = eq.numberOfBands.toInt()
                val range = eq.bandLevelRange
                val minMb = range.getOrNull(0)?.toInt() ?: -1500
                val maxMb = range.getOrNull(1)?.toInt() ?: 1500
                val centerFreqsHz = (0 until bandCount).map { band ->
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
            }.onFailure {
                runCatching { equalizer?.release() }
                equalizer = null
            }
        } else {
            runCatching { equalizer?.enabled = false }
            runCatching { equalizer?.release() }
            equalizer = null
        }

        // 2. BassBoost (lazy)
        if (needsBass) {
            runCatching {
                val bass = bassBoost ?: BassBoost(0, currentSessionId).also { bassBoost = it }
                bass.enabled = true
                if (bass.strengthSupported) {
                    bass.setStrength(config.bassBoostStrength.coerceIn(0, 1000).toShort())
                }
            }.onFailure {
                runCatching { bassBoost?.release() }
                bassBoost = null
            }
        } else {
            runCatching { bassBoost?.enabled = false }
            runCatching { bassBoost?.release() }
            bassBoost = null
        }

        // 3. Virtualizer (lazy — never created unless user explicitly picks surround / raises slider)
        if (needsVirtualizer) {
            runCatching {
                val virt = virtualizer ?: Virtualizer(0, currentSessionId).also { virtualizer = it }
                virt.enabled = true
                if (virt.strengthSupported) {
                    virt.setStrength(config.virtualizerStrength.coerceIn(0, 1000).toShort())
                }
            }.onFailure {
                runCatching { virtualizer?.release() }
                virtualizer = null
            }
        } else {
            runCatching { virtualizer?.enabled = false }
            runCatching { virtualizer?.release() }
            virtualizer = null
        }

        // 4. LoudnessEnhancer (lazy)
        if (needsLoudness) {
            runCatching {
                val loud = loudnessEnhancer ?: LoudnessEnhancer(currentSessionId).also { loudnessEnhancer = it }
                loud.enabled = true
                loud.setTargetGain(config.loudnessGainMb.coerceIn(0, 1000))
            }.onFailure {
                runCatching { loudnessEnhancer?.release() }
                loudnessEnhancer = null
            }
        } else {
            runCatching { loudnessEnhancer?.enabled = false }
            runCatching { loudnessEnhancer?.release() }
            loudnessEnhancer = null
        }
    }

    private fun releaseEffectsOnly() {
        runCatching { equalizer?.release() }
        runCatching { bassBoost?.release() }
        runCatching { virtualizer?.release() }
        runCatching { loudnessEnhancer?.release() }
        equalizer = null
        bassBoost = null
        virtualizer = null
        loudnessEnhancer = null
    }

    @Synchronized
    fun release() {
        releaseEffectsOnly()
        currentSessionId = 0
    }
}
