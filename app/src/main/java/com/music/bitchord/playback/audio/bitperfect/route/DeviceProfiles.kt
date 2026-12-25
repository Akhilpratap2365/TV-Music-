package com.music.bitchord.playback.audio.bitperfect.route

import android.app.UiModeManager
import android.content.Context
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.media.AudioDeviceInfo
import android.os.Build
import com.music.bitchord.data.settings.AppSettings
import com.music.bitchord.data.settings.BuiltInDacMode
import com.music.bitchord.playback.AudioRouting

/** Per-device quirks as data, so a new one never becomes a branch in the planner. */
internal data class DeviceProfile(
    /** Direct PCM depths to try first; null keeps the default ladder. */
    val depthOrder: List<Int>? = null,
    /** Prefer Direct PCM ahead of AAudio Exclusive in AUTO mode (e.g. LG Quad DAC ESS HAL). */
    val preferDirectPcm: Boolean = false,
    /** How long an AudioTrack may go without presenting frames before the route is abandoned. */
    val progressTimeoutMs: Long = 1_500L,
    /**
     * Whether Direct PCM may probe and open `ENCODING_PCM_FLOAT` as a 24-bit container.
     * False on devices whose `direct_pcm` HAL only accepts integer PCM (e.g. LG Quad DAC).
     */
    val allowFloatDirectPcm: Boolean = true,
)

internal object DeviceProfiles {
    /** Keyed by Android USB product name. Empty: the default ladder fits every USB DAC seen so far. */
    private val usbOverrides = emptyMap<String, DeviceProfile>()

    /**
     * LG Quad DAC phones expose ESS `direct_pcm` on integer PCM only (`PCM_16_BIT`,
     * `PCM_8_24_BIT`, `PCM_24_BIT_PACKED`, `PCM_32_BIT` — verified on LM-V500N audio policy),
     * never `PCM_FLOAT`. On Android 12+ (API 31+), widening 16-bit losslessly to integer 24/32-bit
     * avoids the 48 kHz primary mixer; on Android 10-11 (API 29-30), public `AudioFormat` lacks
     * integer 24/32-bit encodings so `PCM_FLOAT` must stay disabled to prevent silent mixer fallback.
     */
    private val LG_QUAD_DAC_PROFILE = DeviceProfile(
        depthOrder = listOf(24, 32, 16),
        preferDirectPcm = true,
        progressTimeoutMs = 2_000L,
        allowFloatDirectPcm = false,
    )

    /** Dedicated Android Hi-Res DAPs expose `direct_pcm` HALs and often omit AAudio Exclusive. */
    private val ANDROID_DAP_PROFILE = DeviceProfile(
        depthOrder = null,
        preferDirectPcm = true,
        progressTimeoutMs = 2_500L,
    )

    private val LG_QUAD_DAC_MODEL_PREFIXES = listOf(
        "LGM-V30", "LG-H93", "H930", "H931", "H932", "H933",
        "LG-VS996", "VS996", "LG-US998", "US998", "LG-LS998", "LS998", "LG-AS998", "AS998",
        "LM-V35", "LM-V40", "LM-V50", "LM-V51", "LM-V60",
        "LM-G71", "LM-G81", "LM-G82", "LM-G85",
    )

    private val DAP_MANUFACTURERS = setOf(
        "FIIO",
        "HIBY",
        "SHANLING",
        "IBASSO",
        "CAYIN",
        "ASTELL&KERN",
        "IRIVER",
        "HIDIZS",
        "TEMPOTEC",
        "ACTIVO",
    )

    /** Dedicated Android DAPs known to carry a built-in speaker (do not promote speaker to wired DAC). */
    private val SPEAKER_EQUIPPED_DAP_MODELS = listOf(
        "M300",
        "HIBY M300",
    )

    /** Hardware form-factor flags populated once from [Context]; defaults fail-safe for JVM unit tests. */
    @Volatile var hasTelephony: Boolean = true
    @Volatile var isAutomotive: Boolean = false
    @Volatile var isTv: Boolean = false
    @Volatile var isTablet: Boolean = false

    fun init(context: Context) {
        val app = context.applicationContext
        val pm = app.packageManager
        hasTelephony = runCatching { pm.hasSystemFeature(PackageManager.FEATURE_TELEPHONY) }.getOrDefault(true)
        isAutomotive = runCatching { pm.hasSystemFeature(PackageManager.FEATURE_AUTOMOTIVE) }.getOrDefault(false)
        val uiMode = runCatching {
            app.getSystemService(UiModeManager::class.java)?.currentModeType
        }.getOrNull()
        isTv = runCatching {
            @Suppress("DEPRECATION")
            pm.hasSystemFeature(PackageManager.FEATURE_LEANBACK) ||
                pm.hasSystemFeature(PackageManager.FEATURE_TELEVISION)
        }.getOrDefault(false) || uiMode == Configuration.UI_MODE_TYPE_TELEVISION
        val swDp = runCatching { app.resources.configuration.smallestScreenWidthDp }.getOrDefault(0)
        isTablet = swDp >= 600
        AudioRouting.refreshCarMode(app)
    }

    fun isDedicatedDap(
        manufacturer: String = Build.MANUFACTURER.orEmpty(),
        model: String = Build.MODEL.orEmpty(),
    ): Boolean {
        val mfg = manufacturer.trim().uppercase()
        val mdl = model.trim().uppercase()
        return mfg in DAP_MANUFACTURERS ||
            (mfg == "SONY" && mdl.startsWith("NW-")) ||
            (mfg == "ONKYO" && mdl.startsWith("DP-")) ||
            (mfg == "PIONEER" && mdl.startsWith("XDP-"))
    }

    /**
     * Dedicated Android DAPs with no built-in phone speaker whose primary built-in DAC
     * headphone/line stage may be exposed under `TYPE_BUILTIN_SPEAKER` or `TYPE_BUS`
     * (e.g. FiiO M33 R2R, FiiO M11/M15/M17/M21/M23, iBasso DX, Cayin, Shanling M, A&K).
     */
    fun isSpeakerlessDap(
        manufacturer: String = Build.MANUFACTURER.orEmpty(),
        model: String = Build.MODEL.orEmpty(),
    ): Boolean {
        if (!isDedicatedDap(manufacturer, model)) return false
        val mdl = model.trim().uppercase()
        return SPEAKER_EQUIPPED_DAP_MODELS.none { mdl == it || mdl.startsWith("$it ") || mdl.startsWith("$it-") }
    }

    /**
     * Single source of truth for whether a built-in sink (`TYPE_BUILTIN_SPEAKER` or `TYPE_BUS`)
     * represents a wired Hi-Res built-in DAC output when no explicit wired jack is listed.
     *
     * Automotive head units and active car projection are always blocked, even under manual
     * override, so car bus audio is never hijacked. In [BuiltInDacMode.AUTO], only confirmed
     * speakerless DAPs and standalone `TYPE_BUS` sinks on non-phone/tablet/TV/car hardware are
     * promoted — preventing false positives on Wi-Fi tablets, Chromebooks, and TV boxes.
     */
    fun isBuiltInDapSink(
        type: Int,
        allTypes: Collection<Int>,
        mode: BuiltInDacMode = AppSettings.builtInDacMode.value,
        speakerlessDap: Boolean = isSpeakerlessDap(),
        hasTelephony: Boolean = this.hasTelephony,
        isAutomotive: Boolean = this.isAutomotive,
        isTv: Boolean = this.isTv,
        isTablet: Boolean = this.isTablet,
        isCarMode: Boolean = AudioRouting.isCarMode,
    ): Boolean {
        if (isAutomotive || isCarMode) return false
        if (allTypes.any(AudioRouting::isExplicitWiredType)) return false
        if (type != AudioDeviceInfo.TYPE_BUILTIN_SPEAKER && type != AudioDeviceInfo.TYPE_BUS) return false
        return when (mode) {
            BuiltInDacMode.PHONE_SPEAKER -> false
            BuiltInDacMode.BUILT_IN_DAC -> true
            BuiltInDacMode.AUTO -> when {
                speakerlessDap -> true
                type == AudioDeviceInfo.TYPE_BUS &&
                    !hasTelephony && !isTv && !isTablet &&
                    AudioDeviceInfo.TYPE_BUILTIN_SPEAKER !in allTypes -> true
                else -> false
            }
        }
    }

    fun forUsbOutput(productName: String): DeviceProfile = usbOverrides[productName] ?: DeviceProfile()

    fun forWiredJack(
        productName: String,
        isPromotedBuiltInSink: Boolean = false,
        manufacturer: String = Build.MANUFACTURER.orEmpty(),
        model: String = Build.MODEL.orEmpty(),
    ): DeviceProfile {
        val mfg = manufacturer.trim().uppercase()
        val mdl = model.trim().uppercase()
        if ((mfg == "LGE" || mfg == "LG" || mfg.startsWith("LG ")) &&
            LG_QUAD_DAC_MODEL_PREFIXES.any { mdl.startsWith(it) }
        ) {
            return LG_QUAD_DAC_PROFILE
        }
        if (isPromotedBuiltInSink || isDedicatedDap(manufacturer, model)) {
            return ANDROID_DAP_PROFILE
        }
        return usbOverrides[productName] ?: DeviceProfile()
    }
}
