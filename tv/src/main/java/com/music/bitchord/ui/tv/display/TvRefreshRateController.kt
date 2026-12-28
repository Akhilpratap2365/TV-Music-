package com.music.bitchord.ui.tv.display

import android.app.Activity
import android.content.Context
import android.hardware.display.DisplayManager
import android.os.Build
import android.util.Log
import android.view.Display
import android.view.WindowManager
import com.music.bitchord.data.settings.TvSettings
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.lang.ref.WeakReference

object TvRefreshRateController {

    private const val TAG = "TvRefreshRateController"

    private val _capabilities = MutableStateFlow(TvDisplayCapabilities())
    val capabilities: StateFlow<TvDisplayCapabilities> = _capabilities.asStateFlow()

    private val _preference = MutableStateFlow(TvRefreshRatePreference.ULTRA_120)
    val preference: StateFlow<TvRefreshRatePreference> = _preference.asStateFlow()

    private var displayManager: DisplayManager? = null
    private var displayListener: DisplayManager.DisplayListener? = null
    private var registeredDisplayId: Int? = null
    private var attachedActivity: WeakReference<Activity>? = null
    private var highMotionActive: Boolean = false

    private fun currentDisplayFor(activity: Activity): Display? =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            activity.display
        } else {
            @Suppress("DEPRECATION")
            activity.windowManager.defaultDisplay
        }

    /**
     * Idempotently attaches to [activity]: unregisters any prior DisplayListener before
     * registering a new one so repeated attach calls never leak listeners.
     */
    @Synchronized
    fun attach(activity: Activity) {
        val dm = activity.getSystemService(Context.DISPLAY_SERVICE) as? DisplayManager
        val display = currentDisplayFor(activity)
        val targetDisplayId = display?.displayId

        displayListener?.let { existing ->
            runCatching { displayManager?.unregisterDisplayListener(existing) }
        }
        displayListener = null

        attachedActivity = WeakReference(activity)
        displayManager = dm
        registeredDisplayId = targetDisplayId

        updateCapabilities(display)

        val stored = TvSettings.tvRefreshRate.value
        val pref = TvRefreshRatePreference.fromString(stored)
        _preference.value = pref
        applyToWindow(activity, pref, highMotionActive)

        // Ensure SurfaceFlinger receives the mode request once the DecorView is attached to the display.
        activity.window?.decorView?.post {
            val act = attachedActivity?.get() ?: return@post
            if (!act.isFinishing && !act.isDestroyed) {
                updateCapabilities(currentDisplayFor(act))
                applyToWindow(act, _preference.value, highMotionActive)
            }
        }

        if (dm != null) {
            val listener = object : DisplayManager.DisplayListener {
                override fun onDisplayAdded(displayId: Int) {}
                override fun onDisplayRemoved(displayId: Int) {}
                override fun onDisplayChanged(displayId: Int) {
                    if (registeredDisplayId == null || displayId == registeredDisplayId) {
                        val currentDisplay = dm.getDisplay(displayId) ?: display
                        updateCapabilities(currentDisplay)
                    }
                }
            }
            displayListener = listener
            dm.registerDisplayListener(listener, null)
        }
    }

    @Synchronized
    fun detach() {
        displayListener?.let { existing ->
            runCatching { displayManager?.unregisterDisplayListener(existing) }
        }
        displayListener = null
        displayManager = null
        registeredDisplayId = null
        attachedActivity = null
    }

    fun updateCapabilities(display: Display?) {
        val caps = TvDisplayCapabilitiesReader.readCapabilities(display)
        _capabilities.value = caps
        Log.d(
            TAG,
            "Active TV Display: ${caps.currentPhysicalWidth}x${caps.currentPhysicalHeight} @ ${caps.actualRefreshRateHz} Hz " +
                "(4K=${caps.is4kSupported}, range=${caps.minSupportedRefreshRateHz}..${caps.maxSupportedRefreshRateHz} Hz, " +
                "120Hz=${caps.is120HzSupported}, mode120=${caps.compatible120ModeId}, mode60=${caps.compatible60ModeId})",
        )
    }

    /**
     * Re-asserts the preferred display mode when the TV window regains focus (e.g. after returning
     * from launcher/screensaver) without causing unnecessary mode switches if already matched.
     */
    fun reapply(activity: Activity) {
        val display = currentDisplayFor(activity)
        updateCapabilities(display)
        applyToWindow(activity, _preference.value, highMotionActive, skipIfMatched = true)
    }

    fun setPreference(activity: Activity, preference: TvRefreshRatePreference) {
        _preference.value = preference
        TvSettings.setTvRefreshRate(preference.name)
        updateCapabilities(currentDisplayFor(activity))
        applyToWindow(activity, preference, highMotionActive)
        // Poll display mode briefly after switching so the UI reflects the actual hardware Hz
        // even on TVs whose DisplayListener fires late or coalesces events.
        activity.window?.decorView?.postDelayed(
            {
                if (!activity.isFinishing && !activity.isDestroyed) {
                    updateCapabilities(currentDisplayFor(activity))
                }
            },
            350L,
        )
    }

    /**
     * Switches between high-motion (lyrics/player animations/transitions) and idle shelf browsing,
     * always clamped to the TV panel's actual hardware refresh capabilities.
     */
    fun setHighMotionScene(active: Boolean) {
        if (highMotionActive == active) return
        highMotionActive = active
        if (_preference.value == TvRefreshRatePreference.MEMC_72) {
            attachedActivity?.get()?.let { act ->
                applyToWindow(act, TvRefreshRatePreference.MEMC_72, active)
            }
        }
    }

    private fun clampRate(requestedHz: Float, caps: TvDisplayCapabilities): Float {
        if (requestedHz <= 0f) return 0f
        val maxHw = caps.maxSupportedRefreshRateHz.coerceAtLeast(caps.actualRefreshRateHz).coerceAtLeast(24f)
        val minHw = caps.minSupportedRefreshRateHz.coerceIn(24f, maxHw)
        return requestedHz.coerceIn(minHw, maxHw)
    }

    /**
     * Applies display mode and refresh rate preferences using standard Android WindowManager
     * and View frame-rate APIs (zero hidden-method reflection) while respecting actual hardware
     * capabilities so 120 Hz and 60 Hz switching takes effect on the TV panel.
     */
    private fun applyToWindow(
        activity: Activity,
        pref: TvRefreshRatePreference,
        highMotion: Boolean,
        skipIfMatched: Boolean = false,
    ) {
        try {
            val window = activity.window ?: return
            if (_capabilities.value.supportedModes.isEmpty()) {
                updateCapabilities(currentDisplayFor(activity))
            }
            val lp = window.attributes ?: WindowManager.LayoutParams()
            val caps = _capabilities.value

            val native4kFallback = caps.preferred4kModeId ?: caps.compatible60ModeId ?: 0
            val targetModeId = when (pref) {
                TvRefreshRatePreference.MEMC_72 -> {
                    if (caps.is72HzSupported && caps.compatible72ModeId != null) {
                        caps.compatible72ModeId
                    } else {
                        caps.compatible60ModeId ?: native4kFallback
                    }
                }
                TvRefreshRatePreference.SYSTEM_AUTO -> caps.preferred4kModeId ?: 0
                TvRefreshRatePreference.SMOOTH_60 -> caps.compatible60ModeId ?: native4kFallback
                TvRefreshRatePreference.ULTRA_120 -> {
                    if (caps.is120HzSupported && caps.compatible120ModeId != null) {
                        caps.compatible120ModeId
                    } else {
                        caps.compatible60ModeId ?: native4kFallback
                    }
                }
            }

            val targetRateHz = when (pref) {
                TvRefreshRatePreference.MEMC_72 -> {
                    if (highMotion) clampRate(72.0f, caps) else 0.0f
                }
                TvRefreshRatePreference.ULTRA_120 -> {
                    if (caps.is120HzSupported) clampRate(120.0f, caps) else clampRate(60.0f, caps)
                }
                TvRefreshRatePreference.SMOOTH_60 -> clampRate(60.0f, caps)
                TvRefreshRatePreference.SYSTEM_AUTO -> 0.0f
            }

            val modeAlreadyMatched = targetModeId != 0 && caps.currentModeId == targetModeId
            if (skipIfMatched && modeAlreadyMatched &&
                Build.VERSION.SDK_INT >= Build.VERSION_CODES.M &&
                lp.preferredDisplayModeId == targetModeId
            ) {
                return
            }

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                lp.preferredDisplayModeId = targetModeId
                @Suppress("DEPRECATION")
                lp.preferredRefreshRate = targetRateHz
            }

            window.attributes = lp

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.VANILLA_ICE_CREAM) {
                window.decorView.requestedFrameRate = if (targetRateHz > 0f) targetRateHz else 0f
            }

            Log.d(
                TAG,
                "Applied display settings: mode=$targetModeId (current=${caps.currentModeId}), " +
                    "rate=${targetRateHz}Hz, pref=$pref, highMotion=$highMotion",
            )
        } catch (e: Exception) {
            Log.w(TAG, "Failed to apply display mode to window", e)
        }
    }
}
