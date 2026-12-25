package com.music.bitchord.auth

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/**
 * Non-secret view of the signed-in Qobuz account, safe to observe from UI and
 * [SourceRegistry][com.music.bitchord.data.sources.SourceRegistry].
 *
 * The actual `user_auth_token` and `app_secret` stay inside [AuthStore]
 * (`EncryptedSharedPreferences`) and are never serialized into `SourceConfig`
 * or `AppSettings.exportPrefs()`.
 */
data class QobuzAccountState(
    val isSignedIn: Boolean = false,
    val userId: String? = null,
    val displayName: String? = null,
    val subscriptionLabel: String? = null,
    val canStream: Boolean = true,
    val hasAppCredentials: Boolean = false,
    /** Incremented on every sign-in, sign-out, or session refresh so observers re-probe health. */
    val authRevision: Int = 0,
)

/**
 * Process-wide holder for Qobuz authentication state backed by [AuthStore].
 *
 * Initialized in [BitChordApplication][com.music.bitchord.BitChordApplication]
 * ahead of [SourceRegistry][com.music.bitchord.data.sources.SourceRegistry].
 */
object QobuzAuth {

    @Volatile
    private var store: AuthStore? = null

    private val _state = MutableStateFlow(QobuzAccountState())
    val state: StateFlow<QobuzAccountState> = _state.asStateFlow()

    val isSignedIn: Boolean
        get() = _state.value.isSignedIn

    val userAuthToken: String?
        get() = com.music.bitchord.data.sources.qobuz.QobuzClient.normalizeAuthToken(store?.qobuzUserAuthToken)

    val appId: String?
        get() = store?.qobuzAppId

    val appSecret: String?
        get() = store?.qobuzAppSecret

    fun init(context: Context) {
        val authStore = AuthStore(context.applicationContext)
        store = authStore
        refreshFromStore(authStore, bumpRevision = false)
    }

    fun saveSession(
        userAuthToken: String,
        userId: String?,
        displayName: String?,
        subscriptionLabel: String?,
        canStream: Boolean,
        appId: String? = null,
        appSecret: String? = null,
    ) {
        val authStore = store ?: return
        val cleanToken = com.music.bitchord.data.sources.qobuz.QobuzClient.normalizeAuthToken(userAuthToken) ?: return
        authStore.saveQobuzSession(
            userAuthToken = cleanToken,
            userId = userId,
            displayName = displayName,
            subscriptionLabel = subscriptionLabel,
            canStream = canStream,
            appId = appId,
            appSecret = appSecret,
        )
        refreshFromStore(authStore, bumpRevision = true)
    }

    fun saveAppCredentials(appId: String, appSecret: String) {
        val authStore = store ?: return
        authStore.saveQobuzAppCredentials(appId, appSecret)
        refreshFromStore(authStore, bumpRevision = false)
    }

    /** Refreshes non-secret profile metadata after a health check without triggering a re-probe loop. */
    fun updateProfile(
        userId: String?,
        displayName: String?,
        subscriptionLabel: String?,
        canStream: Boolean,
    ) {
        val authStore = store ?: return
        val token = com.music.bitchord.data.sources.qobuz.QobuzClient.normalizeAuthToken(authStore.qobuzUserAuthToken)
            ?: return
        authStore.saveQobuzSession(
            userAuthToken = token,
            userId = userId ?: authStore.qobuzUserId,
            displayName = displayName ?: authStore.qobuzDisplayName,
            subscriptionLabel = subscriptionLabel ?: authStore.qobuzSubscriptionLabel,
            canStream = canStream,
        )
        refreshFromStore(authStore, bumpRevision = false)
    }

    fun signOut(clearAppCredentials: Boolean = false) {
        store?.clearQobuzSession(clearAppCredentials = clearAppCredentials)
        runCatching { clearQobuzWebSession() }
        _state.update { current ->
            QobuzAccountState(
                isSignedIn = false,
                hasAppCredentials = !clearAppCredentials && !store?.qobuzAppId.isNullOrBlank() && !store?.qobuzAppSecret.isNullOrBlank(),
                authRevision = current.authRevision + 1,
            )
        }
    }

    /** Test hook for JVM unit tests without Android Keystore / SharedPreferences. */
    internal fun setTestState(state: QobuzAccountState) {
        _state.value = state
    }

    private fun refreshFromStore(authStore: AuthStore, bumpRevision: Boolean) {
        val rawToken = authStore.qobuzUserAuthToken
        val token = com.music.bitchord.data.sources.qobuz.QobuzClient.normalizeAuthToken(rawToken)
        if (rawToken != null && token == null) {
            // Auto-heal corrupt placeholder token ("null", "undefined", quotes) saved by an earlier build.
            authStore.clearQobuzSession(clearAppCredentials = false)
        }
        val hasApp = !authStore.qobuzAppId.isNullOrBlank() && !authStore.qobuzAppSecret.isNullOrBlank()
        _state.update { current ->
            QobuzAccountState(
                isSignedIn = !token.isNullOrBlank(),
                userId = if (token != null) authStore.qobuzUserId else null,
                displayName = if (token != null) authStore.qobuzDisplayName else null,
                subscriptionLabel = if (token != null) authStore.qobuzSubscriptionLabel else null,
                canStream = if (token != null) authStore.qobuzCanStream else true,
                hasAppCredentials = hasApp,
                authRevision = if (bumpRevision) current.authRevision + 1 else current.authRevision,
            )
        }
    }
}
