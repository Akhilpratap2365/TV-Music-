package com.music.bitchord

import com.music.bitchord.data.settings.AppTelemetry
import com.music.bitchord.data.settings.AppTelemetryEngine
import com.music.bitchord.data.settings.PingOutcome
import com.music.bitchord.data.settings.TelemetryStore
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AppTelemetryTest {
    private class FakeStore(
        private val id: String = "a".repeat(64),
        override var lastPingMs: Long = 0L,
        override var retryAfterMs: Long = 0L,
    ) : TelemetryStore {
        override fun deviceId(): String = id
    }

    @Test
    fun hashDeviceSeedIsDeterministicAnd64Hex() {
        val h1 = AppTelemetry.hashDeviceSeed("android-id-1234")
        val h2 = AppTelemetry.hashDeviceSeed("android-id-1234")
        val h3 = AppTelemetry.hashDeviceSeed("android-id-5678")
        assertEquals(64, h1.length)
        assertTrue(h1.all { it in '0'..'9' || it in 'a'..'f' })
        assertEquals(h1, h2)
        assertNotEquals(h1, h3)
    }

    @Test
    fun pingThrottlesOncePerUtcDayAndRecoversAcrossDays() = runBlocking {
        // Start at 01:00 UTC so +15h stays in the same UTC day.
        var clock = 1_797_469_200_000L - (1_797_469_200_000L % AppTelemetryEngine.DAY_MS) + 60L * 60 * 1000
        var calls = 0
        val store = FakeStore()
        val engine = AppTelemetryEngine(store, sendPing = { calls++; PingOutcome.SUCCESS }, now = { clock })

        assertTrue(engine.pingIfDue())
        assertEquals(1, calls)
        assertEquals(clock, store.lastPingMs)

        // Even >12h later on the same UTC day stays suppressed.
        clock += 15L * 60 * 60 * 1000
        assertFalse(engine.pingIfDue())
        assertEquals(1, calls)

        // Small backward NTP nudge within the same UTC day stays suppressed.
        clock -= 30_000L
        assertFalse(engine.pingIfDue())
        assertEquals(1, calls)

        // Crossing into the next UTC day triggers a new ping.
        clock += 10L * 60 * 60 * 1000
        assertTrue(engine.pingIfDue())
        assertEquals(2, calls)

        // Multi-day backward clock correction recovers instead of stalling.
        clock -= 2L * AppTelemetryEngine.DAY_MS
        assertTrue(engine.pingIfDue())
        assertEquals(3, calls)
    }

    @Test
    fun serverErrorPersistsSixHourBackoffAndClearsOnSuccess() = runBlocking {
        var clock = 1_797_469_200_000L
        var calls = 0
        var outcome = PingOutcome.SERVER_ERROR
        val store = FakeStore()
        val engine = AppTelemetryEngine(store, sendPing = { calls++; outcome }, now = { clock })

        assertFalse(engine.pingIfDue())
        assertEquals(1, calls)
        assertEquals(0L, store.lastPingMs)
        assertEquals(clock + AppTelemetryEngine.SERVER_ERROR_BACKOFF_MS, store.retryAfterMs)

        // Suppressed during 6-hour backoff.
        clock += 5L * 60 * 60 * 1000
        assertFalse(engine.pingIfDue())
        assertEquals(1, calls)

        // Retries once backoff expires and clears retryAfterMs on success.
        clock += 60L * 60 * 1000
        outcome = PingOutcome.SUCCESS
        assertTrue(engine.pingIfDue())
        assertEquals(2, calls)
        assertEquals(0L, store.retryAfterMs)
        assertEquals(clock, store.lastPingMs)
    }

    @Test
    fun serverErrorBackoffIgnoresStaleFutureTimestampAfterClockRollback() = runBlocking {
        var clock = 1_797_469_200_000L
        var calls = 0
        val store = FakeStore(retryAfterMs = clock + 48L * 60 * 60 * 1000)
        val engine = AppTelemetryEngine(store, sendPing = { calls++; PingOutcome.SUCCESS }, now = { clock })

        assertTrue(engine.pingIfDue())
        assertEquals(1, calls)
        assertEquals(0L, store.retryAfterMs)
    }

    @Test
    fun networkErrorUsesShortInMemoryBackoffWithoutPersisting() = runBlocking {
        var clock = 1_797_469_200_000L
        var calls = 0
        var outcome = PingOutcome.NETWORK_ERROR
        val store = FakeStore()
        val engine = AppTelemetryEngine(store, sendPing = { calls++; outcome }, now = { clock })

        assertFalse(engine.pingIfDue())
        assertEquals(1, calls)
        assertEquals(0L, store.retryAfterMs)

        // Suppressed for 15 minutes in memory.
        clock += 10L * 60 * 1000
        assertFalse(engine.pingIfDue())
        assertEquals(1, calls)

        // Recovers once 15-minute cooldown passes.
        clock += 5L * 60 * 1000
        outcome = PingOutcome.SUCCESS
        assertTrue(engine.pingIfDue())
        assertEquals(2, calls)
    }
}
