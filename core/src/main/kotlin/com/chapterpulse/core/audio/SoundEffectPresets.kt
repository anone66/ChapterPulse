package com.chapterpulse.core.audio

import com.chapterpulse.core.model.AudioEffectConfig
import com.chapterpulse.core.model.SoundEffectPreset
import kotlin.math.ln
import kotlin.math.roundToInt

object SoundEffectPresets {

    const val CUSTOM_PRESET_ID = "custom"

    val ALL: List<SoundEffectPreset> = listOf(
        SoundEffectPreset(
            id = "flat",
            name = "原声平衡",
            subtitle = "还原母带自然响度",
            bandLevelsMb = listOf(0, 0, 0, 0, 0),
            bassBoostStrength = 0,
            virtualizerStrength = 0,
            loudnessGainMb = 0,
        ),
        SoundEffectPreset(
            id = "vocal_clear",
            name = "清澈人声",
            subtitle = "旁白对白清晰突出",
            bandLevelsMb = listOf(-250, -50, 350, 450, 150),
            bassBoostStrength = 0,
            virtualizerStrength = 100,
            loudnessGainMb = 150,
        ),
        SoundEffectPreset(
            id = "warm_night",
            name = "深夜助眠",
            subtitle = "柔化齿音温暖耐听",
            bandLevelsMb = listOf(150, 200, 100, -300, -550),
            bassBoostStrength = 120,
            virtualizerStrength = 0,
            loudnessGainMb = 0,
        ),
        SoundEffectPreset(
            id = "cinema_surround",
            name = "影院环绕",
            subtitle = "有声漫剧沉浸声场",
            bandLevelsMb = listOf(300, 100, 150, 300, 250),
            bassBoostStrength = 350,
            virtualizerStrength = 650,
            loudnessGainMb = 100,
        ),
        SoundEffectPreset(
            id = "deep_bass",
            name = "浑厚低音",
            subtitle = "音乐低频饱满下潜",
            bandLevelsMb = listOf(550, 350, 0, 100, 200),
            bassBoostStrength = 650,
            virtualizerStrength = 250,
            loudnessGainMb = 0,
        ),
        SoundEffectPreset(
            id = "podcast_crisp",
            name = "播客通透",
            subtitle = "通勤户外清晰防噪",
            bandLevelsMb = listOf(-350, 50, 450, 550, 300),
            bassBoostStrength = 0,
            virtualizerStrength = 150,
            loudnessGainMb = 350,
        ),
    )

    fun findById(id: String): SoundEffectPreset? = ALL.firstOrNull { it.id == id }

    fun toConfig(preset: SoundEffectPreset, enabled: Boolean = true): AudioEffectConfig {
        return AudioEffectConfig(
            enabled = enabled,
            presetId = preset.id,
            bandLevelsMb = preset.bandLevelsMb,
            bassBoostStrength = preset.bassBoostStrength,
            virtualizerStrength = preset.virtualizerStrength,
            loudnessGainMb = preset.loudnessGainMb,
        )
    }

    /**
     * Log-frequency interpolation mapping our 5 canonical EQ bands onto any Android device's
     * hardware Equalizer band center frequencies, clamped to device [minLevelMb]..[maxLevelMb].
     */
    fun mapCanonicalBandsToDeviceBands(
        canonicalLevelsMb: List<Int>,
        deviceCenterFreqsHz: List<Int>,
        minLevelMb: Int,
        maxLevelMb: Int,
    ): List<Short> {
        val canonicalFreqs = AudioEffectConfig.CANONICAL_FREQUENCIES_HZ
        if (canonicalLevelsMb.size != canonicalFreqs.size) {
            return List(deviceCenterFreqsHz.size) { 0.toShort() }
        }
        return deviceCenterFreqsHz.map { freqHz ->
            val target = freqHz.coerceAtLeast(20).toDouble()
            val interpolated = when {
                target <= canonicalFreqs.first() -> canonicalLevelsMb.first().toDouble()
                target >= canonicalFreqs.last() -> canonicalLevelsMb.last().toDouble()
                else -> {
                    var idx = 0
                    while (idx < canonicalFreqs.lastIndex - 1 && canonicalFreqs[idx + 1] < target) {
                        idx++
                    }
                    val f0 = ln(canonicalFreqs[idx].toDouble())
                    val f1 = ln(canonicalFreqs[idx + 1].toDouble())
                    val t = ((ln(target) - f0) / (f1 - f0)).coerceIn(0.0, 1.0)
                    canonicalLevelsMb[idx] * (1.0 - t) + canonicalLevelsMb[idx + 1] * t
                }
            }
            interpolated.roundToInt().coerceIn(minLevelMb, maxLevelMb).toShort()
        }
    }
}
