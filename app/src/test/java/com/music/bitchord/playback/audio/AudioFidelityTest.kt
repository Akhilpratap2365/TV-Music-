package com.music.bitchord.playback.audio

import com.music.bitchord.playback.AudioRouting
import com.music.bitchord.playback.audio.bitperfect.DsdTransportMode
import com.music.bitchord.playback.audio.bitperfect.TransportVerification
import com.music.bitchord.playback.audio.bitperfect.UsbVolumeMode
import com.music.bitchord.playback.audio.bitperfect.VerificationTier
import com.music.bitchord.playback.audio.bitperfect.usb.UsbdacTelemetry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AudioFidelityTest {
    private fun input(
        route: AudioRouting.Kind = AudioRouting.Kind.USB,
        verified: Boolean = false,
        exact: Boolean = true,
        bypass: Boolean = false,
        direct: Boolean = false,
        equalizer: Boolean = false,
        spatial: Boolean = false,
        dsd: Boolean = false,
        rate: Int? = 96_000,
        outputRate: Int? = 96_000,
        bits: Int? = 24,
        outputBits: Int? = 24,
        dacLimited: Boolean = false,
        verification: TransportVerification? = null,
        streamElapsedMs: Long = 0L,
    ) = AudioFidelity.Inputs(
        routeKind = route,
        verifiedTransportActive = verified,
        verifiedTransportExact = exact,
        dspBypassed = bypass,
        directPlaybackActual = direct,
        outputExact = exact,
        dacLimited = dacLimited,
        sourceBits = bits,
        outputBits = outputBits,
        equalizerActive = equalizer,
        spatialActive = spatial,
        dsd = dsd,
        sourceRateHz = rate,
        outputRateHz = outputRate,
        verification = verification,
        streamElapsedMs = streamElapsedMs,
    )

    private fun assertPositiveCompact(a: AudioFidelity.Assessment) {
        val text = listOf(a.grade, a.outputLabel, a.verificationDetail).joinToString(" ").lowercase()
        assertFalse("UI must never contain 'unverified': $text", text.contains("unverified"))
        assertFalse("UI must never contain 'unverifiable': $text", text.contains("unverifiable"))
        assertTrue("outputLabel <= 16 chars: '${a.outputLabel}'", a.outputLabel.length <= 16)
    }

    @Test fun verifiedDirectUsbIs100() {
        val a = AudioFidelity.assess(
            input(verified = true, bypass = true, verification = TransportVerification(VerificationTier.VERIFIED)),
        )
        assertEquals(100, a.score)
        assertEquals(AudioFidelity.Verification.VERIFIED, a.verification)
        assertEquals("Bit-Perfect", a.grade)
        assertEquals("Direct USB", a.outputLabel)
        assertEquals("Exact audio sent to DAC", a.verificationDetail)
        assertTrue(a.bitPerfectVerified)
        assertPositiveCompact(a)
    }

    @Test fun verifiedNativeDsdAndDopAreBitPerfectWithoutConversionPenalty() {
        val nativeDsd = AudioFidelity.assess(
            input(
                verified = true,
                bypass = true,
                dsd = true,
                rate = 2_822_400,
                outputRate = 352_800,
                bits = 1,
                outputBits = 8,
                verification = TransportVerification(
                    tier = VerificationTier.VERIFIED,
                    dsdMode = DsdTransportMode.NATIVE_DSD,
                    dsdBitRate = 2_822_400,
                ),
            ),
        )
        assertEquals(100, nativeDsd.score)
        assertEquals("Bit-Perfect", nativeDsd.grade)
        assertEquals("Native DSD", nativeDsd.outputLabel)
        assertEquals("Native DSD64 sent to DAC", nativeDsd.verificationDetail)
        assertTrue(nativeDsd.bitPerfectVerified)
        assertTrue(nativeDsd.deductions.isEmpty())
        assertPositiveCompact(nativeDsd)

        val dop = AudioFidelity.assess(
            input(
                verified = true,
                bypass = true,
                dsd = true,
                rate = 2_822_400,
                outputRate = 176_400,
                bits = 1,
                outputBits = 24,
                verification = TransportVerification(
                    tier = VerificationTier.VERIFIED,
                    dsdMode = DsdTransportMode.DOP,
                    dsdBitRate = 2_822_400,
                ),
            ),
        )
        assertEquals(100, dop.score)
        assertEquals("Bit-Perfect", dop.grade)
        assertEquals("USB DoP", dop.outputLabel)
        assertEquals("DoP DSD64 sent to DAC", dop.verificationDetail)
        assertTrue(dop.bitPerfectVerified)
        assertPositiveCompact(dop)
    }

    @Test fun usbVolumeFidelityFollowsTheAppliedGain() {
        val exact = input(verified = true, bypass = true, verification = TransportVerification(VerificationTier.VERIFIED))
        for (mode in UsbVolumeMode.entries) {
            val assessment = AudioFidelity.assess(exact.copy(selectedVolumeMode = mode))
            assertEquals(100, assessment.score)
            assertTrue(assessment.bitPerfectVerified)
        }
        val software = exact.copy(selectedVolumeMode = UsbVolumeMode.SOFTWARE)
        val attenuated = AudioFidelity.assess(
            software.copy(
                appliedGain = 0.5f,
                verification = TransportVerification(
                    tier = VerificationTier.DIRECT_UNVERIFIED,
                    blockerCode = UsbdacTelemetry.BLOCKER_SOFTWARE_GAIN,
                ),
            ),
        )
        assertEquals(96, attenuated.score)
        assertEquals("Reference", attenuated.grade)
        assertEquals("Direct USB", attenuated.outputLabel)
        assertEquals("USB software volume", attenuated.deductions.single().label)
        assertFalse(attenuated.bitPerfectVerified)
        assertPositiveCompact(attenuated)

        val muted = AudioFidelity.assess(software.copy(appliedGain = 0f))
        assertEquals("USB software volume muted", muted.deductions.single().label)
        assertEquals(0, muted.score)

        val androidMixerAttenuated = AudioFidelity.assess(
            input(
                verified = true,
                bypass = true,
                verification = TransportVerification(VerificationTier.PLATFORM_REQUESTED),
            ).copy(
                transportDescription = "Android 14+ USB",
                selectedVolumeMode = UsbVolumeMode.SOFTWARE,
                appliedGain = 0.6f,
            ),
        )
        assertEquals(96, androidMixerAttenuated.score)
        assertEquals("Reference", androidMixerAttenuated.grade)
        assertEquals("Android 14+ USB", androidMixerAttenuated.outputLabel)
        assertEquals("USB software volume", androidMixerAttenuated.deductions.single().label)
        assertFalse(androidMixerAttenuated.bitPerfectVerified)
        assertPositiveCompact(androidMixerAttenuated)
    }

    @Test fun lostUsbFramesDeductEightPoints() {
        val a = AudioFidelity.assess(
            input(
                verified = true,
                bypass = true,
                verification = TransportVerification(
                    tier = VerificationTier.DIRECT_UNVERIFIED,
                    blockerCode = UsbdacTelemetry.BLOCKER_LOST_FRAMES,
                    lostFrames = 5L,
                ),
            ),
        )
        assertEquals(92, a.score)
        assertEquals("Reference", a.grade)
        assertEquals("Direct USB", a.outputLabel)
        assertEquals("USB frames lost (5)", a.deductions.single().label)
        assertFalse(a.bitPerfectVerified)
        assertPositiveCompact(a)
    }

    @Test fun directUsbRuntimeBlockersStayCalmAndPositive() {
        val checking = AudioFidelity.assess(
            input(
                verified = true,
                bypass = true,
                verification = TransportVerification(
                    tier = VerificationTier.DIRECT_UNVERIFIED,
                    blockerCode = UsbdacTelemetry.BLOCKER_PAYLOAD_UNVERIFIED,
                ),
                streamElapsedMs = 400L,
            ),
        )
        assertEquals(100, checking.score)
        assertEquals("Checking Output", checking.grade)
        assertEquals("Direct USB", checking.outputLabel)
        assertEquals("Matching DAC output…", checking.verificationDetail)
        assertPositiveCompact(checking)

        val clockSet = AudioFidelity.assess(
            input(
                verified = true,
                bypass = true,
                verification = TransportVerification(
                    tier = VerificationTier.DIRECT_UNVERIFIED,
                    blockerCode = UsbdacTelemetry.BLOCKER_CLOCK_UNVERIFIED,
                ),
            ),
        )
        assertEquals(100, clockSet.score)
        assertEquals("Direct Output", clockSet.grade)
        assertEquals("Direct USB", clockSet.outputLabel)
        assertEquals("Direct USB · Rate requested", clockSet.verificationDetail)
        assertFalse(clockSet.bitPerfectVerified)
        assertPositiveCompact(clockSet)

        val syncing = AudioFidelity.assess(
            input(
                verified = true,
                bypass = true,
                verification = TransportVerification(
                    tier = VerificationTier.DIRECT_UNVERIFIED,
                    blockerCode = UsbdacTelemetry.BLOCKER_FEEDBACK_UNLOCKED,
                ),
            ),
        )
        assertEquals("Direct Output", syncing.grade)
        assertEquals("Direct USB · Syncing clock", syncing.verificationDetail)
        assertPositiveCompact(syncing)

        val hostPaced = AudioFidelity.assess(
            input(
                verified = true,
                bypass = true,
                verification = TransportVerification(
                    tier = VerificationTier.DIRECT_UNVERIFIED,
                    blockerCode = UsbdacTelemetry.BLOCKER_UNSYNCHRONIZED_ASYNC,
                ),
            ),
        )
        assertEquals("Direct Output", hostPaced.grade)
        assertEquals("Direct USB · Host-paced", hostPaced.verificationDetail)
        assertPositiveCompact(hostPaced)
    }

    @Test fun matchedDedicatedPlatformPathsEarnGreenBitPerfect() {
        val mixer = AudioFidelity.assess(
            input(
                verified = true,
                bypass = true,
                verification = TransportVerification(VerificationTier.PLATFORM_REQUESTED),
            ).copy(transportDescription = "Android 14+ USB"),
        )
        assertEquals(100, mixer.score)
        assertEquals("Bit-Perfect", mixer.grade)
        assertEquals("Android 14+ USB", mixer.outputLabel)
        assertEquals("Android bit-perfect · Matched rate & depth", mixer.verificationDetail)
        assertEquals(AudioFidelity.Verification.VERIFIED, mixer.verification)
        assertTrue(mixer.bitPerfectVerified)
        assertPositiveCompact(mixer)

        val exclusive = AudioFidelity.assess(
            input(
                route = AudioRouting.Kind.WIRED,
                verified = true,
                bypass = true,
                verification = TransportVerification(VerificationTier.EXCLUSIVE_REQUESTED),
            ).copy(transportDescription = "AAudio exclusive"),
        )
        assertEquals(100, exclusive.score)
        assertEquals("Bit-Perfect", exclusive.grade)
        assertEquals("AAudio Exclusive", exclusive.outputLabel)
        assertEquals("Exclusive mixer-free path · Matched rate & depth", exclusive.verificationDetail)
        assertEquals(AudioFidelity.Verification.VERIFIED, exclusive.verification)
        assertTrue(exclusive.bitPerfectVerified)
        assertPositiveCompact(exclusive)

        val directPcm = AudioFidelity.assess(
            input(
                route = AudioRouting.Kind.WIRED,
                verified = true,
                bypass = true,
                verification = TransportVerification(VerificationTier.DIRECT_REQUESTED),
            ).copy(transportDescription = "Direct PCM"),
        )
        assertEquals(100, directPcm.score)
        assertEquals("Bit-Perfect", directPcm.grade)
        assertEquals("Direct PCM", directPcm.outputLabel)
        assertEquals("Direct path to DAC · Matched rate & depth", directPcm.verificationDetail)
        assertEquals(AudioFidelity.Verification.VERIFIED, directPcm.verification)
        assertTrue(directPcm.bitPerfectVerified)
        assertPositiveCompact(directPcm)

        // Lossless wider container (16-bit source in 24-bit Direct PCM) stays Bit-Perfect.
        val widened = AudioFidelity.assess(
            input(
                route = AudioRouting.Kind.WIRED,
                verified = true,
                bypass = true,
                bits = 16,
                outputBits = 24,
                verification = TransportVerification(VerificationTier.DIRECT_REQUESTED),
            ).copy(transportDescription = "Direct PCM"),
        )
        assertEquals(100, widened.score)
        assertTrue(widened.bitPerfectVerified)

        // Mismatched sample rate or narrower depth drops out of Bit-Perfect into Modified.
        val resampled = AudioFidelity.assess(
            input(
                route = AudioRouting.Kind.WIRED,
                verified = true,
                bypass = true,
                rate = 44_100,
                outputRate = 48_000,
                verification = TransportVerification(VerificationTier.DIRECT_REQUESTED),
            ).copy(transportDescription = "Direct PCM"),
        )
        assertFalse(resampled.bitPerfectVerified)
        assertEquals(AudioFidelity.Verification.MODIFIED, resampled.verification)

        val narrowed = AudioFidelity.assess(
            input(
                route = AudioRouting.Kind.WIRED,
                verified = true,
                bypass = true,
                bits = 24,
                outputBits = 16,
                verification = TransportVerification(VerificationTier.DIRECT_REQUESTED),
            ).copy(transportDescription = "Direct PCM"),
        )
        assertFalse(narrowed.bitPerfectVerified)
        assertEquals(AudioFidelity.Verification.MODIFIED, narrowed.verification)

        // mediaGuard software attenuation on Direct PCM (selectedVolumeMode = null, appliedGain < 1)
        // must never report Bit-Perfect.
        val mediaGuarded = AudioFidelity.assess(
            input(
                route = AudioRouting.Kind.USB,
                verified = true,
                bypass = true,
                verification = TransportVerification(VerificationTier.DIRECT_REQUESTED),
            ).copy(
                transportDescription = "Direct PCM",
                selectedVolumeMode = null,
                appliedGain = 0.5f,
            ),
        )
        assertFalse(mediaGuarded.bitPerfectVerified)
        assertEquals(AudioFidelity.Verification.MODIFIED, mediaGuarded.verification)
        assertEquals(96, mediaGuarded.score)
    }

    @Test fun openingUsbDoesNotUseStaleNormalOutputFormat() {
        val a = AudioFidelity.assess(input(exact = false, outputRate = 44_100).copy(usbOpening = true))
        assertEquals("Direct USB", a.outputLabel)
        assertEquals("Checking Output", a.grade)
        assertEquals(AudioFidelity.Verification.UNVERIFIED, a.verification)
        assertTrue(a.deductions.isEmpty())
        assertPositiveCompact(a)
    }

    @Test fun ordinaryMixerCanBe100ButUnverified() {
        val a = AudioFidelity.assess(input(route = AudioRouting.Kind.USB))
        assertEquals(100, a.score)
        assertEquals("Original Quality", a.grade)
        assertEquals("USB Audio", a.outputLabel)
        assertEquals("Handled by Android", a.verificationDetail)
        assertEquals(AudioFidelity.Verification.UNVERIFIED, a.verification)
        assertFalse(a.bitPerfectVerified)
        assertTrue(a.deductions.isEmpty())
        assertPositiveCompact(a)
    }

    @Test fun openDirectUsbPathWithoutKnownFormatsIsDirectUsb() {
        val a = AudioFidelity.assess(input(verified = true, bypass = true, rate = null))
        assertEquals("Direct USB", a.outputLabel)
        assertEquals(AudioFidelity.Verification.UNVERIFIED, a.verification)
    }

    @Test fun directAudioTrackOffUsbGetsDirectPcmPill() {
        val a = AudioFidelity.assess(input(route = AudioRouting.Kind.WIRED, direct = true))
        assertEquals("Original Quality", a.grade)
        assertEquals("Direct PCM", a.outputLabel)
        assertPositiveCompact(a)
    }

    @Test fun directAudioTrackOnUsbStaysUsbAudio() {
        val a = AudioFidelity.assess(input(direct = true))
        assertEquals(100, a.score)
        assertEquals("Original Quality", a.grade)
        assertEquals("USB Audio", a.outputLabel)
        assertEquals(AudioFidelity.Verification.UNVERIFIED, a.verification)
    }

    @Test fun missingTransitionExactnessDoesNotInventPrecisionLoss() {
        val a = AudioFidelity.assess(
            input(direct = true, exact = false).copy(outputExactKnown = false)
        )
        assertEquals(100, a.score)
        assertEquals(AudioFidelity.Verification.UNVERIFIED, a.verification)
        assertTrue(a.deductions.isEmpty())
        assertEquals("Checking Output", a.grade)
        assertEquals("USB Audio", a.outputLabel)
    }

    @Test fun confirmedNormalSinkPrecisionLossStillDeductsTwelve() {
        val a = AudioFidelity.assess(
            input(direct = true, exact = false).copy(outputExactKnown = true)
        )
        assertEquals(88, a.score)
        assertEquals(AudioFidelity.Verification.MODIFIED, a.verification)
        assertEquals("Modified", a.outputLabel)
        assertTrue(a.deductions.any { it.label.contains("precision") })
    }

    @Test fun stalePhoneRouteDoesNotPenalizeVerifiedUsbDriver() {
        val a = AudioFidelity.assess(input(route = AudioRouting.Kind.PHONE, verified = true, bypass = true))
        assertEquals(100, a.score)
        assertEquals(AudioFidelity.Verification.VERIFIED, a.verification)
    }

    @Test fun nonExactUsbOutputIsModified() {
        val a = AudioFidelity.assess(input(verified = true, exact = false, bypass = true))
        assertTrue(a.score < 100)
        assertEquals(AudioFidelity.Verification.MODIFIED, a.verification)
    }

    @Test fun dacLimitedPrecisionConvertsAndLowersScore() {
        val a = AudioFidelity.assess(input(verified = true, bypass = true, exact = false,
            dacLimited = true, outputBits = 16))
        assertTrue(a.score < 100)
        assertEquals("Converted", a.outputLabel)
        assertEquals(AudioFidelity.Verification.MODIFIED, a.verification)
    }

    @Test fun resamplingLowersScore() {
        val a = AudioFidelity.assess(input(verified = true, bypass = true, outputRate = 48_000))
        assertTrue(a.deductions.any { it.label.startsWith("Resampled") })
        assertEquals(AudioFidelity.Verification.MODIFIED, a.verification)
    }

    @Test fun rateUnknownIsNotPenalizedButCannotBeVerified() {
        val a = AudioFidelity.assess(input(verified = true, bypass = true, rate = null))
        assertEquals(100, a.score)
        assertEquals(AudioFidelity.Verification.UNVERIFIED, a.verification)
    }

    @Test fun widenedContainerPreservingSamplesIsValid() {
        val a = AudioFidelity.assess(input(verified = true, bypass = true, bits = 16, outputBits = 24))
        assertEquals(100, a.score)
        assertEquals(AudioFidelity.Verification.VERIFIED, a.verification)
    }

    @Test fun narrowingPrecisionModifiesSamples() {
        val a = AudioFidelity.assess(input(verified = true, bypass = true, bits = 24, outputBits = 16))
        assertTrue(a.score < 100)
    }

    @Test fun activeEqualizerModifiesPcm() {
        val a = AudioFidelity.assess(input(equalizer = true))
        assertTrue(a.score < 100)
        assertEquals(AudioFidelity.Verification.MODIFIED, a.verification)
    }

    @Test fun bitPerfectDriverBypassesEnabledButInactiveEffects() {
        val a = AudioFidelity.assess(input(verified = true, bypass = true, spatial = true))
        assertEquals(100, a.score)
        assertTrue(a.activeEffects.isEmpty())
    }

    @Test fun dsdConversionIsReportedAsModificationWhenNotRawDsd() {
        val a = AudioFidelity.assess(input(verified = true, bypass = true, dsd = true))
        assertEquals(AudioFidelity.Verification.MODIFIED, a.verification)
    }

    @Test fun bluetoothOnlyUsesCompactBluetoothBadge() {
        val a = AudioFidelity.assess(input(route = AudioRouting.Kind.BLUETOOTH))
        assertEquals(88, a.score)
        assertEquals("Bluetooth", a.outputLabel)
        assertPositiveCompact(a)
    }

    @Test fun lossyCodecNeverAppearsInScoringInputs() {
        val a = AudioFidelity.assess(input(verified = true, bypass = true))
        assertEquals(100, a.score)
    }

    @Test fun normalOutputDetectsDecoderTruncationFrom24BitTo16Bit() {
        val a = AudioFidelity.assess(
            input(
                route = AudioRouting.Kind.WIRED,
                exact = true,
                bits = 24,
                outputBits = 16,
            ),
        )
        assertEquals(88, a.score)
        assertEquals(AudioFidelity.Verification.MODIFIED, a.verification)
        assertTrue(a.deductions.any { it.label == "Output cannot preserve decoded PCM precision" })
    }

    @Test fun dacLimitedRateOnlyConversionDoesNotDoublePenalizeWhenDepthPreserved() {
        val a = AudioFidelity.assess(
            input(
                route = AudioRouting.Kind.USB,
                verified = true,
                exact = false,
                bypass = true,
                dacLimited = true,
                rate = 44_100,
                outputRate = 48_000,
                bits = 24,
                outputBits = 24,
            ),
        )
        assertEquals(92, a.score)
        assertEquals("Converted", a.outputLabel)
        assertEquals(1, a.deductions.size)
        assertTrue(a.deductions.first().label.startsWith("Resampled"))
    }
}
