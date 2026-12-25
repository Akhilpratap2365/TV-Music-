package com.music.bitchord

import com.music.bitchord.auth.extractDiscordTokenCandidates
import com.music.bitchord.auth.isAllowedDiscordWebUrl
import com.music.bitchord.auth.isDiscordLoginUrl
import com.music.bitchord.auth.isDiscordTokenShape
import com.music.bitchord.auth.isSignedInDiscordUrl
import com.music.bitchord.auth.normalizeDiscordToken
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DiscordWebViewGuardTest {

    @Test
    fun `only Discord hosts may navigate`() {
        assertTrue(isAllowedDiscordWebUrl("https://discord.com/login"))
        assertTrue(isAllowedDiscordWebUrl("https://canary.discord.com/channels/@me"))
        assertFalse(isAllowedDiscordWebUrl("https://discord.com.evil.example/"))
        assertFalse(isAllowedDiscordWebUrl("javascript:alert(1)"))
        assertFalse(isAllowedDiscordWebUrl(null))
    }

    @Test
    fun `signed-in URL check excludes login and verification routes`() {
        assertTrue(isSignedInDiscordUrl("https://discord.com/app"))
        assertTrue(isSignedInDiscordUrl("https://discord.com/channels/@me"))
        assertTrue(isSignedInDiscordUrl("https://ptb.discord.com/channels/123/456"))
        assertFalse(isSignedInDiscordUrl("https://discord.com/login"))
        assertFalse(isSignedInDiscordUrl("https://discord.com/register"))
        assertFalse(isSignedInDiscordUrl("https://discord.com/verify"))
        assertFalse(isSignedInDiscordUrl("https://discord.com/mfa"))
        assertFalse(isSignedInDiscordUrl("https://discord.com/oauth2/authorize"))
        assertFalse(isSignedInDiscordUrl("https://discord.com/"))
        assertFalse(isSignedInDiscordUrl("https://evil.example/channels/@me"))
    }

    @Test
    fun `accepts standard 3-part tokens and 2FA mfa tokens while rejecting junk`() {
        val standard = "MTA" + "x".repeat(40) + ".Gaaa." + "y".repeat(40)
        val mfaToken = "mfa." + "z".repeat(84)
        assertTrue(isDiscordTokenShape(standard))
        assertTrue(isDiscordTokenShape("\"$standard\""))
        assertTrue(isDiscordTokenShape(mfaToken))
        assertTrue(isDiscordTokenShape("\"$mfaToken\""))
        assertEquals(mfaToken, normalizeDiscordToken("  \"$mfaToken\"  "))
        assertFalse(isDiscordTokenShape("hello"))
        assertFalse(isDiscordTokenShape("<html>"))
        assertFalse(isDiscordTokenShape("mfa.short"))
        assertFalse(isDiscordTokenShape("mfa." + "a".repeat(20) + "." + "b".repeat(30)))
        assertFalse(isDiscordTokenShape("a..b" + "c".repeat(60)))
        assertFalse(isDiscordTokenShape("token with spaces " + "x".repeat(50)))
    }

    @Test
    fun `extracts distinct token candidates and identifies login routes`() {
        val standard = "MTA" + "x".repeat(40) + ".Gaaa." + "y".repeat(40)
        val mfaToken = "mfa." + "z".repeat(84)
        val payload = "  \"$standard\" \nnull\nnot-a-token\n$mfaToken\n$standard\n"
        assertEquals(listOf(standard, mfaToken), extractDiscordTokenCandidates(payload))
        assertTrue(extractDiscordTokenCandidates("undefined\n\nhello").isEmpty())

        assertTrue(isDiscordLoginUrl("https://discord.com/login"))
        assertTrue(isDiscordLoginUrl("https://discord.com/login?redirect_to=%2Fapp"))
        assertFalse(isDiscordLoginUrl("https://discord.com/channels/@me"))
        assertFalse(isDiscordLoginUrl("https://discord.com/mfa"))
        assertFalse(isDiscordLoginUrl("https://evil.example/login"))
    }
}
