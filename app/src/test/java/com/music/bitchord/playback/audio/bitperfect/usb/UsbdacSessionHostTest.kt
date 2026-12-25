/*
 * Copyright (C) 2026 ReChord Project
 *
 * Licensed under the GNU General Public License v3.0 (GPL-3.0).
 */
package com.music.bitchord.playback.audio.bitperfect.usb

import com.music.bitchord.data.settings.UsbBufferProfile
import com.music.bitchord.data.settings.UsbCompatibilityMode
import com.music.bitchord.data.settings.UsbDsdMode
import com.music.bitchord.playback.audio.bitperfect.DsdTransportMode
import com.music.bitchord.playback.audio.bitperfect.FailureKind
import com.music.bitchord.playback.audio.bitperfect.HardwareVolumeSnapshot
import dev.usbdac.AltFormat
import dev.usbdac.AltSetting
import dev.usbdac.AsyncFallbackPolicy
import dev.usbdac.ClockReadbackPolicy
import dev.usbdac.DacCapabilities
import dev.usbdac.DacErrorCode
import dev.usbdac.DacException
import dev.usbdac.HandBack
import dev.usbdac.LinkSpeed
import dev.usbdac.Pacing
import dev.usbdac.QuirkPolicy
import dev.usbdac.RateRange
import dev.usbdac.StartupVolume
import dev.usbdac.StreamEncoding
import dev.usbdac.SyncType
import dev.usbdac.UacVersion
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class UsbdacSessionHostTest {

    private fun caps(
        nativeDsdRates: List<Int> = emptyList(),
        supportsDop: Boolean = false,
        dopMaxRate: Int? = null,
        altSettings: List<AltSetting> = emptyList(),
    ) = DacCapabilities(
        uacVersion = UacVersion.V2,
        linkSpeed = LinkSpeed.HIGH,
        altSettings = altSettings,
        pcmSampleRates = listOf(44_100, 48_000, 96_000, 176_400, 192_000),
        pcmBitDepths = listOf(16, 24, 32),
        channelCounts = listOf(2),
        supportsPcm = true,
        supportsDop = supportsDop,
        dopMaxDsdBitRate = dopMaxRate,
        supportsNativeDsd = nativeDsdRates.isNotEmpty(),
        nativeDsdBitRates = nativeDsdRates,
        hasExplicitFeedback = true,
        volume = null,
        hasHardwareVolume = false,
        hasMute = false,
    )

    @Test
    fun safeDefaultConfigAllowsUnusableClockReadbackAndUsesVerifiedQuirks() {
        val config = UsbdacSessionHost.buildConfig(UsbdacSessionOptions())
        assertEquals(QuirkPolicy.VERIFIED_ONLY, config.quirkPolicy)
        assertEquals(ClockReadbackPolicy.ALLOW_UNUSABLE_AFTER_SUCCESSFUL_SET, config.clockReadbackPolicy)
        assertEquals(AsyncFallbackPolicy.FULL_SPEED_UAC1, config.asyncFallbackPolicy)
        assertFalse(config.requireVerifiedRate)
        assertTrue(config.allowUnsynchronizedAsync)
        assertEquals(StartupVolume.Attenuate(UsbdacSessionHost.STARTUP_CAP_DB), config.startupVolume)
        assertEquals(HandBack.RESTORE_ORIGINAL, config.handBack)
        assertEquals(1_000, config.bufferTargetMs)
        assertEquals(1_500, config.bufferCapacityMs)
        assertEquals(100, config.startThresholdMs)
        assertEquals(30, config.busQueueMs)
        assertEquals(15, config.transfersInFlight)
        assertEquals(2_000, config.transferPeriodUs)
        assertTrue(config.captureFeedbackTrace)
        assertFalse(config.adaptiveQueue)
    }

    @Test
    fun strictAndExtendedOptionsConfigureUsbdacAccordingly() {
        val strict = UsbdacSessionHost.buildConfig(
            UsbdacSessionOptions(
                compatibilityMode = UsbCompatibilityMode.EXTENDED,
                strictClockVerification = true,
                bufferProfile = UsbBufferProfile.LOW_CPU,
                requireHardwareVolume = false,
                captureFeedbackTrace = true,
            ),
        )
        assertEquals(QuirkPolicy.SOURCE_BACKED, strict.quirkPolicy)
        assertEquals(ClockReadbackPolicy.REQUIRE_VERIFIED, strict.clockReadbackPolicy)
        assertEquals(AsyncFallbackPolicy.FORBID, strict.asyncFallbackPolicy)
        assertTrue(strict.requireVerifiedRate)
        assertFalse(strict.allowUnsynchronizedAsync)
        assertFalse(strict.requireHardwareVolume)
        assertTrue(strict.captureFeedbackTrace)
        assertEquals(1_500, strict.bufferTargetMs)
        assertEquals(2_000, strict.bufferCapacityMs)
        assertEquals(120, strict.startThresholdMs)
        assertEquals(28, strict.busQueueMs)
        assertEquals(7, strict.transfersInFlight)
        assertEquals(4_000, strict.transferPeriodUs)
        assertFalse(strict.adaptiveQueue)

        val lowLatency = UsbdacSessionHost.buildConfig(
            UsbdacSessionOptions(bufferProfile = UsbBufferProfile.LOW_LATENCY),
        )
        assertEquals(400, lowLatency.bufferTargetMs)
        assertEquals(600, lowLatency.bufferCapacityMs)
        assertEquals(80, lowLatency.startThresholdMs)
        assertEquals(12, lowLatency.busQueueMs)
        assertEquals(8, lowLatency.transfersInFlight)
        assertEquals(1_500, lowLatency.transferPeriodUs)
    }

    @Test
    fun silentKeepAliveTriggersProactivelyAcrossAllAndroidVersionsAndRespectsStopGrace() {
        assertTrue(UsbdacSilentKeepAlive.shouldStartProactively(sdkInt = 26, manufacturer = "LG"))
        assertTrue(UsbdacSilentKeepAlive.shouldStartProactively(sdkInt = 29, manufacturer = "Sony"))
        assertTrue(UsbdacSilentKeepAlive.shouldStartProactively(sdkInt = 33, manufacturer = "Google"))
        assertTrue(UsbdacSilentKeepAlive.shouldStartProactively(sdkInt = 34, manufacturer = "Google"))
        assertTrue(UsbdacSilentKeepAlive.shouldStartProactively(sdkInt = 37, manufacturer = "Samsung"))
        assertFalse(UsbdacSilentKeepAlive.shouldStartProactively(sdkInt = 25, manufacturer = "Google"))
        assertTrue(UsbdacSilentKeepAlive.KEEP_ALIVE_GAIN > 0f && UsbdacSilentKeepAlive.KEEP_ALIVE_GAIN < 0.001f)

        assertTrue(UsbdacSilentKeepAlive.isActiveOrRecentlyStopped(active = true, lastStoppedAtMs = 0L, nowMs = 1_000L))
        assertFalse(UsbdacSilentKeepAlive.isActiveOrRecentlyStopped(active = false, lastStoppedAtMs = 0L, nowMs = 1_000L))
        assertTrue(UsbdacSilentKeepAlive.isActiveOrRecentlyStopped(active = false, lastStoppedAtMs = 1_000L, nowMs = 1_499L))
        assertFalse(UsbdacSilentKeepAlive.isActiveOrRecentlyStopped(active = false, lastStoppedAtMs = 1_000L, nowMs = 1_500L))
    }

    @Test
    fun wakeLockGenerationAndRefreshRulesHoldAcrossRetunesWithoutLeaking() {
        assertTrue(UsbdacWakeLock.isGenerationAllowed(ownerGeneration = 0L, requestGeneration = 1L))
        assertTrue(UsbdacWakeLock.isGenerationAllowed(ownerGeneration = 5L, requestGeneration = 5L))
        assertTrue(UsbdacWakeLock.isGenerationAllowed(ownerGeneration = 5L, requestGeneration = 6L))
        assertFalse(UsbdacWakeLock.isGenerationAllowed(ownerGeneration = 6L, requestGeneration = 5L))

        assertFalse(UsbdacWakeLock.shouldRefresh(held = false, lastAcquiredAtMs = 1_000L, nowMs = 400_000L))
        assertFalse(
            UsbdacWakeLock.shouldRefresh(
                held = true,
                lastAcquiredAtMs = 1_000L,
                nowMs = 1_000L + UsbdacWakeLock.REFRESH_INTERVAL_MS - 1L,
            ),
        )
        assertTrue(
            UsbdacWakeLock.shouldRefresh(
                held = true,
                lastAcquiredAtMs = 1_000L,
                nowMs = 1_000L + UsbdacWakeLock.REFRESH_INTERVAL_MS,
            ),
        )
        assertTrue(UsbdacWakeLock.WAKE_LOCK_TIMEOUT_MS > UsbdacWakeLock.REFRESH_INTERVAL_MS)
    }

    @Test
    fun hintSessionDiscoversNativeWorkerTidsAndDeduplicatesSessionTids() {
        val discovered = UsbdacHintSession.discoverNativeWorkerTids(
            before = setOf(10, 11),
            after = setOf(10, 11, 12, 13, 14, 15, 16),
            currentTid = 12,
            commLookup = { tid ->
                when (tid) {
                    13 -> "Binder:1234_2"
                    14 -> "usbdac-iso"
                    15 -> "ReChord-usb-kee"
                    16 -> "pool-3-thread-1"
                    else -> null
                }
            },
        )
        assertArrayEquals(intArrayOf(14), discovered)
        assertArrayEquals(
            intArrayOf(100, 14, 18),
            UsbdacHintSession.collectSessionTids(feederTid = 100, extraTids = intArrayOf(0, -1, 100, 14, 14, 18)),
        )
    }

    @Test
    fun hintSessionOnlyReportsOverTargetWhenFaultsGrow() {
        assertEquals(
            UsbdacHintSession.BOOST_REPORT_NS,
            UsbdacHintSession.computeReportWorkNs(faultGrew = true, lastTurnaroundUs = 500L),
        )
        assertEquals(
            UsbdacHintSession.TARGET_WORK_NS,
            UsbdacHintSession.computeReportWorkNs(faultGrew = false, lastTurnaroundUs = 60_000L),
        )
        assertEquals(
            2_500_000L,
            UsbdacHintSession.computeReportWorkNs(faultGrew = false, lastTurnaroundUs = 2_500L),
        )
    }

    @Test
    fun hintSessionIsolatesApi31TypesFromOuterClass() {
        val directHintFields = UsbdacHintSession::class.java.declaredFields.filter {
            it.type.name.contains("PerformanceHintManager")
        }
        assertTrue("UsbdacHintSession must isolate API 31 types inside Api31Delegate", directHintFields.isEmpty())
        UsbdacHintSession.start(generation = 1L, feederTid = 1234)
        UsbdacHintSession.pulse(
            generation = 1L,
            nowNs = 1_000_000_000L,
            lastTurnaroundUs = 1_500L,
            underruns = 0L,
            lostFrames = 0L,
            workerGapOver50ms = 0L,
        )
        UsbdacHintSession.stop(generation = 1L)
    }

    @Test
    fun resolveDsdModeIsSafeByDefaultAndRespectsUserOverride() {
        val nativeAndDop = caps(
            nativeDsdRates = listOf(2_822_400, 5_644_800),
            supportsDop = true,
            dopMaxRate = 5_644_800,
        )
        val dopOnly = caps(
            nativeDsdRates = emptyList(),
            supportsDop = true,
            dopMaxRate = 2_822_400,
        )
        // Auto selects Native DSD only when advertised, never guesses DoP.
        assertEquals(
            DsdTransportMode.NATIVE_DSD,
            UsbdacSessionHost.resolveDsdMode(nativeAndDop, 2_822_400, 2, UsbDsdMode.AUTO),
        )
        assertEquals(
            DsdTransportMode.NONE,
            UsbdacSessionHost.resolveDsdMode(dopOnly, 2_822_400, 2, UsbDsdMode.AUTO),
        )
        // Explicit DoP works when DAC advertises DoP rate.
        assertEquals(
            DsdTransportMode.DOP,
            UsbdacSessionHost.resolveDsdMode(dopOnly, 2_822_400, 2, UsbDsdMode.DOP),
        )
        assertEquals(
            DsdTransportMode.NONE,
            UsbdacSessionHost.resolveDsdMode(dopOnly, 5_644_800, 2, UsbDsdMode.DOP),
        )
        // Explicit PCM always disables raw DSD.
        assertEquals(
            DsdTransportMode.NONE,
            UsbdacSessionHost.resolveDsdMode(nativeAndDop, 2_822_400, 2, UsbDsdMode.PCM),
        )
        // Mono DSD on a stereo-only DAC must not claim raw DSD (exact channel match required).
        assertEquals(
            DsdTransportMode.NONE,
            UsbdacSessionHost.resolveDsdMode(nativeAndDop, 2_822_400, 1, UsbDsdMode.AUTO),
        )
        assertEquals(
            DsdTransportMode.NONE,
            UsbdacSessionHost.resolveDsdMode(nativeAndDop, 2_822_400, 1, UsbDsdMode.DOP),
        )
    }

    @Test
    fun supportsExactPcmMatchesDiscreteRatesAndRangesAndMonoPromotion() {
        val alt = AltSetting(
            interfaceNumber = 1,
            altSetting = 1,
            endpointAddress = 0x01,
            format = AltFormat.PCM,
            channels = 2,
            subslotBytes = 4,
            validBits = 24,
            rateRanges = listOf(RateRange(44_100, 192_000, 0)),
            sampleRates = listOf(44_100, 48_000, 96_000),
            syncType = SyncType.ASYNCHRONOUS,
            feedbackEndpoint = 0x81,
            maxPacketBytes = 1024,
            serviceIntervalUs = 125,
            uacVersion = UacVersion.V2,
            pacing = Pacing.ExplicitFeedback(0x81),
        )
        val c = caps(altSettings = listOf(alt))
        assertTrue(UsbdacSessionHost.supportsExactPcm(c, 96_000, 2, 24))
        assertTrue(UsbdacSessionHost.supportsExactPcm(c, 48_000, 1, 16))
        assertFalse(UsbdacSessionHost.supportsExactPcm(c, 96_000, 2, 32))
        assertFalse(UsbdacSessionHost.supportsExactPcm(c, 384_000, 2, 24))
    }

    @Test
    fun mapsDacExceptionCodesToRechordFailureKinds() {
        val lost = UsbdacSessionHost.mapException(DacException(DacErrorCode.DEVICE_LOST, "gone"), claimed = true)
        assertEquals(FailureKind.ROUTE_CHANGED, lost.kind)
        assertTrue(lost.awaitsHandback)

        val unsupported = UsbdacSessionHost.mapException(DacException(DacErrorCode.UNSUPPORTED, "rate"), claimed = true)
        assertEquals(FailureKind.FORMAT_REJECTED, unsupported.kind)
        assertEquals(UsbdacDirectTransport.RATE_NOT_OFFERED, unsupported.message)

        val busy = UsbdacSessionHost.mapException(DacException(DacErrorCode.BUSY, "busy"), claimed = false)
        assertEquals(FailureKind.IO, busy.kind)
        assertTrue(busy.retrySame)
        assertEquals(UsbdacDirectTransport.CLOSING_MESSAGE, busy.message)

        val streamLost = UsbdacDirectTransport.mapStreamFailure(DacException(DacErrorCode.DEVICE_LOST, "unplugged"))
        assertEquals(FailureKind.ROUTE_CHANGED, streamLost.kind)
        assertTrue(streamLost.disconnected)
        val streamIo = UsbdacDirectTransport.mapStreamFailure(DacException(DacErrorCode.OPEN_FAILED, "transient"))
        assertEquals(FailureKind.IO, streamIo.kind)
        assertFalse(streamIo.disconnected)
    }

    @Test
    fun persistedDsdCapabilitiesRoundTripAndMatchLiveResolution() {
        val live = caps(
            nativeDsdRates = listOf(2_822_400, 5_644_800),
            supportsDop = true,
            dopMaxRate = 2_822_400,
        )
        val persisted = PersistedDsdCapabilities.from(live)
        val decoded = PersistedDsdCapabilities.decode(persisted.encode())
        assertEquals(persisted, decoded)
        assertEquals(
            DsdTransportMode.NATIVE_DSD,
            UsbdacSessionHost.resolveDsdMode(decoded, 5_644_800, 2, UsbDsdMode.AUTO),
        )
        assertEquals(
            DsdTransportMode.DOP,
            UsbdacSessionHost.resolveDsdMode(decoded, 2_822_400, 2, UsbDsdMode.DOP),
        )
        assertEquals(
            DsdTransportMode.NONE,
            UsbdacSessionHost.resolveDsdMode(decoded, 5_644_800, 2, UsbDsdMode.DOP),
        )
        assertEquals(
            DsdTransportMode.NONE,
            UsbdacSessionHost.resolveDsdMode(decoded, 2_822_400, 1, UsbDsdMode.AUTO),
        )
        assertNull(PersistedDsdCapabilities.decode(""))
        assertNull(PersistedDsdCapabilities.decode("corrupt"))
    }

    @Test
    fun directUsbPcmAcceptsFloat32AndRejectsUnsigned8Bit() {
        val floatAlt = AltSetting(
            interfaceNumber = 1,
            altSetting = 1,
            endpointAddress = 0x01,
            format = AltFormat.PCM_FLOAT32,
            channels = 2,
            subslotBytes = 4,
            validBits = 32,
            rateRanges = emptyList(),
            sampleRates = listOf(48_000, 96_000),
            syncType = SyncType.ASYNCHRONOUS,
            feedbackEndpoint = 0x81,
            maxPacketBytes = 1024,
            serviceIntervalUs = 125,
            uacVersion = UacVersion.V2,
            pacing = Pacing.ExplicitFeedback(0x81),
        )
        val u8Alt = floatAlt.copy(altSetting = 2, format = AltFormat.PCM_U8, subslotBytes = 1, validBits = 8)
        assertTrue(UsbdacSessionHost.supportsExactPcm(caps(altSettings = listOf(floatAlt)), 96_000, 2, 24))
        assertFalse(UsbdacSessionHost.supportsExactPcm(caps(altSettings = listOf(u8Alt)), 96_000, 2, 8))
        assertTrue(UsbdacDirectTransport.isSupportedPcmEncoding(StreamEncoding.PCM))
        assertTrue(UsbdacDirectTransport.isSupportedPcmEncoding(StreamEncoding.PCM_FLOAT32))
        assertFalse(UsbdacDirectTransport.isSupportedPcmEncoding(StreamEncoding.PCM_U8))
    }

    @Test
    fun underrunDiagnosticsUsesSteppedBackoffToPreventLogFlooding() {
        assertFalse(UsbdacDirectTransport.shouldReportUsbUnderruns(0, 0))
        assertFalse(UsbdacDirectTransport.shouldReportUsbUnderruns(2, 0))
        assertTrue(UsbdacDirectTransport.shouldReportUsbUnderruns(3, 0))
        assertFalse(UsbdacDirectTransport.shouldReportUsbUnderruns(22, 3))
        assertTrue(UsbdacDirectTransport.shouldReportUsbUnderruns(23, 3))
        assertFalse(UsbdacDirectTransport.shouldReportUsbUnderruns(122, 23))
        assertTrue(UsbdacDirectTransport.shouldReportUsbUnderruns(123, 23))
        assertFalse(UsbdacDirectTransport.shouldReportUsbUnderruns(722, 223))
        assertTrue(UsbdacDirectTransport.shouldReportUsbUnderruns(723, 223))
        assertFalse(UsbdacDirectTransport.shouldReportUsbUnderruns(3_222, 1_223))
        assertTrue(UsbdacDirectTransport.shouldReportUsbUnderruns(3_223, 1_223))
    }

    @Test
    fun safeRestoreDbRespectsStartupLimitUntilUserConfirmsLouderOnSameAttachment() {
        val quietStart = HardwareVolumeSnapshot(
            available = true,
            minDb = -60.0,
            maxDb = 0.0,
            stepDb = 0.5,
            currentDb = -40.0,
            restoreLimitDb = -20.0,
        )
        // Cold attach: never restore above DAC's original -20 dB level.
        assertEquals(-20.0, UsbdacDirectTransport.safeRestoreDb(quietStart, 0.85f), 0.001)
        assertTrue(UsbdacDirectTransport.safeRestoreDb(quietStart, 0.25f) < -20.0)

        // Listener raised volume to -10 dB on this attachment; reopen preserves their choice.
        UsbdacSessionHost.noteUserConfirmedVolumeDb(deviceId = 42, db = -10.0)
        assertEquals(
            -10.0,
            UsbdacDirectTransport.safeRestoreDb(
                quietStart,
                targetFraction = 0.85f,
                userConfirmedDb = UsbdacSessionHost.userConfirmedVolumeDb(42),
            ),
            0.001,
        )
        // Detach clears confirmed level so next plug-in restores ear-safety cap.
        UsbdacSessionHost.onDetached(42)
        assertNull(UsbdacSessionHost.userConfirmedVolumeDb(42))
        assertEquals(
            -20.0,
            UsbdacDirectTransport.safeRestoreDb(
                quietStart,
                targetFraction = 0.85f,
                userConfirmedDb = UsbdacSessionHost.userConfirmedVolumeDb(42),
            ),
            0.001,
        )
    }

    @Test
    fun nonFiniteStartupLimitFallsBackToEarSafeStartupCap() {
        assertEquals(
            UsbdacSessionHost.STARTUP_CAP_DB,
            UsbdacSessionHost.resolveRestoreLimitDb(Double.NEGATIVE_INFINITY, -60.0, 0.0),
            0.001,
        )
        assertEquals(
            UsbdacSessionHost.STARTUP_CAP_DB,
            UsbdacSessionHost.resolveRestoreLimitDb(Double.NaN, -60.0, 0.0),
            0.001,
        )
        assertEquals(
            -20.0,
            UsbdacSessionHost.resolveRestoreLimitDb(-20.0, -60.0, 0.0),
            0.001,
        )
    }

    @Test
    fun desiredNativeLogLevelUsesDebugOnlyForDebugBuildAndWarnForRelease() {
        assertEquals(UsbdacSessionHost.LOG_LEVEL_DEBUG, UsbdacSessionHost.desiredNativeLogLevel(isDebugBuild = true))
        assertEquals(UsbdacSessionHost.LOG_LEVEL_WARN, UsbdacSessionHost.desiredNativeLogLevel(isDebugBuild = false))
    }

    @Test
    fun pendingCleanupRetainedUntilReadyAndFinishedOnAwait() {
        var ready = false
        var finished = false
        val cleanup = object : UsbdacSessionHost.PendingCleanupHandle {
            override val isReady: Boolean get() = ready
            override fun finish(): Boolean {
                if (!ready) return false
                finished = true
                return true
            }
        }
        UsbdacSessionHost.registerPendingCleanup(deviceId = 777, cleanup = cleanup)
        assertTrue(UsbdacSessionHost.hasPendingCleanup(777))
        // Not ready yet: await returns false and retains handle.
        assertFalse(UsbdacSessionHost.awaitPendingCleanup(deviceId = 777, timeoutMs = 15L, pollStepMs = 5L))
        assertTrue(UsbdacSessionHost.hasPendingCleanup(777))
        assertFalse(finished)
        // Once ready, awaitPendingCleanup finishes and clears the handle.
        ready = true
        assertTrue(UsbdacSessionHost.awaitPendingCleanup(deviceId = 777, timeoutMs = 100L, pollStepMs = 5L))
        assertTrue(finished)
        assertFalse(UsbdacSessionHost.hasPendingCleanup(777))
    }

    @Test
    fun uac3LegacyRejectionIsRememberedPerFormatAndClearedOnDetach() {
        assertFalse(UsbdacSessionHost.isUac3LegacyRejected(deviceId = 888, rate = 96_000, channels = 2, sourceBits = 24))
        UsbdacSessionHost.noteUac3LegacyRejected(deviceId = 888, rate = 96_000, channels = 2, sourceBits = 24)
        assertTrue(UsbdacSessionHost.isUac3LegacyRejected(deviceId = 888, rate = 96_000, channels = 2, sourceBits = 24))
        assertFalse(UsbdacSessionHost.isUac3LegacyRejected(deviceId = 888, rate = 192_000, channels = 2, sourceBits = 24))
        UsbdacSessionHost.onDetached(888)
        assertFalse(UsbdacSessionHost.isUac3LegacyRejected(deviceId = 888, rate = 96_000, channels = 2, sourceBits = 24))
    }

    @Test
    fun coldStartProbeCooldownExpiresAndClearsOnDetach() {
        val deviceId = 991
        val t0 = 10_000L
        UsbdacSessionHost.onDetached(deviceId)
        assertFalse(UsbdacSessionHost.isProbeCoolingDown(deviceId, t0))
        UsbdacSessionHost.noteProbeFailed(deviceId, t0)
        assertTrue(UsbdacSessionHost.isProbeCoolingDown(deviceId, t0 + 1_000L))
        assertFalse(UsbdacSessionHost.isProbeCoolingDown(deviceId, t0 + UsbdacSessionHost.PROBE_FAILURE_COOLDOWN_MS))
        UsbdacSessionHost.noteProbeFailed(deviceId, t0)
        UsbdacSessionHost.onDetached(deviceId)
        assertFalse(UsbdacSessionHost.isProbeCoolingDown(deviceId, t0 + 1_000L))
    }

    @Test
    fun audioFidelityIncludesDopHintOnlyWhenUsbDopHintEnabled() {
        val withHint = com.music.bitchord.playback.audio.AudioFidelity.assess(
            com.music.bitchord.playback.audio.AudioFidelity.Inputs(
                routeKind = com.music.bitchord.playback.AudioRouting.Kind.USB,
                verifiedTransportActive = true,
                verifiedTransportExact = true,
                dsd = true,
                usbDsdDopHint = true,
                sourceRateHz = 176_400,
                outputRateHz = 176_400,
            ),
        )
        assertTrue(withHint.deductions.any { it.label.contains("DoP") })

        val withoutHint = com.music.bitchord.playback.audio.AudioFidelity.assess(
            com.music.bitchord.playback.audio.AudioFidelity.Inputs(
                routeKind = com.music.bitchord.playback.AudioRouting.Kind.USB,
                verifiedTransportActive = true,
                verifiedTransportExact = true,
                dsd = true,
                usbDsdDopHint = false,
                sourceRateHz = 176_400,
                outputRateHz = 176_400,
            ),
        )
        assertTrue(withoutHint.deductions.any { it.label == "DSD converted to PCM" })
    }

    @Test
    fun autoDsdOnlyAutoSelectsDopWhenExplicitDopAltIsAdvertised() {
        val dopAlt = AltSetting(
            interfaceNumber = 1,
            altSetting = 3,
            endpointAddress = 0x01,
            format = AltFormat.DOP,
            channels = 2,
            subslotBytes = 4,
            validBits = 24,
            rateRanges = emptyList(),
            sampleRates = listOf(176_400, 352_800),
            syncType = SyncType.ASYNCHRONOUS,
            feedbackEndpoint = 0x81,
            maxPacketBytes = 776,
            serviceIntervalUs = 125,
            uacVersion = UacVersion.V2,
            pacing = Pacing.Adaptive,
        )
        // Explicit AltFormat.DOP -> AUTO safely picks DoP when Native DSD is absent.
        val explicitDopCaps = caps(
            nativeDsdRates = emptyList(),
            supportsDop = true,
            dopMaxRate = 5_644_800,
            altSettings = listOf(dopAlt),
        )
        assertEquals(
            DsdTransportMode.DOP,
            UsbdacSessionHost.resolveDsdMode(explicitDopCaps, 2_822_400, 2, UsbDsdMode.AUTO),
        )
        // Native DSD64 only + generic PCM supportsDop (no AltFormat.DOP) -> DSD128 stays NONE in AUTO (never static).
        val nativeOnlyCaps = caps(
            nativeDsdRates = listOf(2_822_400),
            supportsDop = true,
            dopMaxRate = 5_644_800,
            altSettings = emptyList(),
        )
        assertEquals(
            DsdTransportMode.NONE,
            UsbdacSessionHost.resolveDsdMode(nativeOnlyCaps, 5_644_800, 2, UsbDsdMode.AUTO),
        )
        assertEquals(
            DsdTransportMode.DOP,
            UsbdacSessionHost.resolveDsdMode(nativeOnlyCaps, 5_644_800, 2, UsbDsdMode.DOP),
        )
    }

    @Test
    fun persistedDsdCapabilitiesTagsCompatModeAndDefaultsLegacyEntriesToStandard() {
        val legacy = PersistedDsdCapabilities.decode("ch=2;native=2822400;dop=5644800")!!
        assertEquals(UsbCompatibilityMode.STANDARD, legacy.compatibilityMode)
        assertFalse(legacy.explicitDop)

        val extended = PersistedDsdCapabilities(
            channels = setOf(2),
            nativeDsdBitRates = setOf(2_822_400, 5_644_800),
            dopMaxDsdBitRate = 5_644_800,
            compatibilityMode = UsbCompatibilityMode.EXTENDED,
            explicitDop = true,
        )
        val roundTrip = PersistedDsdCapabilities.decode(extended.encode())!!
        assertEquals(extended, roundTrip)
    }

    @Test
    fun supportsExactPcmStateMarksDynamicUac2AndUntriedUac3AsUncertain() {
        val dynamicAlt = AltSetting(
            interfaceNumber = 1,
            altSetting = 1,
            endpointAddress = 0x01,
            format = AltFormat.PCM,
            channels = 2,
            subslotBytes = 4,
            validBits = 24,
            rateRanges = emptyList(),
            sampleRates = emptyList(),
            syncType = SyncType.ASYNCHRONOUS,
            feedbackEndpoint = 0x81,
            maxPacketBytes = 776,
            serviceIntervalUs = 125,
            uacVersion = UacVersion.V2,
            pacing = Pacing.Adaptive,
        )
        assertEquals(
            ExactPcmSupport.UNCERTAIN,
            UsbdacSessionHost.supportsExactPcmState(
                caps(altSettings = listOf(dynamicAlt)),
                rate = 44_100,
                channels = 2,
                sourceBits = 24,
            ),
        )
        val uac3Fixed48 = caps(altSettings = emptyList()).copy(uacVersion = UacVersion.V3, supportsPcm = false)
        assertEquals(
            ExactPcmSupport.UNCERTAIN,
            UsbdacSessionHost.supportsExactPcmState(
                uac3Fixed48,
                rate = 96_000,
                channels = 2,
                sourceBits = 24,
                allowUac3LegacyFallback = true,
            ),
        )
        assertEquals(
            ExactPcmSupport.UNSUPPORTED,
            UsbdacSessionHost.supportsExactPcmState(
                uac3Fixed48,
                rate = 96_000,
                channels = 2,
                sourceBits = 24,
                allowUac3LegacyFallback = false,
            ),
        )
    }

    @Test
    fun exclusiveUnavailableMapsToTransientRetrySameAndFailureKindMatchesStreamMapper() {
        val mapped = UsbdacSessionHost.mapException(
            DacException(DacErrorCode.EXCLUSIVE_UNAVAILABLE, "in use"),
            claimed = false,
        )
        assertEquals(FailureKind.IO, mapped.kind)
        assertEquals(UsbdacDirectTransport.CLOSING_MESSAGE, mapped.message)
        assertTrue(mapped.retrySame)
        assertEquals(
            UsbdacSessionHost.failureKindFor(DacErrorCode.CLOCK_UNVERIFIED),
            UsbdacDirectTransport.mapStreamFailure(DacException(DacErrorCode.CLOCK_UNVERIFIED, "clock")).kind,
        )
    }
}
