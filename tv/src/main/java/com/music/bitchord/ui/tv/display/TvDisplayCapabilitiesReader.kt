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

        // Prioritize native 4K (3840x2160) or the display's highest physical resolution for 60Hz/Auto,
        // while allowing 120Hz HSR/DLG modes (e.g. 1080p@120Hz or 1440p@120Hz) when 4K@120Hz isn't exposed.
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
            ?: supportedModes
                .filter { abs(it.refreshRate - 72.0f) <= TOLERANCE_HZ }
                .maxByOrNull { it.physicalWidth.toLong() * it.physicalHeight.toLong() }

        // Prefer native 4K @ 120Hz first; if the TV exposes 120Hz via 1440p/1080p DLG/HSR modes,
        // pick the highest-resolution 120Hz mode so Ultra 120 Hz actually switches the panel.
        val mode120 = highestResModes
            .filter { it.refreshRate >= 119.0f || abs(it.refreshRate - 120.0f) <= TOLERANCE_HZ || abs(it.refreshRate - 119.88f) <= TOLERANCE_HZ }
            .minByOrNull { abs(it.refreshRate - 120.0f) }
            ?: highestResModes.firstOrNull { mode ->
                mode.alternativeRefreshRates.any { it >= 119.0f }
            }
            ?: supportedModes
                .filter { it.refreshRate >= 119.0f || abs(it.refreshRate - 120.0f) <= TOLERANCE_HZ || abs(it.refreshRate - 119.88f) <= TOLERANCE_HZ }
                .sortedWith(
                    compareByDescending<TvDisplayMode> { it.physicalWidth.toLong() * it.physicalHeight.toLong() }
                        .thenBy { abs(it.refreshRate - 120.0f) },
                )
                .firstOrNull()
            ?: supportedModes
                .filter { mode -> mode.alternativeRefreshRates.any { it >= 119.0f } }
                .maxByOrNull { it.physicalWidth.toLong() * it.physicalHeight.toLong() }

        // Compute actual hardware min/max refresh rates across all supported modes
        val allSupportedRates = buildList {
            supportedModes.forEach { mode ->
                if (mode.refreshRate > 0f) add(mode.refreshRate)
                mode.alternativeRefreshRates.filter { it > 0f }.forEach(::add)
            }
            if (isEmpty() && currentRefreshRate > 0f) add(currentRefreshRate)
        }
        val minSupportedRate = allSupportedRates.minOrNull() ?: currentRefreshRate
        val maxSupportedRate = allSupportedRates.maxOrNull() ?: currentRefreshRate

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
