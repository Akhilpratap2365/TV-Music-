package com.my.kizzy.gateway

import com.my.kizzy.gateway.entities.presence.Activity
import com.my.kizzy.gateway.entities.presence.Assets
import com.my.kizzy.gateway.entities.presence.Presence
import com.my.kizzy.rpc.UserInfo
import io.ktor.websocket.CloseReason
import io.ktor.websocket.DefaultWebSocketSession
import io.ktor.websocket.Frame
import io.ktor.websocket.WebSocketExtension
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.ReceiveChannel
import kotlinx.coroutines.channels.SendChannel
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.SocketException
import java.util.concurrent.atomic.AtomicReference
import kotlin.coroutines.CoroutineContext

class DiscordWebSocketExceptionTest {

    private class FailingOutgoingWebSocketSession(
        failure: Throwable,
    ) : DefaultWebSocketSession {
        private val job = Job()
        override val coroutineContext: CoroutineContext = job + Dispatchers.Default
        private val incomingChannel = Channel<Frame>(Channel.UNLIMITED)
        private val outgoingChannel = Channel<Frame>(Channel.UNLIMITED).apply { close(failure) }
        private val reason = CompletableDeferred<CloseReason>().apply { completeExceptionally(failure) }

        override var masking: Boolean = true
        override var maxFrameSize: Long = Long.MAX_VALUE
        override var pingIntervalMillis: Long = 0L
        override var timeoutMillis: Long = 0L
        override val incoming: ReceiveChannel<Frame> get() = incomingChannel
        override val outgoing: SendChannel<Frame> get() = outgoingChannel
        override val extensions: List<WebSocketExtension<*>> = emptyList()
        override val closeReason: Deferred<CloseReason> get() = reason

        @OptIn(io.ktor.utils.io.InternalAPI::class)
        override fun start(negotiatedExtensions: List<WebSocketExtension<*>>) = Unit

        override suspend fun flush() = Unit

        override fun terminate() {
            job.cancel()
        }
    }

    @Test
    fun heartbeatJobSurvivesOutgoingSocketExceptionWithoutUncaughtCrash() = runBlocking {
        val gateway = DiscordWebSocket(token = "test-token")
        val uncaught = AtomicReference<Throwable?>(null)
        val previousHandler = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { _, throwable ->
            uncaught.compareAndSet(null, throwable)
        }
        try {
            val session = FailingOutgoingWebSocketSession(
                SocketException("Software caused connection abort"),
            )
            gateway.attachSessionForTest(session, ready = true)

            val job = gateway.startHeartbeatForTest(interval = 60_000L)
            assertNotNull(job)
            withTimeout(5_000L) { job!!.join() }

            assertNull("Expected no uncaught exception", uncaught.get())
            assertFalse("Expected dead socket to be dropped", gateway.isWebSocketConnected())
        } finally {
            Thread.setDefaultUncaughtExceptionHandler(previousHandler)
            gateway.close()
        }
    }

    @Test
    fun heartbeatJobIgnoresNonPositiveInterval() {
        val gateway = DiscordWebSocket(token = "test-token")
        try {
            assertNull(gateway.startHeartbeatForTest(0L))
            assertNull(gateway.startHeartbeatForTest(-100L))
        } finally {
            gateway.close()
        }
    }

    @Test
    fun sendPresenceCatchesSocketExceptionAndPreservesReplayEligibility() = runBlocking {
        val gateway = DiscordWebSocket(token = "test-token")
        try {
            val session = FailingOutgoingWebSocketSession(
                SocketException("Connection reset"),
            )
            gateway.attachSessionForTest(session, ready = true)

            gateway.sendPresenceForTest(Presence(activities = emptyList()))

            assertNull(gateway.deliveredPresenceForTest())
            assertFalse(gateway.isWebSocketConnected())
        } finally {
            gateway.close()
        }
    }

    @Test
    fun sendPresenceSwallowsForeignSocketCancellationWithoutAbortingActiveCaller() = runBlocking {
        val gateway = DiscordWebSocket(token = "test-token")
        try {
            val session = FailingOutgoingWebSocketSession(
                CancellationException("Underlying Ktor socket closed"),
            )
            gateway.attachSessionForTest(session, ready = true)

            gateway.sendPresenceForTest(Presence(activities = emptyList()))

            assertNull(gateway.deliveredPresenceForTest())
            assertFalse(gateway.isWebSocketConnected())
        } finally {
            gateway.close()
        }
    }

    @Test
    fun heartbeatSerializesJsonNullAndIntegerWithoutExtraFields() {
        val gateway = DiscordWebSocket(token = "test-token")
        try {
            assertEquals("""{"op":1,"d":null}""", gateway.encodeHeartbeatForTest(0))
            assertEquals("""{"op":1,"d":42}""", gateway.encodeHeartbeatForTest(42))
        } finally {
            gateway.close()
        }
    }

    @Test
    fun identifyOmitsBotOnlyShardAndLargeThreshold() {
        val gateway = DiscordWebSocket(token = "test-token")
        try {
            val payload = gateway.encodeIdentifyForTest()
            assertFalse(payload.contains("\"shard\""))
            assertFalse(payload.contains("\"largeThreshold\""))
            assertTrue(payload.contains("\"op\":2"))
            assertTrue(payload.contains("\"capabilities\":16381"))
            assertTrue(payload.contains("\"browser\":\"Discord Android\""))
            assertTrue(payload.contains("\"os\":\"Android\""))
            assertFalse(payload.contains("\"client_build_number\""))
            assertFalse(payload.contains("\"release_channel\""))
            assertFalse(payload.contains("\"browser_user_agent\""))
        } finally {
            gateway.close()
        }
    }

    @Test
    fun oauthIdentifyUsesBearerTokenZeroIntentsAndAppIdDevice() {
        val gateway = DiscordWebSocket(
            token = "oauth-access-token",
            device = "1581905664471732328",
            useOAuthBearer = true,
        )
        try {
            val payload = gateway.encodeIdentifyForTest()
            assertTrue(payload.contains("\"op\":2"))
            assertTrue(payload.contains("\"token\":\"Bearer oauth-access-token\""))
            assertTrue(payload.contains("\"intents\":0"))
            assertTrue(payload.contains("\"compress\":false"))
            assertTrue(payload.contains("\"device\":\"1581905664471732328\""))
            assertTrue(payload.contains("\"browser\":\"Discord Android\""))
            assertTrue(payload.contains("\"os\":\"Android\""))
            assertFalse(payload.contains("\"capabilities\""))
            assertFalse(payload.contains("\"client_state\""))
        } finally {
            gateway.close()
        }
    }

    @Test
    fun presenceUpdateKeepsApplicationIdWithoutButtonsAndOmitsNullFields() {
        val gateway = DiscordWebSocket(token = "test-token")
        try {
            val payload = gateway.encodePresenceForTest(
                Presence(
                    activities = listOf(
                        Activity(
                            name = "ReChord",
                            details = "Song",
                            state = "Artist",
                            type = 2,
                            assets = Assets(largeImage = "mp:external/hash/https/example.com/art.jpg", smallImage = null),
                            applicationId = "1581905664471732328",
                        ),
                    ),
                    afk = true,
                    since = 1_000L,
                    status = "dnd",
                ),
            )
            assertTrue(payload.contains("\"application_id\":\"1581905664471732328\""))
            assertTrue(payload.contains("\"large_image\":\"mp:external/hash/https/example.com/art.jpg\""))
            assertFalse(payload.contains("\"metadata\""))
            assertFalse(payload.contains("\"small_image\""))
            assertFalse(payload.contains("\"url\""))
            assertFalse(payload.contains("\"t\":"))
            assertFalse(payload.contains("\"s\":"))
        } finally {
            gateway.close()
        }
    }

    @Test
    fun resumeGatewayUrlNormalizationAndCloseCodeClassification() {
        assertNull(DiscordWebSocket.normalizeResumeGatewayUrl(null))
        assertNull(DiscordWebSocket.normalizeResumeGatewayUrl(""))
        assertNull(DiscordWebSocket.normalizeResumeGatewayUrl("http://insecure.example"))
        assertEquals(
            "wss://gateway-us-east1-c.discord.gg/?v=9&encoding=json",
            DiscordWebSocket.normalizeResumeGatewayUrl("wss://gateway-us-east1-c.discord.gg/"),
        )
        assertEquals(
            "wss://gateway-us-east1-c.discord.gg/?v=9&encoding=json",
            DiscordWebSocket.normalizeResumeGatewayUrl("wss://gateway-us-east1-c.discord.gg"),
        )
        assertEquals(
            "wss://gateway-us-east1-c.discord.gg/?v=10&encoding=json",
            DiscordWebSocket.normalizeResumeGatewayUrl("wss://gateway-us-east1-c.discord.gg/", version = 10),
        )
        assertTrue(DiscordWebSocket.isFatalCloseCode(4004))
        assertFalse(DiscordWebSocket.isFatalCloseCode(1006))
        assertTrue(DiscordWebSocket.isNonResumableCloseCode(4007))
        assertTrue(DiscordWebSocket.isNonResumableCloseCode(4009))
    }

    @Test
    fun stalePresenceSnapshotDoesNotOverwriteNewerPresence() = runBlocking {
        val gateway = DiscordWebSocket(token = "test-token")
        try {
            val session = FailingOutgoingWebSocketSession(SocketException("should not send"))
            gateway.attachSessionForTest(session, ready = true)
            val stale = Presence(activities = listOf(Activity(name = "ReChord", details = "Old")))
            val latest = Presence(activities = emptyList())

            gateway.sendStalePresenceForTest(stale = stale, latest = latest)

            assertNull(gateway.deliveredPresenceForTest())
            assertTrue("Stale snapshot must be skipped without touching socket", gateway.isWebSocketConnected())
        } finally {
            gateway.close()
        }
    }

    @Test
    fun readyDispatchPopulatesUserInfoCallbackWithoutUsersMeCall() {
        val captured = AtomicReference<UserInfo?>(null)
        val diagMessages = mutableListOf<String>()
        val gateway = DiscordWebSocket(
            token = "secret-test-token-value",
            onUserReady = { captured.set(it) },
            onDiagnosticLog = { diagMessages.add(it) },
        )
        try {
            gateway.dispatchReadyForTest(
                """
                {
                  "op": 0,
                  "s": 1,
                  "t": "READY",
                  "d": {
                    "session_id": "sess-123",
                    "resume_gateway_url": "wss://gateway-us-east1-c.discord.gg",
                    "user": {
                      "id": "378553343846383617",
                      "username": "lonskiii",
                      "global_name": "Marlon",
                      "avatar": "abc123hash"
                    }
                  }
                }
                """.trimIndent(),
            )
            val user = captured.get()
            assertNotNull(user)
            assertEquals("378553343846383617", user!!.id)
            assertEquals("lonskiii", user.username)
            assertEquals("Marlon", user.name)
            assertEquals("https://cdn.discordapp.com/avatars/378553343846383617/abc123hash.png", user.avatar)
            assertTrue(diagMessages.contains("gateway READY"))
            assertTrue(diagMessages.none { it.contains("secret-test-token-value") || it.contains("sess-123") })
        } finally {
            gateway.close()
        }
    }
}
