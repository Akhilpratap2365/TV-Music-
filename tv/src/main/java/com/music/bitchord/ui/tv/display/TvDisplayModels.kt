package com.music.bitchord.ui.tv.display

import androidx.compose.runtime.Immutable

enum class TvRefreshRatePreference(val label: String, val description: String) {
    MEMC_72(
        "MEMC Adaptive (Up to 72 Hz)",
        "Targets up to 72 Hz when supported by the TV panel for lyrics and animations, or native 4K 60 Hz with MEMC smoothing on 60 Hz panels.",
    ),
    SYSTEM_AUTO("Auto (Native 4K)", "Keeps native 4K resolution and lets the TV and Android system manage refresh rate dynamically."),
    SMOOTH_60("Smooth 60 Hz (4K)", "Requests standard 60 Hz interface motion at the panel's highest native resolution."),
    ULTRA_120("Ultra 120 Hz", "Switches to 120 Hz on compatible displays (including 120 Hz HSR/DLG modes) for fluid lyrics and UI; falls back to the highest supported rate otherwise.");

    companion object {
        fun fromString(value: String): TvRefreshRatePreference = when (value.uppercase()) {
            "MEMC_72", "72" -> MEMC_72
            "SMOOTH_60", "60" -> SMOOTH_60
            "ULTRA_120", "120" -> ULTRA_120
            "SYSTEM_AUTO", "AUTO" -> SYSTEM_AUTO
            else -> ULTRA_120
        }
    }
}

@Immutable
data class TvDisplayMode(
    val id: Int,
    val physicalWidth: Int,
    val physicalHeight: Int,
    val refreshRate: Float,
    val alternativeRefreshRates: FloatArray = floatArrayOf(),
) {
    val is4k: Boolean
        get() = physicalWidth >= 3840 && physicalHeight >= 2160

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (javaClass != other?.javaClass) return false
        other as TvDisplayMode
        return id == other.id &&
            physicalWidth == other.physicalWidth &&
            physicalHeight == other.physicalHeight &&
            refreshRate == other.refreshRate
    }

    override fun hashCode(): Int {
        var result = id
        result = 31 * result + physicalWidth
        result = 31 * result + physicalHeight
        result = 31 * result + refreshRate.hashCode()
        return result
    }
}

@Immutable
data class TvDisplayCapabilities(
    val displayId: Int = 0,
    val currentModeId: Int = 0,
    val currentPhysicalWidth: Int = 3840,
    val currentPhysicalHeight: Int = 2160,
    val actualRefreshRateHz: Float = 60.0f,
    val supportedModes: List<TvDisplayMode> = emptyList(),
    val preferred4kModeId: Int? = null,
    val compatible60ModeId: Int? = null,
    val compatible72ModeId: Int? = null,
    val compatible120ModeId: Int? = null,
    val minSupportedRefreshRateHz: Float = 60.0f,
    val maxSupportedRefreshRateHz: Float = 60.0f,
    val canSwitchTo120Seamlessly: Boolean = false,
    val hasAdaptiveRefreshRateSupport: Boolean? = null,
) {
    val is4kSupported: Boolean
        get() = preferred4kModeId != null ||
            (currentPhysicalWidth >= 3840 && currentPhysicalHeight >= 2160) ||
            supportedModes.any { it.is4k }

    val is72HzSupported: Boolean
        get() = compatible72ModeId != null ||
            maxSupportedRefreshRateHz >= 71.0f

    val is120HzSupported: Boolean
        get() = compatible120ModeId != null ||
            actualRefreshRateHz >= 119.0f ||
            maxSupportedRefreshRateHz >= 119.0f

    val is60HzSupported: Boolean
        get() = compatible60ModeId != null || supportedModes.any { it.refreshRate in 58.0f..62.0f }
}
