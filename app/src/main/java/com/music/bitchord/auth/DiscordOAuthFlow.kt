package com.music.bitchord.auth

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import com.music.bitchord.data.TrackLog
import com.music.bitchord.data.settings.AppSettings
import com.my.kizzy.rpc.DiscordOAuth
import com.my.kizzy.rpc.DiscordOAuthInvalidGrantException
import com.my.kizzy.rpc.DiscordTokenRefreshResult
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.concurrent.atomic.AtomicLong

enum class DiscordOAuthError {
    NO_BROWSER,
    SIGN_IN_FAILED,
}

/**
 * Manages the Android Discord Social SDK OAuth2 PKCE lifecycle and serializes
 * rotating refresh-token exchanges across the Gateway and `/external-assets`.
 */
object DiscordOAuthFlow {
    private const val CALLBACK_SCHEME = "rechord-auth"
    private const val CALLBACK_HOST = "discord"
    private const val CALLBACK_PATH = "/callback"
    private const val EXPIRY_LEEWAY_MS = 5 * 60_000L
    private const val PENDING_TTL_MS = 15 * 60_000L

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val refreshMutex = Mutex()
    private val exchangeGeneration = AtomicLong(0L)
    @Volatile
    private var exchangeJob: Job? = null

    private val _authorizing = MutableStateFlow(false)
    val authorizing: StateFlow<Boolean> = _authorizing.asStateFlow()

    private val _authError = MutableStateFlow<DiscordOAuthError?>(null)
    val authError: StateFlow<DiscordOAuthError?> = _authError.asStateFlow()

    fun clearError() {
        _authError.value = null
    }

    fun clearPending() {
        exchangeGeneration.incrementAndGet()
        exchangeJob?.cancel()
        exchangeJob = null
        _authorizing.value = false
        AppSettings.clearDiscordOAuthPending()
        _authError.value = null
    }

    fun startLogin(context: Context) {
        exchangeGeneration.incrementAndGet()
        exchangeJob?.cancel()
        exchangeJob = null
        _authorizing.value = false
        _authError.value = null
        val session = DiscordOAuth.createAuthSession()
        AppSettings.saveDiscordOAuthPending(
            codeVerifier = session.codeVerifier,
            state = session.state,
            createdAtMs = System.currentTimeMillis(),
        )
        val viewIntent = Intent(Intent.ACTION_VIEW, Uri.parse(session.authorizeUrl)).apply {
            if (context !is Activity) {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
        }
        try {
            context.startActivity(viewIntent)
        } catch (_: ActivityNotFoundException) {
            AppSettings.clearDiscordOAuthPending()
            _authError.value = DiscordOAuthError.NO_BROWSER
        } catch (_: Exception) {
            AppSettings.clearDiscordOAuthPending()
            _authError.value = DiscordOAuthError.SIGN_IN_FAILED
        }
    }

    /**
     * Handles a `rechord-auth://discord/callback` intent delivered to `MainActivity`.
     * Returns `true` when the intent belonged to Discord OAuth2 (whether accepted or rejected).
     */
    fun handleCallback(intent: Intent?): Boolean {
        val data = intent?.data ?: return false
        if (
            !CALLBACK_SCHEME.equals(data.scheme, ignoreCase = true) ||
            !CALLBACK_HOST.equals(data.host, ignoreCase = true) ||
            data.path != CALLBACK_PATH
        ) {
            return false
        }
        // Consume the URI immediately so configuration changes don't replay a one-time code.
        intent.data = null

        val error = data.getQueryParameter("error")
        val state = data.getQueryParameter("state")
        if (!error.isNullOrBlank()) {
            // Only honor error callbacks whose state matches our pending session so
            // a stray or third-party deep link cannot cancel an in-flight login or
            // inject untrusted text into the UI.
            if (state.isNullOrBlank()) return true
            val matched = AppSettings.consumeDiscordOAuthPendingIfStateMatches(
                returnedState = state,
                nowMs = System.currentTimeMillis(),
                ttlMs = PENDING_TTL_MS,
            ) ?: return true
            if (matched.state.isNotEmpty()) {
                _authError.value = if (error == "access_denied") {
                    null
                } else {
                    DiscordOAuthError.SIGN_IN_FAILED
                }
            }
            return true
        }

        val code = data.getQueryParameter("code")
        if (code.isNullOrBlank() || state.isNullOrBlank()) {
            reportCallbackErrorIfNotConnected()
            return true
        }

        val pending = AppSettings.consumeDiscordOAuthPendingIfStateMatches(
            returnedState = state,
            nowMs = System.currentTimeMillis(),
            ttlMs = PENDING_TTL_MS,
        )
        if (pending == null) {
            reportCallbackErrorIfNotConnected()
            return true
        }

        val generation = exchangeGeneration.incrementAndGet()
        exchangeJob?.cancel()
        _authorizing.value = true
        _authError.value = null
        exchangeJob = scope.launch {
            try {
                val tokens = DiscordOAuth.exchangeCode(
                    code = code,
                    codeVerifier = pending.codeVerifier,
                )
                if (exchangeGeneration.get() != generation) return@launch
                val expiresAtMs = if (tokens.expiresInSec > 0L) {
                    System.currentTimeMillis() + tokens.expiresInSec * 1_000L
                } else {
                    0L
                }
                AppSettings.setDiscordOAuthSession(
                    accessToken = tokens.accessToken,
                    refreshToken = tokens.refreshToken,
                    expiresAtMs = expiresAtMs,
                )
                AppSettings.setDiscordRpcEnabled(true)
                TrackLog.d(
                    "Discord",
                    "OAuth2 sign-in succeeded (expiresIn=${tokens.expiresInSec}s)",
                    about = null,
                )
                runCatching { DiscordOAuth.fetchOAuthUserInfo(tokens.accessToken) }
                    .onSuccess { user ->
                        if (
                            exchangeGeneration.get() == generation &&
                            AppSettings.discordAuthKind.value == AppSettings.DiscordAuthKind.OAUTH &&
                            AppSettings.discordToken.value == tokens.accessToken
                        ) {
                            AppSettings.setDiscordAccount(user.username, user.name, user.avatar)
                        }
                    }
                    .onFailure { err ->
                        if (err is CancellationException) throw err
                        TrackLog.d(
                            "Discord",
                            "OAuth2 user info fetch failed: ${err.javaClass.simpleName}",
                            about = null,
                        )
                    }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (exchangeGeneration.get() != generation) return@launch
                TrackLog.d(
                    "Discord",
                    "OAuth2 code exchange failed: ${e.javaClass.simpleName}",
                    about = null,
                )
                _authError.value = DiscordOAuthError.SIGN_IN_FAILED
            } finally {
                if (exchangeGeneration.get() == generation) {
                    _authorizing.value = false
                }
            }
        }
        return true
    }

    private fun reportCallbackErrorIfNotConnected() {
        if (AppSettings.discordAuthKind.value != AppSettings.DiscordAuthKind.OAUTH && !_authorizing.value) {
            _authError.value = DiscordOAuthError.SIGN_IN_FAILED
        }
    }

    /**
     * Returns a non-expired OAuth2 access token, refreshing proactively when
     * within [EXPIRY_LEEWAY_MS] of expiry or when the stored access token is blank.
     */
    suspend fun ensureFreshAccessToken(): String? {
        if (AppSettings.discordAuthKind.value != AppSettings.DiscordAuthKind.OAUTH) return null
        val current = AppSettings.discordToken.value
        val expiresAt = AppSettings.discordOAuthExpiresAtMs.value
        if (
            current.isNotBlank() &&
            (expiresAt <= 0L || System.currentTimeMillis() + EXPIRY_LEEWAY_MS < expiresAt)
        ) {
            return current
        }
        return (refreshAccessToken(failedToken = current) as? DiscordTokenRefreshResult.Refreshed)?.accessToken
    }

    /**
     * Serializes refresh-token exchanges with [refreshMutex]. If another caller
     * already rotated past [failedToken] while we waited, returns the fresh
     * token directly without double-consuming Discord's single-use refresh token.
     */
    suspend fun refreshAccessToken(failedToken: String): DiscordTokenRefreshResult = refreshMutex.withLock {
        if (AppSettings.discordAuthKind.value != AppSettings.DiscordAuthKind.OAUTH) {
            return@withLock DiscordTokenRefreshResult.Revoked
        }
        val current = AppSettings.discordToken.value
        val currentExpires = AppSettings.discordOAuthExpiresAtMs.value
        if (
            current.isNotBlank() &&
            current != failedToken &&
            (currentExpires <= 0L || System.currentTimeMillis() + EXPIRY_LEEWAY_MS < currentExpires)
        ) {
            return@withLock DiscordTokenRefreshResult.Refreshed(current)
        }
        val refreshToken = AppSettings.getDiscordOAuthRefreshToken()?.takeIf { it.isNotBlank() }
        if (refreshToken == null) {
            AppSettings.discordSessionExpired.value = true
            return@withLock DiscordTokenRefreshResult.Revoked
        }
        try {
            val tokens = DiscordOAuth.refreshAccessToken(refreshToken)
            val expiresAtMs = if (tokens.expiresInSec > 0L) {
                System.currentTimeMillis() + tokens.expiresInSec * 1_000L
            } else {
                0L
            }
            val applied = AppSettings.updateDiscordOAuthTokensInPlace(
                accessToken = tokens.accessToken,
                refreshToken = tokens.refreshToken,
                expiresAtMs = expiresAtMs,
            )
            if (!applied) return@withLock DiscordTokenRefreshResult.Revoked
            TrackLog.d(
                "Discord",
                "OAuth2 token refreshed (expiresIn=${tokens.expiresInSec}s)",
                about = null,
            )
            DiscordTokenRefreshResult.Refreshed(tokens.accessToken)
        } catch (e: CancellationException) {
            throw e
        } catch (_: DiscordOAuthInvalidGrantException) {
            TrackLog.d(
                "Discord",
                "OAuth2 refresh grant revoked; marking session expired",
                about = null,
            )
            if (AppSettings.discordAuthKind.value == AppSettings.DiscordAuthKind.OAUTH) {
                AppSettings.discordSessionExpired.value = true
            }
            DiscordTokenRefreshResult.Revoked
        } catch (e: Exception) {
            TrackLog.d(
                "Discord",
                "OAuth2 refresh transient error: ${e.javaClass.simpleName}",
                about = null,
            )
            DiscordTokenRefreshResult.TransientFailure
        }
    }
}
