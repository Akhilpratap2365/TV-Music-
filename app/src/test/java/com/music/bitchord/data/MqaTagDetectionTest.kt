package com.music.bitchord.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MqaTagDetectionTest {

    @Test
    fun detectsMqaFromMqaEncoderAndOriginalSampleRate() {
        val (isMqa, origRate) = FastAudioTagReader.parseMqaInfo(
            mapOf(
                "MQAENCODER" to "MQAEncode v1.1, 2.2.0+485 (0b66124)",
                "ORIGINALSAMPLERATE" to "192000",
            ),
        )
        assertTrue(isMqa)
        assertEquals(192_000, origRate)
    }

    @Test
    fun detectsMqaFromEncoderTagFallbackAndHandles44100Rate() {
        val (isMqa, origRate) = FastAudioTagReader.parseMqaInfo(
            mapOf(
                "ENCODER" to "MQAEncode v1.1",
                "ORIGINALSAMPLERATE" to "44100",
            ),
        )
        assertTrue(isMqa)
        assertEquals(44_100, origRate)
    }

    @Test
    fun nonMqaFlacIsNotMarkedMqaEvenIfOriginalSampleRateExists() {
        val (isMqa, origRate) = FastAudioTagReader.parseMqaInfo(
            mapOf(
                "ENCODER" to "reference libFLAC 1.4.3",
                "ORIGINALSAMPLERATE" to "96000",
            ),
        )
        assertFalse(isMqa)
        assertNull(origRate)
    }

    @Test
    fun invalidOrMissingOriginalSampleRateStillMarksMqaWithNullRate() {
        val (isMqa, origRate) = FastAudioTagReader.parseMqaInfo(
            mapOf(
                "MQAENCODER" to "MQAEncode v1.1",
                "ORIGINALSAMPLERATE" to "not-a-number",
            ),
        )
        assertTrue(isMqa)
        assertNull(origRate)
    }
}
