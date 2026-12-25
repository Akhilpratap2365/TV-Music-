package com.music.bitchord.playback.audio.bitperfect

import com.music.bitchord.data.settings.BitPerfectMode
import com.music.bitchord.data.settings.WiredHiResDriver
import com.music.bitchord.playback.AudioRouting
import com.music.bitchord.playback.audio.bitperfect.route.RouteCandidate
import com.music.bitchord.playback.audio.bitperfect.route.RoutePlan
import com.music.bitchord.playback.audio.bitperfect.route.RouteSkip
import com.music.bitchord.playback.audio.bitperfect.route.RouteStep
import com.music.bitchord.playback.audio.bitperfect.route.SkipReason
import com.music.bitchord.playback.audio.bitperfect.usb.UsbdacTelemetry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class OutputDiagnosticsTest {
    @Test
    fun nativeMessageSplitsReasonFromAttempts() {
        val (reason, attempts) = OutputDiagnostics.splitNative("USB startup timed out | c0:44100/24/alt1=USB error@set-rate;")
        assertEquals("USB startup timed out", reason)
        assertEquals("c0:44100/24/alt1=USB error@set-rate;", attempts)
        assertEquals("USB rate not offered" to null, OutputDiagnostics.splitNative("USB rate not offered"))
    }

    @Test
    fun sanitizeKeepsFixedCodesAndBoundsLength() {
        assertEquals("a1:b;c", OutputDiagnostics.sanitize("a1:b;c\n?#<>"))
        assertFalse(OutputDiagnostics.sanitize("user@example <tag> \u0000 é").contains("<"))
        assertEquals(10, OutputDiagnostics.sanitize("a".repeat(100), 10).length)
    }

    @Test
    fun openFailureLineNamesCodeKindAndAttempts() {
        val cause = IllegalStateException("usb_x | c0:96000/24/alt2=USB clock rate could not be verified@clock-valid;")
        val error = BitPerfectTransportException("unsupported", cause, FailureKind.IO, awaitsHandback = true)
        val line = OutputDiagnostics.openFailureLine(BitPerfectDriver.USB_DIRECT, 96_000, 24, false, error)
        assertTrue(line.contains("USB_DIRECT 96000Hz/24bit convert=no"))
        assertTrue(line.contains("code=unsupported, kind=IO, awaitsHandback=yes"))
        assertTrue(line.contains("attempts=c0:96000/24/alt2=USB clock rate could not be verified@clock-valid;"))
    }

    @Test
    fun fallbackNoteUsesFirstFaultOrErrorClass() {
        val fault = FaultNote(1_000, "USB_DIRECT", "IO", "USB worker failed")
        val error = BitPerfectTransportException("x", kind = FailureKind.IO)
        assertEquals(
            "fell back to normal output 640 ms after the first fault: driver=USB_DIRECT, kind=IO, code=USB worker failed",
            fallbackNote(fault, error, 1_640),
        )
        assertEquals(
            "paused on disconnect 40 ms after the first fault: driver=USB_DIRECT, kind=IO, code=USB worker failed",
            fallbackNote(fault, error, 1_040, pausedOnDisconnect = true),
        )
        assertTrue(fallbackNote(null, error, 5).contains("kind=IO"))
        assertTrue(fallbackNote(null, error, 5, pausedOnDisconnect = true).startsWith("paused on disconnect:"))
    }

    @Test
    fun androidUsbDetailNamesMixerStatusRatesAndVolume() {
        val line = OutputDiagnostics.androidUsbDetail(
            usbIds = "20b1:3008",
            mixerStatus = "bitperfect 0 of 2",
            mixer = null,
            encodings = listOf("float", "32"),
            profiles = listOf("32@44100,48000,88200"),
            directDepths = setOf(32, 24),
            opened = 32,
            rateListed = "yes",
            volume = "7/15",
            guardEngaged = false,
        )
        assertEquals(
            "android usb usb=20b1:3008, mixer=bitperfect 0 of 2, encodings=[float,32], " +
                "profiles=[32@44100,48000,88200], directDepths=[24,32], opened=32, rateListed=yes, volume=7/15, " +
                "mediaGuard=off",
            line,
        )
    }

    @Test
    fun underrunLinesAreReportedOnFirstAndOnGrowth() {
        assertFalse(OutputDiagnostics.shouldReportUnderruns(0, 0))
        assertTrue(OutputDiagnostics.shouldReportUnderruns(1, 0))
        assertFalse(OutputDiagnostics.shouldReportUnderruns(3, 1))
        assertTrue(OutputDiagnostics.shouldReportUnderruns(6, 1))
        assertEquals(
            "AudioTrack underruns: 2 on DIRECT_PCM 44100Hz/24bit, 120 ms after open",
            OutputDiagnostics.audioTrackUnderrunLine("DIRECT_PCM", 44_100, 24, 2, 120),
        )
    }

    @Test
    fun slowStartLineSplitsTheWait() {
        assertEquals(
            "slow start: USB_DIRECT took 1916 ms from open to first audio " +
                "(open to play 600 ms, play to audio 1316 ms, lead-in silence 500 ms)",
            OutputDiagnostics.slowStartLine("USB_DIRECT", 1916, 600, 1316, 500),
        )
    }

    @Test
    fun encodingNamesAreBitsOrFloat() {
        assertEquals("16", OutputDiagnostics.encodingName(android.media.AudioFormat.ENCODING_PCM_16BIT))
        assertEquals("float", OutputDiagnostics.encodingName(android.media.AudioFormat.ENCODING_PCM_FLOAT))
        assertEquals("24", OutputDiagnostics.encodingName(21))
        assertEquals("32", OutputDiagnostics.encodingName(22))
        assertEquals("x99", OutputDiagnostics.encodingName(99))
    }

    @Test
    fun snapshotIsEmptyUntilAnOpenHappens() {
        OutputDiagnostics.resetForTest()
        assertEquals("", OutputDiagnostics.snapshot(blockReason = null, dolbyAtmos = false))
        OutputDiagnostics.noteOpened(BitPerfectDriver.USB_DIRECT, "USB_DIRECT usb=1234:abcd")
        assertTrue(OutputDiagnostics.snapshot(blockReason = null, dolbyAtmos = false).contains("opens: USB_DIRECT 1"))
        assertTrue(OutputDiagnostics.snapshot(blockReason = null, dolbyAtmos = false).contains("last open: USB_DIRECT usb=1234:abcd"))
        OutputDiagnostics.resetForTest()
    }

    @Test
    fun snapshotSurfacesDirectBlockAndAtmosEvenWithoutOpens() {
        OutputDiagnostics.resetForTest()
        val snap = OutputDiagnostics.snapshot(
            blockReason = DirectUsbBlockReason.DOLBY_ATMOS,
            dolbyAtmos = true,
        )
        assertTrue(snap.contains("directBlock: DOLBY_ATMOS"))
        assertTrue(snap.contains("atmos: on"))
        OutputDiagnostics.resetForTest()
    }

    @Test
    fun resolveBlockReasonCoversAllElevenGatesAndClearsWhenActiveOrOff() {
        fun resolve(
            configured: BitPerfectMode = BitPerfectMode.USB_DIRECT,
            dolbyAtmos: Boolean = false,
            effective: BitPerfectMode = configured,
            active: Boolean = false,
            driver: String? = null,
            nativeAvailable: Boolean = true,
            car: Boolean = false,
            selected: AudioRouting.Kind? = null,
            newest: AudioRouting.Kind? = AudioRouting.Kind.USB,
            hasDirect: Boolean = true,
            hasAndroidUsb: Boolean = true,
            hasWired: Boolean = false,
            wiredDriver: WiredHiResDriver = WiredHiResDriver.AUTO,
            permitted: Boolean = true,
            volumeApprovalNeeded: Boolean = false,
            hold: Boolean = false,
            channels: Int? = 2,
            skips: List<SkipReason> = emptyList(),
            exact: Boolean = false,
            dacLimited: Boolean = false,
        ) = BitPerfectOutput.resolveBlockReason(
            configuredMode = configured,
            dolbyAtmos = dolbyAtmos,
            effectiveMode = effective,
            statusActive = active,
            activeDriver = driver,
            nativeAvailable = nativeAvailable,
            isCarProjection = car,
            selectedOutputKind = selected,
            newestOutputKind = newest,
            hasUsbDirectDevice = hasDirect,
            hasAndroidUsbDevice = hasAndroidUsb,
            hasWiredHiResDevice = hasWired,
            wiredHiResDriver = wiredDriver,
            directPermitted = permitted,
            volumeApprovalNeeded = volumeApprovalNeeded,
            systemOutputHold = hold,
            lastChannels = channels,
            lastPlanSkips = skips,
            statusExact = exact,
            statusDacLimited = dacLimited,
        )

        // Clears when OFF, active Direct USB, intentional Android 14+ USB, or exact Bit-Perfect fallback
        assertNull(resolve(configured = BitPerfectMode.OFF))
        assertNull(resolve(active = true, driver = BitPerfectDriver.USB_DIRECT.label))
        assertNull(resolve(configured = BitPerfectMode.USB_ANDROID, active = true, driver = BitPerfectDriver.DIRECT_PCM.label))
        assertNull(
            resolve(
                configured = BitPerfectMode.USB_DIRECT,
                active = true,
                driver = BitPerfectDriver.DIRECT_PCM.label,
                skips = listOf(SkipReason.UNSUPPORTED),
                exact = true,
                dacLimited = false,
            ),
        )
        assertNull(
            resolve(
                configured = BitPerfectMode.USB_DIRECT,
                active = true,
                driver = BitPerfectDriver.ANDROID_MIXER.label,
                skips = listOf(SkipReason.UNSUPPORTED),
                exact = true,
                dacLimited = false,
            ),
        )

        // Still surfaces block reason when USB_DIRECT fell back to non-exact / DAC-limited Direct PCM
        assertEquals(
            DirectUsbBlockReason.VOLUME_APPROVAL_NEEDED,
            resolve(
                active = true,
                driver = BitPerfectDriver.DIRECT_PCM.label,
                volumeApprovalNeeded = true,
                exact = false,
                dacLimited = true,
            ),
        )

        // All 11 gates
        assertEquals(DirectUsbBlockReason.DOLBY_ATMOS, resolve(dolbyAtmos = true))
        assertEquals(DirectUsbBlockReason.CAR_PROJECTION, resolve(car = true))
        assertEquals(DirectUsbBlockReason.NATIVE_UNAVAILABLE, resolve(nativeAvailable = false))
        assertEquals(DirectUsbBlockReason.NON_USB_OUTPUT, resolve(selected = AudioRouting.Kind.BLUETOOTH))
        assertEquals(DirectUsbBlockReason.USB_HOST_UNAVAILABLE, resolve(hasDirect = false, hasAndroidUsb = true))
        assertEquals(DirectUsbBlockReason.PERMISSION_NEEDED, resolve(permitted = false))
        assertEquals(DirectUsbBlockReason.VOLUME_APPROVAL_NEEDED, resolve(volumeApprovalNeeded = true))
        assertEquals(
            DirectUsbBlockReason.WIRED_STANDARD_SELECTED,
            resolve(
                effective = BitPerfectMode.OFF,
                newest = AudioRouting.Kind.WIRED,
                hasDirect = false,
                hasAndroidUsb = false,
                hasWired = true,
                wiredDriver = WiredHiResDriver.STANDARD_AUDIO_TRACK,
            ),
        )
        assertEquals(DirectUsbBlockReason.MULTICHANNEL, resolve(channels = 6))
        assertEquals(DirectUsbBlockReason.TEMPORARY_HOLD, resolve(hold = true))
        assertEquals(DirectUsbBlockReason.UNSUPPORTED_FORMAT, resolve(skips = listOf(SkipReason.UNSUPPORTED)))
        // Wired/built-in jack with no USB DAC attached must never show a "Direct USB waiting" banner.
        assertNull(
            resolve(
                effective = BitPerfectMode.DAP_EXCLUSIVE,
                newest = AudioRouting.Kind.WIRED,
                hasDirect = false,
                hasAndroidUsb = false,
                hasWired = true,
                skips = listOf(SkipReason.UNSUPPORTED),
            ),
        )
        // Active remote speaker (Cast / Wear OS Watch Speaker) suppresses Direct USB waiting banners.
        assertNull(
            BitPerfectOutput.resolveBlockReason(
                configuredMode = BitPerfectMode.USB_DIRECT,
                dolbyAtmos = false,
                effectiveMode = BitPerfectMode.OFF,
                statusActive = false,
                activeDriver = null,
                nativeAvailable = true,
                isCarProjection = false,
                selectedOutputKind = null,
                newestOutputKind = AudioRouting.Kind.USB,
                hasUsbDirectDevice = true,
                hasAndroidUsbDevice = true,
                hasWiredHiResDevice = false,
                wiredHiResDriver = WiredHiResDriver.AUTO,
                directPermitted = false,
                volumeApprovalNeeded = false,
                systemOutputHold = false,
                lastChannels = 2,
                lastPlanSkips = listOf(SkipReason.PERMISSION_NEEDED),
                remoteSpeakerActive = true,
            ),
        )
    }

    @Test
    fun usbIdsFormatAsFourDigitLowercaseHex() {
        assertEquals("0001", UsbdacTelemetry.hex4(1))
        assertEquals("152a", UsbdacTelemetry.hex4(0x152a))
        assertEquals("8750", UsbdacTelemetry.hex4(0x8750))
    }
    @Test
    fun theLadderListsEveryStepWithItsReason() {
        val plan = RoutePlan(
            BitPerfectMode.USB_DIRECT,
            listOf(
                RouteStep.Skip(RouteSkip(BitPerfectDriver.USB_DIRECT, SkipReason.PERMISSION_NEEDED)),
                RouteStep.Skip(RouteSkip(BitPerfectDriver.DIRECT_PCM, SkipReason.UNSUPPORTED, bits = 24)),
                RouteStep.Try(RouteCandidate(BitPerfectDriver.DIRECT_PCM, "android:7", 44_100, 2, 32, false)),
                RouteStep.Try(RouteCandidate(BitPerfectDriver.USB_DIRECT, "usb", 44_100, 2, 16, true)),
            ),
        )
        assertEquals(
            listOf("USB_DIRECT:PERMISSION_NEEDED", "DIRECT_PCM:UNSUPPORTED@24b", "DIRECT_PCM@44100/32", "USB_DIRECT@44100/16c"),
            OutputDiagnostics.ladder(plan),
        )
    }

    @Test
    fun normalOutputWithADacAttachedSaysWhyInFixedCodesAndIsWrittenOncePerCause() {
        OutputDiagnostics.resetForTest()
        com.music.bitchord.data.AppDiagnostics.resetUsbForTest()
        val line = OutputDiagnostics.normalWithDacLine(
            reason = "no output of the plan can open", configured = "USB_ANDROID", effective = "OFF",
            picked = "PHONE", newest = "USB", sdk = 34, androidListed = false, directPermission = null,
            ladder = listOf("ANDROID_MIXER:UNSUPPORTED", "DIRECT_PCM:FAILED@24b"),
        )
        assertEquals(
            "normal output with a DAC attached: reason=no output of the plan can open, configured=USB_ANDROID, " +
                "effective=OFF, picked=PHONE, newest=USB, sdk=34, androidUsbListed=no, directPermission=unknown, " +
                "ladder=ANDROID_MIXER:UNSUPPORTED;DIRECT_PCM:FAILED@24b",
            line,
        )
        OutputDiagnostics.recordOnce(line)
        OutputDiagnostics.recordOnce(line)
        assertEquals(1, com.music.bitchord.data.AppDiagnostics.usbSection().lines().count { it.contains("normal output with a DAC attached") })
    }

    @Test
    fun theLineSaysWhatAndroidAnsweredForTheAndroidSteps() {
        val detail = OutputDiagnostics.androidSkipDetail(
            mixerStatus = "bitperfect 0 of 3", mixerHasFormat = false,
            directProbe = linkedMapOf(16 to false, 24 to false, 32 to true), activeRoute = "PHONE",
        )
        assertEquals("mixer bitperfect 0 of 3|mixerFormat no|probe 16=no 24=no 32=yes|route PHONE", detail)
        val line = OutputDiagnostics.normalWithDacLine(
            reason = "no output of the plan can open", configured = "USB_ANDROID", effective = "USB_ANDROID",
            picked = "none", newest = "USB", sdk = 37, androidListed = true, directPermission = false,
            ladder = listOf("ANDROID_MIXER:UNSUPPORTED", "DIRECT_PCM:UNSUPPORTED"), android = detail,
        )
        assertTrue(line.endsWith(", android=$detail"))
    }

    @Test
    fun theAndroidDetailSaysUnknownWhereAndroidWasNotAsked() {
        assertEquals(
            "mixer unavailable (api)|mixerFormat unknown|probe none|route USB",
            OutputDiagnostics.androidSkipDetail("unavailable (api)", null, emptyMap(), "USB"),
        )
    }

    @Test
    fun feedbackTraceRetainsLatestNonEmptyJsonAcrossDisconnectsAndAppearsInUsbSection() {
        com.music.bitchord.data.AppDiagnostics.resetUsbForTest()
        assertEquals(null, com.music.bitchord.data.AppDiagnostics.currentUsbFeedbackTrace())
        com.music.bitchord.data.AppDiagnostics.retainUsbFeedbackTrace("{\"rate\":96000}")
        assertEquals("{\"rate\":96000}", com.music.bitchord.data.AppDiagnostics.currentUsbFeedbackTrace())
        // Null/blank after disconnect must not wipe a previously captured trace.
        com.music.bitchord.data.AppDiagnostics.retainUsbFeedbackTrace(null)
        com.music.bitchord.data.AppDiagnostics.retainUsbFeedbackTrace("   ")
        assertEquals("{\"rate\":96000}", com.music.bitchord.data.AppDiagnostics.currentUsbFeedbackTrace())
        val section = com.music.bitchord.data.AppDiagnostics.usbSection(includePrevious = true)
        assertTrue(section.contains("USB feedback trace (JSON)"))
        assertTrue(section.contains("{\"rate\":96000}"))
        // Crash section (includePrevious = false) omits the verbose feedback JSON.
        assertFalse(com.music.bitchord.data.AppDiagnostics.usbSection(includePrevious = false).contains("USB feedback trace (JSON)"))
        com.music.bitchord.data.AppDiagnostics.resetUsbForTest()
    }

    @Test
    fun failureFeedbackTraceSurvivesLaterHealthySessionTrace() {
        com.music.bitchord.data.AppDiagnostics.resetUsbForTest()
        com.music.bitchord.data.AppDiagnostics.retainUsbFeedbackTrace("{\"fault\":\"lost\"}", isFailure = true)
        com.music.bitchord.data.AppDiagnostics.retainUsbFeedbackTrace("{\"rate\":48000}", isFailure = false)
        val section = com.music.bitchord.data.AppDiagnostics.usbSection(includePrevious = true)
        assertTrue(section.contains("USB feedback trace (last failure)"))
        assertTrue(section.contains("{\"fault\":\"lost\"}"))
        assertTrue(section.contains("USB feedback trace (JSON)"))
        assertTrue(section.contains("{\"rate\":48000}"))
        com.music.bitchord.data.AppDiagnostics.resetUsbForTest()
    }

    @Test
    fun openFailureDimensionsUseCandidateDepthForDirectPcmAndSourceForOtherDrivers() {
        val source = com.music.bitchord.playback.audio.bitperfect.route.StreamFormat(176_400, 2, 24)
        val direct32 = RouteCandidate(BitPerfectDriver.DIRECT_PCM, "usb:1", 176_400, 2, 32, convert = false)
        val direct24 = RouteCandidate(BitPerfectDriver.DIRECT_PCM, "usb:1", 176_400, 2, 24, convert = false)
        val usbDirect = RouteCandidate(BitPerfectDriver.USB_DIRECT, "usb:1", 176_400, 2, 32, convert = false)
        assertEquals(176_400 to 32, BitPerfectOutput.openFailureDimensions(direct32, source))
        assertEquals(176_400 to 24, BitPerfectOutput.openFailureDimensions(direct24, source))
        assertEquals(176_400 to 24, BitPerfectOutput.openFailureDimensions(usbDirect, source))
    }
}
