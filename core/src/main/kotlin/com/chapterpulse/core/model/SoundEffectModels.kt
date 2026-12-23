package com.chapterpulse.core.model

/**
 * Canonical 5-band equalizer profile in millibels (mB), typically in range [-1200, +1200].
 * Bands represent approximately: 60 Hz, 230 Hz, 910 Hz, 3.6 kHz, 14 kHz.
 */
data class SoundEffectPreset(
    val id: String,
    val name: String,
    val subtitle: String,
    val bandLevelsMb: List<Int>,
    val bassBoostStrength: Int,   // 0..1000
    val virtualizerStrength: Int, // 0..1000
    val loudnessGainMb: Int,      // 0..1000
)

data class AudioEffectConfig(
    val enabled: Boolean = true,
    val presetId: String = "flat",
    val bandLevelsMb: List<Int> = listOf(0, 0, 0, 0, 0),
    val bassBoostStrength: Int = 0,
    val virtualizerStrength: Int = 0,
    val loudnessGainMb: Int = 0,
) {
    companion object {
        val CANONICAL_FREQUENCIES_HZ: List<Int> = listOf(60, 230, 910, 3600, 14000)
        val CANONICAL_LABELS: List<String> = listOf("60Hz", "230Hz", "910Hz", "3.6kHz", "14kHz")
    }
}
