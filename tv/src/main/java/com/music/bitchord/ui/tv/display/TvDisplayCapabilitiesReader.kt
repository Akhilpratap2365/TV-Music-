package com.music.bitchord.ui.tv.display

import android.os.Build
import android.view.Display
import kotlin.math.abs

object TvDisplayCapabilitiesReader {

    private const val TOLERANCE_HZ = 0.6f

    fun readCapabilities(display: Display?): TvDisplayCapabilities {
        if (display == null) {
            return TvDisplayCapabilities()
        }

        val currentMode = display.mode
        val currentWidth = currentMode.physicalWidth
        val currentHeight = currentMode.physicalHeight
        val currentRefreshRate = currentMode.refreshRate

        val rawModes = display.supportedModes ?: emptyArray()
        val supportedModes = rawModes.map { mode ->
            val altRates = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                mode.alternativeRefreshRates
            } else {
                floatArrayOf()
            }
            TvDisplayMode(
                id = mode.modeId,
                physicalWidth = mode.physicalWidth,
                physicalHeight = mode.physicalHeight,
                refreshRate = mode.refreshRate,
                alternativeRefreshRates = altRates,
            )
        }

        // Always prioritize native 4K (3840x2160) or the display's highest physical resolution
        // so 4K QLED TVs never drop down to 1080p.
        val maxPixelCount = supportedModes.maxOfOrNull { it.physicalWidth.toLong() * it.physicalHeight.toLong() }
            ?: (currentWidth.toLong() * currentHeight.toLong())
        val highestResModes = supportedModes.filter {
            it.physicalWidth.toLong() * it.physicalHeight.toLong() == maxPixelCount
        }.ifEmpty {
            supportedModes.filter { it.physicalWidth == currentWidth && it.physicalHeight == currentHeight }
        }

        val native4kModes = supportedModes.filter { it.is4k }
        val preferred4kMode = native4kModes
            .filter { abs(it.refreshRate - 60.0f) <= TOLERANCE_HZ || abs(it.refreshRate - 59.94f) <= TOLERANCE_HZ }
            .minByOrNull { abs(it.refreshRate - 60.0f) }
            ?: native4kModes.maxByOrNull { it.refreshRate }

        // Select 60 Hz, 72 Hz, and 120 Hz strictly from the highest native resolution first
        val mode60 = highestResModes
            .filter { abs(it.refreshRate - 60.0f) <= TOLERANCE_HZ || abs(it.refreshRate - 59.94f) <= TOLERANCE_HZ }
            .minByOrNull { abs(it.refreshRate - 60.0f) }
            ?: supportedModes
                .filter { abs(it.refreshRate - 60.0f) <= TOLERANCE_HZ || abs(it.refreshRate - 59.94f) <= TOLERANCE_HZ }
                .maxByOrNull { it.physicalWidth.toLong() * it.physicalHeight.toLong() }

        val mode72 = highestResModes
            .filter { abs(it.refreshRate - 72.0f) <= TOLERANCE_HZ }
            .minByOrNull { abs(it.refreshRate - 72.0f) }
            ?: highestResModes.firstOrNull { mode ->
                mode.alternativeRefreshRates.any { abs(it - 72.0f) <= TOLERANCE_HZ }
            }

        val mode120 = highestResModes
            .filter { it.refreshRate >= 119.0f || abs(it.refreshRate - 120.0f) <= TOLERANCE_HZ || abs(it.refreshRate - 119.88f) <= TOLERANCE_HZ }
            .minByOrNull { abs(it.refreshRate - 120.0f) }
            ?: highestResModes.firstOrNull { mode ->
                mode.alternativeRefreshRates.any { it >= 119.0f }
            }

        // Compute actual hardware min/max refresh rates at native resolution
        val allNativeRates = buildList {
            highestResModes.forEach { mode ->
                if (mode.refreshRate > 0f) add(mode.refreshRate)
                mode.alternativeRefreshRates.filter { it > 0f }.forEach(::add)
            }
            if (isEmpty() && currentRefreshRate > 0f) add(currentRefreshRate)
        }
        val minSupportedRate = allNativeRates.minOrNull() ?: currentRefreshRate
        val maxSupportedRate = allNativeRates.maxOrNull() ?: currentRefreshRate

        val canSwitchSeamlessly = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            currentMode.alternativeRefreshRates.any { it >= 119.0f } ||
                (mode120 != null && currentMode.physicalWidth == mode120.physicalWidth && currentMode.physicalHeight == mode120.physicalHeight)
        } else {
            false
        }

        val hasAdaptiveSupport = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            true
        } else {
            null
        }

        return TvDisplayCapabilities(
            displayId = display.displayId,
            currentModeId = currentMode.modeId,
            currentPhysicalWidth = currentWidth,
            currentPhysicalHeight = currentHeight,
            actualRefreshRateHz = currentRefreshRate,
            supportedModes = supportedModes,
            preferred4kModeId = preferred4kMode?.id,
            compatible60ModeId = mode60?.id,
            compatible72ModeId = mode72?.id,
            compatible120ModeId = mode120?.id,
            minSupportedRefreshRateHz = minSupportedRate,
            maxSupportedRefreshRateHz = maxSupportedRate,
            canSwitchTo120Seamlessly = canSwitchSeamlessly,
            hasAdaptiveRefreshRateSupport = hasAdaptiveSupport,
        )
    }
}
