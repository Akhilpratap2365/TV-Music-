package com.my.kizzy.rpc

import com.music.bitchord.data.discord.DiscordApplication
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.URLDecoder
import java.security.MessageDigest
import java.util.Base64

class DiscordOAuthTest {

    @Test
    fun generatePkcePair_producesValidRfc7636S256Pair() {
        val pair = DiscordOAuth.generatePkcePair()
        assertTrue(pair.codeVerifier.length in 43..128)
        assertFalse(pair.codeVerifier.contains('='))
        assertFalse(pair.codeVerifier.contains('+'))
        assertFalse(pair.codeVerifier.contains('/'))
        val expectedDigest = MessageDigest.getInstance("SHA-256")
            .digest(pair.codeVerifier.toByteArray(Charsets.US_ASCII))
        val expectedChallenge = Base64.getUrlEncoder().withoutPadding().encodeToString(expectedDigest)
        assertEquals(expectedChallenge, pair.codeChallenge)
    }

    @Test
    fun createAuthSession_encodesExpectedOAuth2ParametersAndUniqueState() {
        val first = DiscordOAuth.createAuthSession()
        val second = DiscordOAuth.createAuthSession()
        assertNotEquals(first.state, second.state)
        assertNotEquals(first.codeVerifier, second.codeVerifier)
        assertTrue(first.authorizeUrl.startsWith(DiscordApplication.OAUTH_AUTHORIZE_URL))
        assertTrue(first.authorizeUrl.contains("client_id=${DiscordApplication.ID}"))
        assertTrue(first.authorizeUrl.contains("response_type=code"))
        assertTrue(first.authorizeUrl.contains("code_challenge_method=S256"))
        assertTrue(first.authorizeUrl.contains("state=${first.state}"))
        val decoded = URLDecoder.decode(first.authorizeUrl, "UTF-8")
        assertTrue(decoded.contains("redirect_uri=${DiscordApplication.OAUTH_REDIRECT_URI}"))
        assertTrue(decoded.contains("scope=${DiscordApplication.OAUTH_SCOPES}"))
    }

    @Test
    fun exchangeCode_postsFormPayloadAndParsesTokens() = runBlocking {
        val server = MockWebServer()
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setBody(
                    """
                    {
                      "access_token": "oauth-access-1",
                      "refresh_token": "oauth-refresh-1",
                      "expires_in": 604800,
                      "scope": "openid sdk.social_layer_presence",
                      "token_type": "Bearer"
                    }
                    """.trimIndent(),
                ),
        )
        server.start()
        try {
            val tokens = DiscordOAuth.exchangeCode(
                code = "auth-code-xyz",
                codeVerifier = "pkce-verifier-123",
                clientId = DiscordApplication.ID,
                redirectUri = DiscordApplication.OAUTH_REDIRECT_URI,
                tokenUrl = server.url("/oauth2/token").toString(),
            )
            assertEquals("oauth-access-1", tokens.accessToken)
            assertEquals("oauth-refresh-1", tokens.refreshToken)
            assertEquals(604800L, tokens.expiresInSec)

            val request = server.takeRequest()
            assertEquals("POST", request.method)
            assertTrue(request.getHeader("Content-Type").orEmpty().startsWith("application/x-www-form-urlencoded"))
            val body = URLDecoder.decode(request.body.readUtf8(), "UTF-8")
            assertTrue(body.contains("client_id=${DiscordApplication.ID}"))
            assertTrue(body.contains("grant_type=authorization_code"))
            assertTrue(body.contains("code=auth-code-xyz"))
            assertTrue(body.contains("code_verifier=pkce-verifier-123"))
            assertTrue(body.contains("redirect_uri=${DiscordApplication.OAUTH_REDIRECT_URI}"))
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun refreshAccessToken_rotatesTokensAndThrowsInvalidGrantOnRevocation() = runBlocking {
        val server = MockWebServer()
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setBody(
                    """
                    {
                      "access_token": "oauth-access-2",
                      "refresh_token": "oauth-refresh-2",
                      "expires_in": 3600,
                      "token_type": "Bearer"
                    }
                    """.trimIndent(),
                ),
        )
        server.enqueue(
            MockResponse()
                .setResponseCode(400)
                .setBody("""{"error":"invalid_grant","error_description":"Invalid refresh token"}"""),
        )
        server.start()
        try {
            val refreshed = DiscordOAuth.refreshAccessToken(
                refreshToken = "oauth-refresh-1",
                tokenUrl = server.url("/oauth2/token").toString(),
            )
            assertEquals("oauth-access-2", refreshed.accessToken)
            assertEquals("oauth-refresh-2", refreshed.refreshToken)

            var caughtInvalidGrant = false
            try {
                DiscordOAuth.refreshAccessToken(
                    refreshToken = "revoked-refresh",
                    tokenUrl = server.url("/oauth2/token").toString(),
                )
            } catch (_: DiscordOAuthInvalidGrantException) {
                caughtInvalidGrant = true
            }
            assertTrue("Expected DiscordOAuthInvalidGrantException on invalid_grant", caughtInvalidGrant)
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun fetchOAuthUserInfo_sendsBearerHeaderAndParsesProfile() = runBlocking {
        val server = MockWebServer()
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setBody(
                    """
                    {
                      "id": "378553343846383617",
                      "username": "lonskiii",
                      "global_name": "Marlon",
                      "avatar": "abc123hash"
                    }
                    """.trimIndent(),
                ),
        )
        server.start()
        try {
            val user = DiscordOAuth.fetchOAuthUserInfo(
                accessToken = "oauth-access-live",
                userInfoUrl = server.url("/users/@me").toString(),
            )
            assertEquals("378553343846383617", user.id)
            assertEquals("lonskiii", user.username)
            assertEquals("Marlon", user.name)
            assertEquals("https://cdn.discordapp.com/avatars/378553343846383617/abc123hash.png", user.avatar)

            val request = server.takeRequest()
            assertEquals("Bearer oauth-access-live", request.getHeader("Authorization"))
        } finally {
            server.shutdown()
        }
    }
}
