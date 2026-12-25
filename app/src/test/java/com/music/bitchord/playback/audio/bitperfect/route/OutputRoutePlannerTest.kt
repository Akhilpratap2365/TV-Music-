package com.music.bitchord.playback.audio.bitperfect.route

import android.media.AudioDeviceInfo
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import com.music.bitchord.data.settings.BitPerfectMode
import com.music.bitchord.data.settings.BuiltInDacMode
import com.music.bitchord.data.settings.OutputPcmMode
import com.music.bitchord.data.settings.WiredHiResDriver
import com.music.bitchord.playback.AudioRouting
import com.music.bitchord.playback.output.BluetoothLossGuard
import com.music.bitchord.playback.audio.AudioPathPlanner
import com.music.bitchord.playback.audio.bitperfect.BitPerfectDriver
import com.music.bitchord.playback.audio.bitperfect.BitPerfectDriver.AAUDIO_EXCLUSIVE
import com.music.bitchord.playback.audio.bitperfect.BitPerfectDriver.ANDROID_MIXER
import com.music.bitchord.playback.audio.bitperfect.BitPerfectDriver.DIRECT_PCM
import com.music.bitchord.playback.audio.bitperfect.BitPerfectDriver.USB_DIRECT
import com.music.bitchord.playback.audio.bitperfect.BitPerfectOutput
import com.music.bitchord.playback.audio.bitperfect.DirectAudioTrackTransport
import com.music.bitchord.playback.audio.bitperfect.DirectRouting
import com.music.bitchord.playback.audio.bitperfect.FailureKind
import com.music.bitchord.playback.audio.bitperfect.UsbVolumeMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The routing matrix of `docs/BITPERFECT-ROUTING.md`. */
class OutputRoutePlannerTest {
    private val usbDirect = UsbDirectSnapshot("/dev/usb", true, true, UsbVolumeMode.HARDWARE)
    private val androidUsb = AndroidUsbSnapshot(
        "android:7", mixerExact = true, mixerConverted = true, directDepths = mapOf(96_000 to setOf(32, 24)),
    )
    private val wired = WiredSnapshot(
        "wired:jack", aaudioExclusive = null, directDepths = mapOf(96_000 to setOf(32, 16, 24)),
    )

    private fun inputs(
        mode: BitPerfectMode = BitPerfectMode.USB_DIRECT,
        sdk: Int = 34,
        usb: UsbDirectSnapshot? = null,
        android: AndroidUsbSnapshot? = null,
        jack: WiredSnapshot? = null,
        driver: WiredHiResDriver = WiredHiResDriver.AUTO,
        convert: Boolean = false,
        bluetooth: Boolean = false,
        selected: AudioRouting.Kind? = null,
        newest: AudioRouting.Kind? = null,
        bits: Int = 24,
    ) = RoutingInputs(
        SettingsSnapshot(mode, driver, convert),
        DeviceSnapshot(sdk, selected, bluetooth, usb, android, jack, newest),
        StreamFormat(96_000, 2, bits),
    )

    private fun route(inputs: RoutingInputs) =
        OutputRoutePlanner.plan(inputs).candidates.map { it.driver to it.bits }

    @Test fun directUsbWithPermissionFallsBackThroughMixerThenDirectPcm() {
        assertEquals(
            listOf(USB_DIRECT to 24, ANDROID_MIXER to 24, DIRECT_PCM to 24, DIRECT_PCM to 32),
            route(inputs(usb = usbDirect, android = androidUsb)),
        )
    }

    @Test fun usbWithoutPermissionStillReachesDirectPcmOnTheDac() {
        val plan = OutputRoutePlanner.plan(
            inputs(sdk = 33, usb = UsbDirectSnapshot("/dev/usb", permitted = false), android = androidUsb),
        )
        assertEquals(listOf(DIRECT_PCM to 24, DIRECT_PCM to 32), plan.candidates.map { it.driver to it.bits })
        assertEquals(RouteSkip(USB_DIRECT, SkipReason.PERMISSION_NEEDED), plan.skipped.first())
    }

    @Test fun unapprovedFixedVolumeSkipsDirectUsbOnly() {
        val plan = OutputRoutePlanner.plan(
            inputs(usb = usbDirect.copy(volumeMode = null), android = androidUsb),
        )
        assertEquals(ANDROID_MIXER, plan.candidates.first().driver)
        assertEquals(SkipReason.VOLUME_APPROVAL_NEEDED, plan.skipped.first().reason)
    }

    @Test fun androidUsbNeverClaimsTheDacItselfAndNeverResamplesOnDirectPcm() {
        val plan = OutputRoutePlanner.plan(
            inputs(BitPerfectMode.USB_ANDROID, usb = usbDirect, android = androidUsb, convert = true),
        )
        assertEquals(listOf(ANDROID_MIXER, DIRECT_PCM, DIRECT_PCM), plan.candidates.map { it.driver })
        assertTrue(plan.candidates.filter { it.driver == DIRECT_PCM }.none { it.convert })
    }

    @Test fun everyExactOutputComesBeforeAnyConvertingOne() {
        val onlyConverting = UsbDirectSnapshot(
            "/dev/usb", permitted = true, convertedSupported = true, convertedVolumeMode = UsbVolumeMode.HARDWARE,
        )
        assertEquals(
            listOf(ANDROID_MIXER to false, DIRECT_PCM to false, DIRECT_PCM to false, USB_DIRECT to true),
            OutputRoutePlanner.plan(inputs(usb = onlyConverting, android = androidUsb, convert = true))
                .candidates.map { it.driver to it.convert },
        )
        assertEquals(
            listOf(DIRECT_PCM to false, DIRECT_PCM to false, ANDROID_MIXER to true),
            OutputRoutePlanner.plan(
                inputs(BitPerfectMode.USB_ANDROID, android = androidUsb.copy(mixerExact = false), convert = true),
            ).candidates.map { it.driver to it.convert },
        )
        val jack = wired.copy(directDepths = linkedMapOf(96_000 to setOf(16, 24), 48_000 to setOf(24)))
        assertEquals(
            listOf(
                Triple(AAUDIO_EXCLUSIVE, 96_000 to 24, false),
                Triple(DIRECT_PCM, 96_000 to 24, false),
                Triple(AAUDIO_EXCLUSIVE, 96_000 to 24, true),
                Triple(DIRECT_PCM, 96_000 to 16, true),
                Triple(DIRECT_PCM, 48_000 to 24, true),
            ),
            OutputRoutePlanner.plan(inputs(jack = jack, convert = true))
                .candidates.map { Triple(it.driver, it.sampleRate to it.bits, it.convert) },
        )
    }

    @Test fun nothingConvertsWithTheSettingOff() {
        val usb = usbDirect.copy(
            formatSupported = false, convertedSupported = true, convertedVolumeMode = UsbVolumeMode.HARDWARE,
        )
        val jack = wired.copy(directDepths = mapOf(96_000 to setOf(16), 48_000 to setOf(24)))
        for (mode in listOf(BitPerfectMode.USB_DIRECT, BitPerfectMode.USB_ANDROID)) {
            val plan = OutputRoutePlanner.plan(
                inputs(mode, usb = usb, android = androidUsb.copy(mixerExact = false)),
            )
            assertTrue(plan.candidates.none { it.convert })
        }
        assertEquals(
            listOf(AAUDIO_EXCLUSIVE),
            OutputRoutePlanner.plan(inputs(jack = jack)).candidates.map { it.driver },
        )
    }

    @Test fun convertingDirectUsbStillAsksForVolumeApproval() {
        val plan = OutputRoutePlanner.plan(
            inputs(usb = UsbDirectSnapshot("/dev/usb", permitted = true, convertedSupported = true), convert = true),
        )
        assertTrue(plan.candidates.isEmpty())
        assertEquals(SkipReason.VOLUME_APPROVAL_NEEDED, plan.skipped.last().reason)
    }

    @Test fun mixerFallbackFromDirectUsbNeverResamples() {
        val convertOnly = androidUsb.copy(mixerExact = false, directDepths = emptyMap())
        assertEquals(
            listOf(USB_DIRECT to 24),
            route(inputs(usb = usbDirect, android = convertOnly, convert = true)),
        )
    }

    @Test fun androidUsbModeBelowAndroid14UsesTheUsbDirectRow() {
        assertEquals(
            USB_DIRECT,
            route(inputs(BitPerfectMode.USB_ANDROID, sdk = 33, usb = usbDirect)).single().first,
        )
    }

    @Test fun wiredJackTriesExclusiveThenSourceDepthBeforeWider() {
        for (sdk in listOf(29, 33, 34)) {
            assertEquals(
                listOf(AAUDIO_EXCLUSIVE to 24, DIRECT_PCM to 24, DIRECT_PCM to 32),
                route(inputs(sdk = sdk, jack = wired)),
            )
        }
    }

    @Test fun probedLackOfExclusiveModeIsSkippedWithItsReason() {
        val plan = OutputRoutePlanner.plan(inputs(jack = wired.copy(aaudioExclusive = false)))
        assertEquals(listOf(24, 32), plan.candidates.map { it.bits })
        assertEquals(RouteSkip(AAUDIO_EXCLUSIVE, SkipReason.UNSUPPORTED), plan.skipped.single())
    }

    @Test fun blockedDepthIsSkippedAndTheNextOneOffered() {
        val plan = OutputRoutePlanner.plan(inputs(jack = wired.copy(aaudioExclusive = false))) {
            if (it.bits == 24) SkipReason.STALLED else null
        }
        assertEquals(listOf(32), plan.candidates.map { it.bits })
        assertEquals(RouteSkip(DIRECT_PCM, SkipReason.STALLED, 24), plan.skipped.last())
    }

    @Test fun standardDriverOffBluetoothSpeakerAndModeOffStayOnNormalOutput() {
        val cases = listOf(
            inputs(jack = wired, driver = WiredHiResDriver.STANDARD_AUDIO_TRACK),
            inputs(BitPerfectMode.OFF, usb = usbDirect, android = androidUsb, jack = wired),
            inputs(jack = wired, bluetooth = true),
            inputs(usb = usbDirect, bluetooth = true, newest = AudioRouting.Kind.BLUETOOTH),
            inputs(usb = usbDirect, jack = wired, selected = AudioRouting.Kind.BLUETOOTH),
            inputs(usb = usbDirect, jack = wired, selected = AudioRouting.Kind.PHONE),
            inputs(),
        )
        for (case in cases) assertTrue("$case", OutputRoutePlanner.plan(case).steps.isEmpty())
    }

    @Test fun selectedOutputElseUsbPicksTheDevice() {
        assertEquals(
            AAUDIO_EXCLUSIVE,
            route(inputs(usb = usbDirect, jack = wired, selected = AudioRouting.Kind.WIRED)).first().first,
        )
        assertEquals(USB_DIRECT, route(inputs(usb = usbDirect, jack = wired, bluetooth = true)).first().first)
    }

    @Test fun android8OffersOnlyTheDriversItHas() {
        assertEquals(listOf(AAUDIO_EXCLUSIVE), route(inputs(sdk = 27, jack = wired)).map { it.first })
        assertTrue(route(inputs(sdk = 26, jack = wired)).isEmpty())
    }

    @Test fun depthLadderClimbsFromTheSourceAndNarrowsOnlyWhenConverting() {
        val all = setOf(16, 24, 32)
        assertEquals(listOf(16, 24, 32), OutputRoutePlanner.directDepthLadder(16, all, convert = false))
        assertEquals(listOf(24, 32), OutputRoutePlanner.directDepthLadder(24, all, convert = false))
        assertEquals(listOf(32), OutputRoutePlanner.directDepthLadder(32, all, convert = false))
        assertEquals(listOf(32, 24, 16), OutputRoutePlanner.directDepthLadder(32, all, convert = true))
        assertEquals(listOf(24, 32, 16), OutputRoutePlanner.directDepthLadder(24, all, convert = true))
        assertEquals(emptyList<Int>(), OutputRoutePlanner.directDepthLadder(24, setOf(16), convert = false))
        assertEquals(listOf(32, 24), OutputRoutePlanner.directDepthLadder(24, all, false, preferred = listOf(32)))
        // The output's own containers first.
        assertEquals(listOf(32, 16, 24), OutputRoutePlanner.directDepthLadder(16, all, false, native = setOf(32)))
        assertEquals(listOf(32, 24), OutputRoutePlanner.directDepthLadder(24, all, false, native = setOf(32)))
        assertEquals(listOf(16, 32, 24), OutputRoutePlanner.directDepthLadder(16, all, false, native = setOf(16, 32)))
        assertEquals(listOf(32, 24), OutputRoutePlanner.directDepthLadder(24, all, false, native = setOf(16, 32)))
        assertEquals(listOf(24, 32), OutputRoutePlanner.directDepthLadder(24, all, false, native = setOf(16, 24, 32)))
        assertEquals(listOf(24, 32), OutputRoutePlanner.directDepthLadder(24, all, false, native = emptySet()))
        // A named device profile still wins.
        assertEquals(listOf(24, 32), OutputRoutePlanner.directDepthLadder(24, all, false, preferred = listOf(24), native = setOf(32)))
    }

    @Test fun convertingDirectPcmWalksTheRankedRates() {
        val jack = wired.copy(
            aaudioExclusive = false,
            directDepths = linkedMapOf(96_000 to emptySet(), 48_000 to setOf(16)),
        )
        val converted = OutputRoutePlanner.plan(inputs(jack = jack, convert = true)).candidates.single()
        assertEquals(48_000 to 16, converted.sampleRate to converted.bits)
        assertTrue(OutputRoutePlanner.plan(inputs(jack = jack)).candidates.isEmpty())
    }

    @Test fun volumePolicyRequiresAnApprovedWayToControlOrBypassVolume() {
        assertEquals(UsbVolumeMode.HARDWARE, OutputRoutePlanner.volumeMode(true, true, true))
        assertEquals(UsbVolumeMode.SOFTWARE, OutputRoutePlanner.volumeMode(false, true, true))
        assertEquals(UsbVolumeMode.FIXED, OutputRoutePlanner.volumeMode(false, false, true))
        assertNull(OutputRoutePlanner.volumeMode(false, false, false))
    }

    @Test fun channelCountsBeyondStereoHaveNoRoute() {
        val surround = inputs(jack = wired).let { it.copy(format = it.format.copy(channels = 6)) }
        assertTrue(OutputRoutePlanner.plan(surround).steps.isEmpty())
    }

    @Test fun onlyAStereoPlanMovesTheReadyIndicator() {
        val none = OutputRoutePlanner.plan(inputs(jack = wired)) { SkipReason.STALLED }
        val some = OutputRoutePlanner.plan(inputs(jack = wired))
        assertTrue(OutputRoutePlanner.exhausted(none, 2, previous = false))
        assertFalse(OutputRoutePlanner.exhausted(some, 2, previous = true))
        val surround = inputs(jack = wired).let { it.copy(format = it.format.copy(channels = 6)) }
        assertFalse(OutputRoutePlanner.exhausted(OutputRoutePlanner.plan(surround), 6, previous = false))
        assertFalse(OutputRoutePlanner.exhausted(OutputRoutePlanner.plan(inputs(BitPerfectMode.OFF)), 2, true))
    }

    @Test fun directPcmSteeringDependsOnACompetingUsbDac() {
        assertEquals(DirectRouting.USB, DirectRouting.of(wired = false, usbAttached = true))
        assertEquals(DirectRouting.PINNED, DirectRouting.of(wired = false, usbAttached = true, competing = true))
        assertEquals(DirectRouting.REQUESTED, DirectRouting.of(wired = true, usbAttached = true))
        assertEquals(DirectRouting.SYSTEM, DirectRouting.of(wired = true, usbAttached = false))
        assertTrue(DirectRouting.REQUESTED.requiresReportedRoute)
        assertFalse(DirectRouting.SYSTEM.requiresReportedRoute)
    }

    @Test fun directPcmWiredDriverSkipsAAudioExclusiveForQuadDacsAndFiioDaps() {
        val plan = OutputRoutePlanner.plan(
            inputs(
                sdk = 29,
                jack = wired.copy(aaudioExclusive = true, directDepths = linkedMapOf(96_000 to setOf(16, 24))),
                driver = WiredHiResDriver.DIRECT_PCM,
            ),
        )
        assertEquals(listOf(DIRECT_PCM to 24), plan.candidates.map { it.driver to it.bits })
        assertTrue(plan.candidates.none { it.driver == AAUDIO_EXCLUSIVE })
    }

    @Test fun rawDsdPlansOnlyDirectUsbExactNeverAndroidMixerOrDirectPcm() {
        val rawDsdInputs = inputs(
            mode = BitPerfectMode.USB_DIRECT,
            usb = usbDirect,
            android = androidUsb.copy(
                mixerExact = true,
                directDepths = linkedMapOf(352_800 to setOf(16, 24)),
            ),
            convert = true,
        ).let {
            it.copy(
                format = StreamFormat(
                    sampleRate = 352_800,
                    channels = 2,
                    sourceBits = 1,
                    dsdBitRate = 2_822_400,
                ),
            )
        }
        val plan = OutputRoutePlanner.plan(rawDsdInputs)
        assertEquals(1, plan.candidates.size)
        assertEquals(USB_DIRECT, plan.candidates.single().driver)
        assertFalse(plan.candidates.single().convert)
    }

    @Test fun lgQuadDacAndDapAutoProfilesPreferDirectPcmWithAaudioFallback() {
        val lg = DeviceProfiles.forWiredJack("Headset", manufacturer = "LGE", model = "LM-V600")
        assertTrue(lg.preferDirectPcm)
        assertFalse(lg.allowFloatDirectPcm)
        assertEquals(listOf(24, 32, 16), lg.depthOrder)

        val v50 = DeviceProfiles.forWiredJack("Headset", manufacturer = "LGE", model = "LM-V500N")
        assertTrue(v50.preferDirectPcm)
        assertFalse(v50.allowFloatDirectPcm)

        val v30 = DeviceProfiles.forWiredJack("Headset", manufacturer = "lge", model = "LG-H930")
        assertTrue(v30.preferDirectPcm)
        assertFalse(v30.allowFloatDirectPcm)

        val fiio = DeviceProfiles.forWiredJack("Headset", manufacturer = "FiiO", model = "M11 Plus")
        assertTrue(fiio.preferDirectPcm)
        assertTrue(fiio.allowFloatDirectPcm)
        assertNull(fiio.depthOrder)

        val walkman = DeviceProfiles.forWiredJack("Headset", manufacturer = "Sony", model = "NW-A306")
        assertTrue(walkman.preferDirectPcm)
        assertTrue(walkman.allowFloatDirectPcm)

        val standardPhone = DeviceProfiles.forWiredJack("Headset", manufacturer = "Google", model = "Pixel 9")
        assertFalse(standardPhone.preferDirectPcm)
        assertTrue(standardPhone.allowFloatDirectPcm)

        val nonQuadLg = DeviceProfiles.forWiredJack("Headset", manufacturer = "LGE", model = "LM-K410")
        assertFalse(nonQuadLg.preferDirectPcm)

        val velvet = DeviceProfiles.forWiredJack("Headset", manufacturer = "LGE", model = "LM-G900")
        assertFalse(velvet.preferDirectPcm)

        val wing = DeviceProfiles.forWiredJack("Headset", manufacturer = "LGE", model = "LM-F100")
        assertFalse(wing.preferDirectPcm)

        val externalUsb = DeviceProfiles.forUsbOutput("iBasso DC04U")
        assertFalse(externalUsb.preferDirectPcm)
        assertTrue(externalUsb.allowFloatDirectPcm)

        // LG Quad DAC in AUTO mode tries 24/32/16-bit Direct PCM before AAudio Exclusive on API 31+.
        val lgJack = wired.copy(
            aaudioExclusive = true,
            directDepths = linkedMapOf(44_100 to setOf(16, 24, 32)),
            profile = lg,
        )
        val lgInputs = inputs(sdk = 31, jack = lgJack, driver = WiredHiResDriver.AUTO, bits = 16).let {
            it.copy(format = it.format.copy(sampleRate = 44_100))
        }
        assertEquals(
            listOf(DIRECT_PCM to 24, DIRECT_PCM to 32, DIRECT_PCM to 16, AAUDIO_EXCLUSIVE to 16),
            route(lgInputs),
        )

        // LG Quad DAC on Android 10 (API 29) only exposes 16-bit Direct PCM (no PCM_FLOAT):
        // a 24-bit 96 kHz track skips Direct PCM and falls back cleanly without fake Direct PCM.
        val lgApi29Jack = wired.copy(
            aaudioExclusive = false,
            directDepths = linkedMapOf(96_000 to setOf(16)),
            profile = v50,
        )
        assertEquals(
            emptyList<Pair<BitPerfectDriver, Int>>(),
            route(inputs(sdk = 29, jack = lgApi29Jack, driver = WiredHiResDriver.AUTO, bits = 24)),
        )
        assertEquals(
            listOf(DIRECT_PCM to 16),
            route(inputs(sdk = 29, jack = lgApi29Jack, driver = WiredHiResDriver.AUTO, bits = 16)),
        )
    }

    @Test fun directPcmEncodingsAndDepthsRespectAllowFloatAndSdk() {
        assertEquals(listOf(16, 24), DirectAudioTrackTransport.candidateDepths(sdkInt = 29, allowFloat = true))
        assertEquals(listOf(16), DirectAudioTrackTransport.candidateDepths(sdkInt = 29, allowFloat = false))
        assertEquals(listOf(16, 24, 32), DirectAudioTrackTransport.candidateDepths(sdkInt = 31, allowFloat = false))

        assertEquals(
            listOf(AudioFormat.ENCODING_PCM_FLOAT),
            DirectAudioTrackTransport.candidateEncodingsForBits(24, sdkInt = 29, allowFloat = true),
        )
        assertEquals(
            emptyList<Int>(),
            DirectAudioTrackTransport.candidateEncodingsForBits(24, sdkInt = 29, allowFloat = false),
        )
        assertEquals(
            listOf(AudioFormat.ENCODING_PCM_FLOAT),
            DirectAudioTrackTransport.candidateEncodingsForBits(24, sdkInt = 30, allowFloat = true),
        )
        assertEquals(
            emptyList<Int>(),
            DirectAudioTrackTransport.candidateEncodingsForBits(24, sdkInt = 30, allowFloat = false),
        )
        assertEquals(
            listOf(AudioFormat.ENCODING_PCM_24BIT_PACKED, AudioFormat.ENCODING_PCM_FLOAT),
            DirectAudioTrackTransport.candidateEncodingsForBits(24, sdkInt = 31, allowFloat = true),
        )
        assertEquals(
            listOf(AudioFormat.ENCODING_PCM_24BIT_PACKED),
            DirectAudioTrackTransport.candidateEncodingsForBits(24, sdkInt = 31, allowFloat = false),
        )
        assertEquals(
            listOf(AudioFormat.ENCODING_PCM_24BIT_PACKED, AudioFormat.ENCODING_PCM_FLOAT),
            DirectAudioTrackTransport.candidateEncodingsForBits(24, sdkInt = 34, allowFloat = true),
        )
        assertEquals(
            emptyList<Int>(),
            DirectAudioTrackTransport.candidateEncodingsForBits(32, sdkInt = 30, allowFloat = true),
        )
        assertEquals(
            listOf(AudioFormat.ENCODING_PCM_32BIT),
            DirectAudioTrackTransport.candidateEncodingsForBits(32, sdkInt = 31, allowFloat = false),
        )
    }

    @Test fun directPcmDetectsSilentMixerPerformanceModeDowngrade() {
        assertFalse(DirectAudioTrackTransport.isMixerDowngraded(AudioTrack.PERFORMANCE_MODE_NONE))
        assertTrue(DirectAudioTrackTransport.isMixerDowngraded(AudioTrack.PERFORMANCE_MODE_POWER_SAVING))
        assertTrue(DirectAudioTrackTransport.isMixerDowngraded(AudioTrack.PERFORMANCE_MODE_LOW_LATENCY))
    }

    @Test fun directPcmBufferStaysBelowDeepBufferThresholdWhenMinimumAllows() {
        val rate = 96_000
        val frameBytes = 6 // 24-bit packed stereo
        val deepBufferThreshold = (rate * 100 / 1_000) * frameBytes // 100 ms = 57,600 B

        // Typical HAL min (~20 ms): targets 90 ms, strictly below 100 ms and frame-aligned.
        val typical = DirectAudioTrackTransport.directBufferBytes(rate, frameBytes, minimumBytes = 11_520)
        assertEquals(0, typical % frameBytes)
        assertEquals((rate * 90 / 1_000) * frameBytes, typical)
        assertTrue(typical < deepBufferThreshold)

        // Larger HAL min (~60 ms) where 2x would exceed 100 ms: caps below 100 ms while >= min.
        val largerMin = 34_560
        val capped = DirectAudioTrackTransport.directBufferBytes(rate, frameBytes, minimumBytes = largerMin)
        assertEquals(0, capped % frameBytes)
        assertTrue(capped >= largerMin)
        assertTrue(capped < deepBufferThreshold)

        // HAL min already >= 100 ms (120 ms, e.g. HiBy R4 200-284 ms): double-buffers (>= 2x min / 500 ms).
        val hugeMin = 69_120
        val preserved = DirectAudioTrackTransport.directBufferBytes(rate, frameBytes, minimumBytes = hugeMin)
        assertEquals(0, preserved % frameBytes)
        assertTrue(preserved >= hugeMin * 2)
        assertTrue(preserved >= (rate * 500 / 1_000) * frameBytes)

        // Unaligned HAL min just below 100 ms rounds up cleanly while respecting >= min.
        val unalignedMin = 57_595
        val unaligned = DirectAudioTrackTransport.directBufferBytes(rate, frameBytes, minimumBytes = unalignedMin)
        assertEquals(0, unaligned % frameBytes)
        assertTrue(unaligned >= unalignedMin)
    }

    @Test fun directPcmResolveOpenEncodingOnlyFallsBackWhenCachedWiredRequested() {
        // Without allowCachedFallback, a negative live query rejects instead of blindly opening.
        assertNull(
            DirectAudioTrackTransport.resolveOpenEncoding(
                bits = 24,
                sdkInt = 31,
                allowFloat = false,
                allowCachedFallback = false,
                resolveLive = { null },
                buildFormat = { "fmt:$it" },
            ),
        )

        // With allowCachedFallback (wired REQUESTED while USB is active), uses first allowed encoding.
        assertEquals(
            AudioFormat.ENCODING_PCM_24BIT_PACKED to "fmt:${AudioFormat.ENCODING_PCM_24BIT_PACKED}",
            DirectAudioTrackTransport.resolveOpenEncoding(
                bits = 24,
                sdkInt = 31,
                allowFloat = false,
                allowCachedFallback = true,
                resolveLive = { null },
                buildFormat = { "fmt:$it" },
            ),
        )

        // Even with allowCachedFallback, allowFloat = false on SDK 29 still refuses 24-bit Float.
        assertNull(
            DirectAudioTrackTransport.resolveOpenEncoding(
                bits = 24,
                sdkInt = 29,
                allowFloat = false,
                allowCachedFallback = true,
                resolveLive = { null },
                buildFormat = { "fmt:$it" },
            ),
        )

        // Live approval always wins over cached fallback.
        assertEquals(
            AudioFormat.ENCODING_PCM_FLOAT to "live",
            DirectAudioTrackTransport.resolveOpenEncoding(
                bits = 24,
                sdkInt = 31,
                allowFloat = true,
                allowCachedFallback = true,
                resolveLive = { AudioFormat.ENCODING_PCM_FLOAT to "live" },
                buildFormat = { "fmt:$it" },
            ),
        )

        // Cached wired depth that fails a live query (e.g. Bluetooth active) must fail transiently (IO),
        // never permanently (FORMAT_REJECTED) in rechord_dac_memory.
        assertEquals(FailureKind.IO, DirectAudioTrackTransport.unresolvedFailureKind(cachedWiredDepth = true))
        assertEquals(FailureKind.FORMAT_REJECTED, DirectAudioTrackTransport.unresolvedFailureKind(cachedWiredDepth = false))

        // Mixer downgrade when setPreferredDevice was refused under REQUESTED must stay transient (IO),
        // and USB Direct PCM mixer downgrades during attach/handback must also stay transient (IO).
        assertEquals(FailureKind.FORMAT_REJECTED, DirectAudioTrackTransport.mixerDowngradeFailureKind(preferredAccepted = true))
        assertEquals(FailureKind.IO, DirectAudioTrackTransport.mixerDowngradeFailureKind(preferredAccepted = false))
        assertEquals(FailureKind.IO, DirectAudioTrackTransport.mixerDowngradeFailureKind(preferredAccepted = true, usb = true))
        assertEquals(FailureKind.IO, DirectAudioTrackTransport.mixerDowngradeFailureKind(preferredAccepted = false, usb = true))

        // USB Direct PCM and Direct USB failures stay in-process only; wired Direct PCM may still persist.
        val usbDirectPcm = RouteCandidate(DIRECT_PCM, "android:dac", 44_100, 2, 24, convert = false)
        val usbDirect = RouteCandidate(USB_DIRECT, "usb:dac", 44_100, 2, 24, convert = false)
        val wiredDirectPcm = RouteCandidate(DIRECT_PCM, "wired:dac", 44_100, 2, 24, convert = false)
        assertFalse(BitPerfectOutput.shouldPersistFailure(usbDirectPcm))
        assertFalse(BitPerfectOutput.shouldPersistFailure(usbDirect))
        assertTrue(BitPerfectOutput.shouldPersistFailure(wiredDirectPcm))
    }

    @Test fun wiredConvertedIsSuppressedOnStalledExactFormatButPreservedOnFormatRejected() {
        val dapJack = WiredSnapshot(
            attachment = "wired:hiby",
            aaudioExclusive = null,
            directDepths = mapOf(
                96_000 to setOf(24, 32, 16),
                192_000 to setOf(24, 32, 16),
            ),
            profile = DeviceProfiles.forWiredJack("HiBy", manufacturer = "HiBy", model = "R4"),
        )
        // Exact 96k/24 stalled: only exact 96k/32 and exact AAudio remain — zero converted upsampling/16-bit.
        val afterStall = OutputRoutePlanner.plan(
            inputs(mode = BitPerfectMode.USB_DIRECT, sdk = 31, jack = dapJack, convert = true),
        ) { c ->
            if (c.driver == DIRECT_PCM && c.sampleRate == 96_000 && c.bits == 24 && !c.convert) {
                SkipReason.STALLED
            } else {
                null
            }
        }
        assertTrue(afterStall.candidates.none { it.convert })
        assertTrue(afterStall.candidates.any { it.driver == DIRECT_PCM && it.sampleRate == 96_000 && it.bits == 32 && !it.convert })

        // Exact formats rejected (FORMAT_REJECTED): converted wired fallbacks remain offered.
        val afterRejected = OutputRoutePlanner.plan(
            inputs(mode = BitPerfectMode.USB_DIRECT, sdk = 31, jack = dapJack, convert = true),
        ) { c ->
            if (!c.convert && c.driver == DIRECT_PCM) SkipReason.UNSUPPORTED else null
        }
        assertTrue(afterRejected.candidates.any { it.driver == DIRECT_PCM && it.convert })
    }

    @Test fun usbDirectConvertedStaysPlannedWhenExactSupportIsUncertain() {
        val uncertain = usbDirect.copy(
            formatSupported = true,
            exactUncertain = true,
            convertedSupported = true,
            convertedVolumeMode = UsbVolumeMode.HARDWARE,
        )
        val plan = OutputRoutePlanner.plan(
            inputs(mode = BitPerfectMode.USB_DIRECT, sdk = 33, usb = uncertain, convert = true),
        )
        assertEquals(
            listOf(USB_DIRECT to false, USB_DIRECT to true),
            plan.candidates.map { it.driver to it.convert },
        )
    }

    @Test fun speakerlessDapPromotesBuiltInSinkWhilePreservingSpeakerDapAndPhoneSafety() {
        assertTrue(DeviceProfiles.isSpeakerlessDap(manufacturer = "FiiO", model = "M33 R2R"))
        assertTrue(DeviceProfiles.isSpeakerlessDap(manufacturer = "HiBy", model = "R4"))
        assertFalse(DeviceProfiles.isSpeakerlessDap(manufacturer = "HiBy", model = "M300"))
        assertFalse(DeviceProfiles.isSpeakerlessDap(manufacturer = "Samsung", model = "SM-S928B"))

        val speakerOnly = listOf(AudioDeviceInfo.TYPE_BUILTIN_SPEAKER)
        assertEquals(
            AudioRouting.Kind.WIRED,
            AudioRouting.kindOfType(AudioDeviceInfo.TYPE_BUILTIN_SPEAKER, speakerOnly, speakerlessDap = true),
        )
        assertEquals(
            AudioRouting.Kind.PHONE,
            AudioRouting.kindOfType(AudioDeviceInfo.TYPE_BUILTIN_SPEAKER, speakerOnly, speakerlessDap = false),
        )
        // Explicit wired sink present: built-in speaker is NOT promoted.
        val withHeadphones = listOf(AudioDeviceInfo.TYPE_BUILTIN_SPEAKER, AudioDeviceInfo.TYPE_WIRED_HEADPHONES)
        assertEquals(
            AudioRouting.Kind.PHONE,
            AudioRouting.kindOfType(AudioDeviceInfo.TYPE_BUILTIN_SPEAKER, withHeadphones, speakerlessDap = true),
        )
        // Car mode: never promote speaker/bus.
        assertEquals(
            AudioRouting.Kind.PHONE,
            AudioRouting.kindOfType(
                AudioDeviceInfo.TYPE_BUILTIN_SPEAKER,
                speakerOnly,
                speakerlessDap = true,
                isCarMode = true,
            ),
        )
        // Connecting Bluetooth/USB on a speakerless DAP still lists the built-in sink as WIRED,
        // so BluetoothLossGuard does not falsely pause playback on BT/USB arrival.
        val dapWithBluetooth = listOf(AudioDeviceInfo.TYPE_BUILTIN_SPEAKER, AudioDeviceInfo.TYPE_BLUETOOTH_A2DP)
        assertTrue(
            dapWithBluetooth.any {
                AudioRouting.kindOfType(it, dapWithBluetooth, speakerlessDap = true) == AudioRouting.Kind.WIRED
            },
        )
    }

    @Test fun floatOutputUnlocksForDedicatedDapAndHiddenUsbFallbackWithoutRegressingPhones() {
        // Dedicated DAP with empty encodings on wired/built-in DAC unlocks Float32 in AUTO.
        assertTrue(
            AudioPathPlanner.shouldEnableFloatOutput(
                requestedMode = OutputPcmMode.AUTO,
                routeKind = AudioRouting.Kind.WIRED,
                advertisedEncodings = intArrayOf(),
                directFloatSupported = false,
                directPcm24Or32Supported = false,
                bluetoothCodecBitDepth = null,
                isDedicatedDap = true,
            ),
        )
        // Regular phone with empty encodings on wired jack stays PCM16 in AUTO.
        assertFalse(
            AudioPathPlanner.shouldEnableFloatOutput(
                requestedMode = OutputPcmMode.AUTO,
                routeKind = AudioRouting.Kind.WIRED,
                advertisedEncodings = intArrayOf(),
                directFloatSupported = false,
                directPcm24Or32Supported = false,
                bluetoothCodecBitDepth = null,
                isDedicatedDap = false,
            ),
        )
        // Hidden USB fallback preserves Float32 in AUTO, respects explicit PCM16, and never enables on PHONE.
        assertTrue(
            AudioPathPlanner.shouldEnableFloatOutput(
                requestedMode = OutputPcmMode.AUTO,
                routeKind = AudioRouting.Kind.USB,
                advertisedEncodings = intArrayOf(),
                directFloatSupported = false,
                directPcm24Or32Supported = false,
                bluetoothCodecBitDepth = null,
                usbHiddenFallback = true,
            ),
        )
        assertFalse(
            AudioPathPlanner.shouldEnableFloatOutput(
                requestedMode = OutputPcmMode.PCM_16,
                routeKind = AudioRouting.Kind.USB,
                advertisedEncodings = intArrayOf(),
                directFloatSupported = false,
                directPcm24Or32Supported = false,
                bluetoothCodecBitDepth = null,
                usbHiddenFallback = true,
            ),
        )
        assertFalse(
            AudioPathPlanner.shouldEnableFloatOutput(
                requestedMode = OutputPcmMode.FLOAT_32,
                routeKind = AudioRouting.Kind.PHONE,
                advertisedEncodings = intArrayOf(AudioFormat.ENCODING_PCM_FLOAT),
                directFloatSupported = true,
                directPcm24Or32Supported = true,
                bluetoothCodecBitDepth = null,
                usbHiddenFallback = true,
            ),
        )
    }

    @Test fun builtInJackDetectionRespectsGuardrailsStandaloneBusAndManualOverrides() {
        val speakerOnly = listOf(AudioDeviceInfo.TYPE_BUILTIN_SPEAKER)
        val busOnly = listOf(AudioDeviceInfo.TYPE_BUS)
        val busAndSpeaker = listOf(AudioDeviceInfo.TYPE_BUILTIN_SPEAKER, AudioDeviceInfo.TYPE_BUS)
        val withWired = listOf(AudioDeviceInfo.TYPE_BUILTIN_SPEAKER, AudioDeviceInfo.TYPE_WIRED_HEADPHONES)

        // Automotive head unit: hard-blocked even under manual BUILT_IN_DAC override.
        assertFalse(
            DeviceProfiles.isBuiltInDapSink(
                type = AudioDeviceInfo.TYPE_BUS,
                allTypes = busOnly,
                mode = BuiltInDacMode.BUILT_IN_DAC,
                speakerlessDap = true,
                hasTelephony = false,
                isAutomotive = true,
                isCarMode = false,
            ),
        )
        assertFalse(
            DeviceProfiles.isBuiltInDapSink(
                type = AudioDeviceInfo.TYPE_BUILTIN_SPEAKER,
                allTypes = speakerOnly,
                mode = BuiltInDacMode.BUILT_IN_DAC,
                speakerlessDap = true,
                hasTelephony = false,
                isCarMode = true,
            ),
        )

        // Wi-Fi tablet and Android TV stay PHONE in AUTO (zero false positives).
        assertFalse(
            DeviceProfiles.isBuiltInDapSink(
                type = AudioDeviceInfo.TYPE_BUS,
                allTypes = busOnly,
                mode = BuiltInDacMode.AUTO,
                speakerlessDap = false,
                hasTelephony = false,
                isTablet = true,
            ),
        )
        assertFalse(
            DeviceProfiles.isBuiltInDapSink(
                type = AudioDeviceInfo.TYPE_BUS,
                allTypes = busOnly,
                mode = BuiltInDacMode.AUTO,
                speakerlessDap = false,
                hasTelephony = false,
                isTv = true,
            ),
        )

        // Unlisted non-phone/tablet/TV/car DAP exposing standalone TYPE_BUS auto-promotes in AUTO.
        assertTrue(
            DeviceProfiles.isBuiltInDapSink(
                type = AudioDeviceInfo.TYPE_BUS,
                allTypes = busOnly,
                mode = BuiltInDacMode.AUTO,
                speakerlessDap = false,
                hasTelephony = false,
                isAutomotive = false,
                isTv = false,
                isTablet = false,
                isCarMode = false,
            ),
        )
        // Auxiliary TYPE_BUS alongside a phone speaker does NOT auto-promote on an unlisted device.
        assertFalse(
            DeviceProfiles.isBuiltInDapSink(
                type = AudioDeviceInfo.TYPE_BUS,
                allTypes = busAndSpeaker,
                mode = BuiltInDacMode.AUTO,
                speakerlessDap = false,
                hasTelephony = false,
            ),
        )

        // Manual BUILT_IN_DAC promotes unlisted speakerless DAP, while explicit wired jack keeps ownership.
        assertTrue(
            DeviceProfiles.isBuiltInDapSink(
                type = AudioDeviceInfo.TYPE_BUILTIN_SPEAKER,
                allTypes = speakerOnly,
                mode = BuiltInDacMode.BUILT_IN_DAC,
                speakerlessDap = false,
                hasTelephony = true,
            ),
        )
        assertFalse(
            DeviceProfiles.isBuiltInDapSink(
                type = AudioDeviceInfo.TYPE_BUILTIN_SPEAKER,
                allTypes = withWired,
                mode = BuiltInDacMode.BUILT_IN_DAC,
                speakerlessDap = false,
                hasTelephony = true,
            ),
        )

        // Manual PHONE_SPEAKER overrides even a confirmed speakerless DAP.
        assertFalse(
            DeviceProfiles.isBuiltInDapSink(
                type = AudioDeviceInfo.TYPE_BUILTIN_SPEAKER,
                allTypes = speakerOnly,
                mode = BuiltInDacMode.PHONE_SPEAKER,
                speakerlessDap = true,
                hasTelephony = false,
            ),
        )

        // Promoted built-in sink gets ANDROID_DAP_PROFILE; explicit wired jack on a phone keeps default profile.
        val promotedProfile = DeviceProfiles.forWiredJack(
            productName = "Generic DAP",
            isPromotedBuiltInSink = true,
            manufacturer = "UnknownBrand",
            model = "X1",
        )
        assertTrue(promotedProfile.preferDirectPcm)
        assertEquals(2_500L, promotedProfile.progressTimeoutMs)
        val regularPhoneProfile = DeviceProfiles.forWiredJack(
            productName = "Wired Headphones",
            isPromotedBuiltInSink = false,
            manufacturer = "Google",
            model = "Pixel 9",
        )
        assertFalse(regularPhoneProfile.preferDirectPcm)
    }

    @Test fun bluetoothLossGuardResetExternalPreventsPauseOnManualOverrideToggle() {
        var paused = 0
        val guard = BluetoothLossGuard(
            outputListed = { false },
            pause = { paused++ },
        )
        guard.onRouteKind(AudioRouting.Kind.WIRED)
        // Without resetExternal, switching to PHONE when WIRED disappears would pause.
        guard.resetExternal()
        guard.onRouteKind(AudioRouting.Kind.PHONE)
        assertEquals(0, paused)

        // Real physical unplug after re-entering WIRED still pauses immediately.
        guard.onRouteKind(AudioRouting.Kind.WIRED)
        guard.onRouteKind(AudioRouting.Kind.PHONE)
        assertEquals(1, paused)

        // Android Auto reports Kind.OTHER (clearing heardExternal), so BECOMING_NOISY
        // with wasCar=true must still pause playback when car projection drops.
        guard.onRouteKind(AudioRouting.Kind.OTHER)
        guard.onBecomingNoisy { true }
        assertEquals(2, paused)
    }

    @Test fun clearBuiltInOutputSelectionDropsPhoneAndBuiltInDapWhileKeepingExternalPicks() {
        AudioRouting.forget()
        AudioRouting.seedSelectionForTest(id = 10, kind = AudioRouting.Kind.PHONE)
        AudioRouting.clearBuiltInOutputSelection()
        assertNull(AudioRouting.selectedId.value)

        AudioRouting.seedSelectionForTest(id = 11, kind = AudioRouting.Kind.WIRED, builtInDap = true)
        AudioRouting.clearBuiltInOutputSelection()
        assertNull(AudioRouting.selectedId.value)

        AudioRouting.seedSelectionForTest(id = 12, kind = AudioRouting.Kind.BLUETOOTH)
        AudioRouting.clearBuiltInOutputSelection()
        assertEquals(12, AudioRouting.selectedId.value)
        AudioRouting.forget()
    }

    @Test fun directSupportFlagRequiresBitstreamNotOffloadOnly() {
        assertFalse(DirectAudioTrackTransport.isDirectSupportFlagGranted(AudioManager.DIRECT_PLAYBACK_NOT_SUPPORTED))
        assertFalse(DirectAudioTrackTransport.isDirectSupportFlagGranted(AudioManager.DIRECT_PLAYBACK_OFFLOAD_SUPPORTED))
        assertFalse(DirectAudioTrackTransport.isDirectSupportFlagGranted(AudioManager.DIRECT_PLAYBACK_OFFLOAD_GAPLESS_SUPPORTED))
        assertFalse(
            DirectAudioTrackTransport.isDirectSupportFlagGranted(
                AudioManager.DIRECT_PLAYBACK_OFFLOAD_SUPPORTED or AudioManager.DIRECT_PLAYBACK_OFFLOAD_GAPLESS_SUPPORTED,
            ),
        )
        assertTrue(DirectAudioTrackTransport.isDirectSupportFlagGranted(AudioManager.DIRECT_PLAYBACK_BITSTREAM_SUPPORTED))
        assertTrue(
            DirectAudioTrackTransport.isDirectSupportFlagGranted(
                AudioManager.DIRECT_PLAYBACK_OFFLOAD_SUPPORTED or AudioManager.DIRECT_PLAYBACK_BITSTREAM_SUPPORTED,
            ),
        )
    }
}
