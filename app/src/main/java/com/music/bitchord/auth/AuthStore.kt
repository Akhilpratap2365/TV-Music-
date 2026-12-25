package com.music.bitchord.auth

import android.content.Context
import android.content.SharedPreferences
import java.security.MessageDigest

data class DiscordOAuthPending(
    val codeVerifier: String,
    val state: String,
    val createdAtMs: Long,
)

/**
 * Encrypted-at-rest storage for credentials.
 *
 * Two live here: the YouTube Music session cookie, and — if the user turns on
 * the Discord integration — that account's own bearer token. Neither is a
 * password: the Google one is typed into accounts.google.com inside a WebView,
 * and the Discord one is read out of a completed login session. But both grant
 * full access to their account, so they don't go in the plain prefs the
 * scrobbler tokens use.
 *
 * A restored file whose keyset this device can't unwrap is recreated, and a
 * Keystore that can't be used at all degrades to plain prefs rather than
 * crashing on launch; see [EncryptedPrefs]. Kept out of backups for the first
 * reason, in backup_rules.xml and data_extraction_rules.xml.
 */
class AuthStore(context: Context) {

    private val prefs: SharedPreferences =
        EncryptedPrefs.open(context, "bitchord_auth", "bitchord_auth_plain")

    private val transitionJournal = AccountTransitionJournal(
        fromKey = KEY_PENDING_TRANSITION_FROM,
        toKey = KEY_PENDING_TRANSITION_TO,
        startedKey = KEY_TRANSITION_STARTED_AT,
        readString = { prefs.getString(it, null) },
        writeString = { key, value ->
            prefs.edit().apply {
                if (value == null) remove(key) else putString(key, value)
            }.apply()
        },
        readLong = { prefs.getLong(it, 0L) },
        writeLong = { key, value -> prefs.edit().putLong(key, value).apply() },
    )

    var cookie: String?
        get() = prefs.getString(KEY_COOKIE, null)
        set(value) = prefs.edit().putString(KEY_COOKIE, value).apply()

    /**
     * The durable account registry. Credentials remain in this encrypted store;
     * the old single-cookie entry is migrated lazily so an update never logs a
     * listener out.
     */
    var sessions: List<GoogleAccountSession>
        get() {
            val saved = sessionsFromJson(prefs.getString(KEY_SESSIONS, null))
            if (saved.isNotEmpty()) return saved
            val legacy = cookie ?: return emptyList()
            val profile = YouTubeProfile(
                profileId = profileId(channelPageId, channelDataSyncId, channelName ?: "Personal"),
                name = channelName ?: "Personal",
                pageId = channelPageId,
                dataSyncId = channelDataSyncId,
                authUser = channelAuthUser,
                isBrandAccount = channelPageId != null,
            )
            val migrated = GoogleAccountSession(
                accountId = sessionId(legacy, channelDataSyncId), cookie = legacy,
                profiles = listOf(profile), activeProfileId = profile.profileId,
            )
            return listOf(migrated).also {
                replaceSessions(it)
                if (activeAccountId == null) {
                    select(migrated.accountId, profile.profileId)
                }
            }
        }
        set(value) = replaceSessions(value)

    var activeAccountId: String?
        get() = prefs.getString(KEY_ACTIVE_ACCOUNT, null)
        set(value) = prefs.edit().putString(KEY_ACTIVE_ACCOUNT, value).apply()

    var activeProfileId: String?
        get() = prefs.getString(KEY_ACTIVE_PROFILE, null)
        set(value) = prefs.edit().putString(KEY_ACTIVE_PROFILE, value).apply()

    val activeSession: GoogleAccountSession?
        get() = sessions.firstOrNull { it.accountId == activeAccountId }
            ?: sessions.firstOrNull()

    /** Effective profile id for the active session, healing legacy or placeholder-null prefs. */
    val resolvedActiveProfileId: String?
        get() = activeProfileId
            ?: activeSession?.activeProfileId
            ?: activeSession?.profiles?.firstOrNull()?.profileId

    fun replaceSessions(value: List<GoogleAccountSession>) {
        prefs.edit().putString(KEY_SESSIONS, value.toJson()).apply()
    }

    fun upsertSession(session: GoogleAccountSession, activate: Boolean = true) {
        val existing = sessions
        val index = existing.indexOfFirst { it.accountId == session.accountId }
        val next = if (index >= 0) {
            existing.toMutableList().also { it[index] = session }
        } else {
            existing + session
        }
        replaceSessions(next)
        if (activate) select(session.accountId, session.activeProfileId)
    }

    fun select(accountId: String, profileId: String?) {
        activeAccountId = accountId
        activeProfileId = profileId
    }

    fun removeAccount(accountId: String): GoogleAccountSession? {
        val remaining = sessions.filterNot { it.accountId == accountId }
        replaceSessions(remaining)
        val fallback = remaining.firstOrNull()
        select(fallback?.accountId.orEmpty(), fallback?.activeProfileId)
        prefs.edit().putString(KEY_COOKIE, fallback?.cookie).apply()
        BrowserSession.clearGoogleCookies()
        return fallback
    }

    val isSignedIn: Boolean
        get() = activeSession?.cookie?.let { hasApiSid(it) } == true

    /** The Discord account's legacy user token. See DiscordRPC. */
    var discordToken: String?
        get() = prefs.getString(KEY_DISCORD_TOKEN, null)
        set(value) = prefs.edit().putString(KEY_DISCORD_TOKEN, value).apply()

    /** Official Discord Social SDK OAuth2 Bearer access token. */
    var discordOAuthAccessToken: String?
        get() = prefs.getString(KEY_DISCORD_OAUTH_ACCESS_TOKEN, null)
        set(value) = prefs.edit().apply {
            if (value.isNullOrEmpty()) remove(KEY_DISCORD_OAUTH_ACCESS_TOKEN)
            else putString(KEY_DISCORD_OAUTH_ACCESS_TOKEN, value)
        }.apply()

    /** Official Discord Social SDK OAuth2 rotating refresh token. */
    var discordOAuthRefreshToken: String?
        get() = prefs.getString(KEY_DISCORD_OAUTH_REFRESH_TOKEN, null)
        set(value) = prefs.edit().apply {
            if (value.isNullOrEmpty()) remove(KEY_DISCORD_OAUTH_REFRESH_TOKEN)
            else putString(KEY_DISCORD_OAUTH_REFRESH_TOKEN, value)
        }.apply()

    /** Wall-clock epoch millis when [discordOAuthAccessToken] expires (0 if unknown). */
    var discordOAuthExpiresAtMs: Long
        get() = prefs.getLong(KEY_DISCORD_OAUTH_EXPIRES_AT_MS, 0L)
        set(value) = prefs.edit().apply {
            if (value <= 0L) remove(KEY_DISCORD_OAUTH_EXPIRES_AT_MS)
            else putLong(KEY_DISCORD_OAUTH_EXPIRES_AT_MS, value)
        }.apply()

    fun saveDiscordOAuthSession(accessToken: String, refreshToken: String?, expiresAtMs: Long) {
        // Synchronous commit(): Discord rotates single-use refresh tokens on every
        // refresh response, so the new token must reach disk before returning.
        prefs.edit().apply {
            putString(KEY_DISCORD_OAUTH_ACCESS_TOKEN, accessToken)
            if (refreshToken.isNullOrEmpty()) remove(KEY_DISCORD_OAUTH_REFRESH_TOKEN)
            else putString(KEY_DISCORD_OAUTH_REFRESH_TOKEN, refreshToken)
            if (expiresAtMs <= 0L) remove(KEY_DISCORD_OAUTH_EXPIRES_AT_MS)
            else putLong(KEY_DISCORD_OAUTH_EXPIRES_AT_MS, expiresAtMs)
        }.commit()
    }

    fun clearDiscordOAuth() {
        prefs.edit()
            .remove(KEY_DISCORD_OAUTH_ACCESS_TOKEN)
            .remove(KEY_DISCORD_OAUTH_REFRESH_TOKEN)
            .remove(KEY_DISCORD_OAUTH_EXPIRES_AT_MS)
            .remove(KEY_DISCORD_OAUTH_PENDING_VERIFIER)
            .remove(KEY_DISCORD_OAUTH_PENDING_STATE)
            .remove(KEY_DISCORD_OAUTH_PENDING_CREATED_AT)
            .commit()
    }

    fun saveDiscordOAuthPending(codeVerifier: String, state: String, createdAtMs: Long) {
        prefs.edit()
            .putString(KEY_DISCORD_OAUTH_PENDING_VERIFIER, codeVerifier)
            .putString(KEY_DISCORD_OAUTH_PENDING_STATE, state)
            .putLong(KEY_DISCORD_OAUTH_PENDING_CREATED_AT, createdAtMs)
            .apply()
    }

    fun clearDiscordOAuthPending() {
        prefs.edit()
            .remove(KEY_DISCORD_OAUTH_PENDING_VERIFIER)
            .remove(KEY_DISCORD_OAUTH_PENDING_STATE)
            .remove(KEY_DISCORD_OAUTH_PENDING_CREATED_AT)
            .apply()
    }

    /**
     * Validates [returnedState] in constant time against the pending PKCE
     * session and consumes it atomically when valid and within [ttlMs].
     * A mismatched state leaves a fresh pending session intact so a stray
     * deep-link cannot cancel an in-flight login.
     */
    @Synchronized
    fun consumeDiscordOAuthPendingIfStateMatches(
        returnedState: String,
        nowMs: Long,
        ttlMs: Long,
    ): DiscordOAuthPending? {
        val verifier = prefs.getString(KEY_DISCORD_OAUTH_PENDING_VERIFIER, null)
        val expectedState = prefs.getString(KEY_DISCORD_OAUTH_PENDING_STATE, null)
        val createdAt = prefs.getLong(KEY_DISCORD_OAUTH_PENDING_CREATED_AT, 0L)
        if (verifier.isNullOrBlank() || expectedState.isNullOrBlank() || createdAt <= 0L) {
            clearDiscordOAuthPending()
            return null
        }
        val ageMs = nowMs - createdAt
        if (ageMs < 0L || ageMs > ttlMs) {
            clearDiscordOAuthPending()
            return null
        }
        val matches = MessageDigest.isEqual(
            expectedState.toByteArray(Charsets.UTF_8),
            returnedState.toByteArray(Charsets.UTF_8),
        )
        if (!matches) return null
        clearDiscordOAuthPending()
        return DiscordOAuthPending(
            codeVerifier = verifier,
            state = expectedState,
            createdAtMs = createdAt,
        )
    }

    /**
     * A credential that belongs to a setting: a scrobbler session key, the
     * Spotify session cookie, a lyrics API key. Kept here, beside the other
     * credentials, rather than in the settings file — that file goes into
     * Android's Auto Backup, and this one never does. Prefixed so a settings
     * key can never collide with one of this store's own.
     */
    fun settingSecret(key: String): String? = prefs.getString(SETTING_PREFIX + key, null)

    fun setSettingSecret(key: String, value: String?) {
        prefs.edit().apply {
            if (value.isNullOrEmpty()) remove(SETTING_PREFIX + key) else putString(SETTING_PREFIX + key, value)
        }.apply()
    }

    fun hasSettingSecret(key: String): Boolean = prefs.contains(SETTING_PREFIX + key)

    /**
     * The WebDAV server password. Encrypted like every other credential here:
     * a backup export carries the server URL and username in plain prefs, but
     * never this.
     */
    var webdavPassword: String?
        get() = prefs.getString(KEY_WEBDAV_PASSWORD, null)
        set(value) = prefs.edit().putString(KEY_WEBDAV_PASSWORD, value).apply()

    /**
     * The SMB share password. Encrypted like every other credential here:
     * exports carry the server, share and username in plain prefs, but never
     * this.
     */
    var smbPassword: String?
        get() = prefs.getString(KEY_SMB_PASSWORD, null)
        set(value) = prefs.edit().putString(KEY_SMB_PASSWORD, value).apply()

    /**
     * The Jellyfin session access token. Encrypted like every other credential
     * here: exports carry the server URL and username in plain prefs, never this.
     */
    var jellyfinToken: String?
        get() = prefs.getString(KEY_JELLYFIN_TOKEN, null)
        set(value) = prefs.edit().putString(KEY_JELLYFIN_TOKEN, value).apply()

    /**
     * Normalized `host:port` origin that [jellyfinToken] was issued for.
     * Checked before publishing so a backup import replacing `jellyfin_url`
     * never sends the old server's token to a different server.
     */
    var jellyfinTokenOrigin: String?
        get() = prefs.getString(KEY_JELLYFIN_TOKEN_ORIGIN, null)
        set(value) = prefs.edit().putString(KEY_JELLYFIN_TOKEN_ORIGIN, value).apply()

    /**
     * The channel the listener chose to act as, if they chose one.
     *
     * Stored beside the cookie rather than in the plain settings because it is
     * only meaningful with that cookie and must not outlive it: a `dataSyncId`
     * from one login, replayed under another, is answered with 401 on every
     * request. [signOut] and [onNewSession] both clear it for that reason.
     *
     * A null [channelPageId] with a [channelDataSyncId] set is a real state,
     * not an absent one — it is the account's own channel, deliberately chosen
     * over a brand channel the web player would otherwise default to.
     */
    val channelPageId: String? get() = prefs.getString(KEY_CHANNEL_PAGE_ID, null)
    val channelDataSyncId: String? get() = prefs.getString(KEY_CHANNEL_DATASYNC_ID, null)

    /** The chosen channel's display name, for the settings row. */
    val channelName: String? get() = prefs.getString(KEY_CHANNEL_NAME, null)

    /** Which Google account in the jar it belongs to; null means "as the shell says". */
    val channelAuthUser: String? get() = prefs.getString(KEY_CHANNEL_AUTH_USER, null)

    fun selectChannel(
        pageId: String?,
        dataSyncId: String?,
        name: String?,
        authUser: String? = null,
    ) = prefs.edit()
        .putString(KEY_CHANNEL_PAGE_ID, pageId)
        .putString(KEY_CHANNEL_DATASYNC_ID, dataSyncId)
        .putString(KEY_CHANNEL_NAME, name)
        .putString(KEY_CHANNEL_AUTH_USER, authUser)
        .apply()

    /**
     * The chosen channel's name, once something knows it.
     *
     * Separate from [selectChannel] because the two are learned at different
     * times: a channel picked in the in-app browser is identified by ids the
     * moment it is picked, and named only after the next account fetch comes
     * back to say what it is called.
     */
    fun setChannelName(name: String?) =
        prefs.edit().putString(KEY_CHANNEL_NAME, name).apply()

    /** Back to whichever channel YouTube Music serves by default. */
    fun clearChannel() = prefs.edit()
        .remove(KEY_CHANNEL_PAGE_ID)
        .remove(KEY_CHANNEL_DATASYNC_ID)
        .remove(KEY_CHANNEL_NAME)
        .remove(KEY_CHANNEL_AUTH_USER)
        .apply()

    /**
     * A fresh login lands here. The cookie is new, so any channel chosen under
     * the old one names an identity this session cannot act as.
     */
    fun onNewSession(cookie: String) {
        this.cookie = cookie
        clearChannel()
    }

    /**
     * Signs out of YouTube Music only — the Discord login is a separate account.
     */
    /**
     * Persisted account-transition state.
     *
     * An account switch is not instantaneous: detaching the old account's
     * session, clearing its WebView state and activating the new one are separate
     * steps, and the process can die between them. Recording which transition is
     * in flight lets the next launch finish or roll it back instead of leaving
     * two accounts' state interleaved in the shared session.
     *
     * Stored in the same encrypted prefs as the credentials, so it cannot be
     * tampered with independently of them.
     */
    fun beginTransition(from: String?, to: String) = transitionJournal.begin(from, to)

    fun clearTransition() = transitionJournal.clear()

    fun hasPendingTransition(): Boolean = transitionJournal.hasPending()

    fun pendingTransition(): AccountTransition? = transitionJournal.pending()

    fun signOut() {
        prefs.edit().remove(KEY_COOKIE).remove(KEY_SESSIONS)
            .remove(KEY_ACTIVE_ACCOUNT).remove(KEY_ACTIVE_PROFILE).apply()
        clearChannel()
        clearTransition()
        // The in-app browser keeps its own copy of the Google login, and a
        // sign-out that leaves it in place is not one: the next sign-in is
        // waved straight through as the account just signed out of, with no
        // opportunity to choose another. See [BrowserSession].
        BrowserSession.clearGoogleCookies()
    }

    // ── Qobuz account & web-bundle credentials ──────────────────────────

    var qobuzUserAuthToken: String?
        get() = prefs.getString(KEY_QOBUZ_USER_AUTH_TOKEN, null)?.takeIf { it.isNotBlank() }
        set(value) = prefs.edit().apply {
            if (value.isNullOrBlank()) remove(KEY_QOBUZ_USER_AUTH_TOKEN)
            else putString(KEY_QOBUZ_USER_AUTH_TOKEN, value.trim())
        }.apply()

    var qobuzUserId: String?
        get() = prefs.getString(KEY_QOBUZ_USER_ID, null)?.takeIf { it.isNotBlank() }
        set(value) = prefs.edit().apply {
            if (value.isNullOrBlank()) remove(KEY_QOBUZ_USER_ID)
            else putString(KEY_QOBUZ_USER_ID, value.trim())
        }.apply()

    var qobuzDisplayName: String?
        get() = prefs.getString(KEY_QOBUZ_DISPLAY_NAME, null)?.takeIf { it.isNotBlank() }
        set(value) = prefs.edit().apply {
            if (value.isNullOrBlank()) remove(KEY_QOBUZ_DISPLAY_NAME)
            else putString(KEY_QOBUZ_DISPLAY_NAME, value.trim())
        }.apply()

    var qobuzSubscriptionLabel: String?
        get() = prefs.getString(KEY_QOBUZ_SUBSCRIPTION_LABEL, null)?.takeIf { it.isNotBlank() }
        set(value) = prefs.edit().apply {
            if (value.isNullOrBlank()) remove(KEY_QOBUZ_SUBSCRIPTION_LABEL)
            else putString(KEY_QOBUZ_SUBSCRIPTION_LABEL, value.trim())
        }.apply()

    var qobuzCanStream: Boolean
        get() = prefs.getBoolean(KEY_QOBUZ_CAN_STREAM, true)
        set(value) = prefs.edit().putBoolean(KEY_QOBUZ_CAN_STREAM, value).apply()

    var qobuzAppId: String?
        get() = prefs.getString(KEY_QOBUZ_APP_ID, null)?.takeIf { it.isNotBlank() }
        set(value) = prefs.edit().apply {
            if (value.isNullOrBlank()) remove(KEY_QOBUZ_APP_ID)
            else putString(KEY_QOBUZ_APP_ID, value.trim())
        }.apply()

    var qobuzAppSecret: String?
        get() = prefs.getString(KEY_QOBUZ_APP_SECRET, null)?.takeIf { it.isNotBlank() }
        set(value) = prefs.edit().apply {
            if (value.isNullOrBlank()) remove(KEY_QOBUZ_APP_SECRET)
            else putString(KEY_QOBUZ_APP_SECRET, value.trim())
        }.apply()

    fun saveQobuzSession(
        userAuthToken: String,
        userId: String?,
        displayName: String?,
        subscriptionLabel: String?,
        canStream: Boolean,
        appId: String? = null,
        appSecret: String? = null,
    ) {
        prefs.edit().apply {
            putString(KEY_QOBUZ_USER_AUTH_TOKEN, userAuthToken.trim())
            if (userId.isNullOrBlank()) remove(KEY_QOBUZ_USER_ID) else putString(KEY_QOBUZ_USER_ID, userId.trim())
            if (displayName.isNullOrBlank()) remove(KEY_QOBUZ_DISPLAY_NAME) else putString(KEY_QOBUZ_DISPLAY_NAME, displayName.trim())
            if (subscriptionLabel.isNullOrBlank()) remove(KEY_QOBUZ_SUBSCRIPTION_LABEL) else putString(KEY_QOBUZ_SUBSCRIPTION_LABEL, subscriptionLabel.trim())
            putBoolean(KEY_QOBUZ_CAN_STREAM, canStream)
            if (!appId.isNullOrBlank()) putString(KEY_QOBUZ_APP_ID, appId.trim())
            if (!appSecret.isNullOrBlank()) putString(KEY_QOBUZ_APP_SECRET, appSecret.trim())
        }.apply()
    }

    fun saveQobuzAppCredentials(appId: String, appSecret: String) {
        prefs.edit()
            .putString(KEY_QOBUZ_APP_ID, appId.trim())
            .putString(KEY_QOBUZ_APP_SECRET, appSecret.trim())
            .apply()
    }

    fun clearQobuzSession(clearAppCredentials: Boolean = false) {
        prefs.edit().apply {
            remove(KEY_QOBUZ_USER_AUTH_TOKEN)
            remove(KEY_QOBUZ_USER_ID)
            remove(KEY_QOBUZ_DISPLAY_NAME)
            remove(KEY_QOBUZ_SUBSCRIPTION_LABEL)
            remove(KEY_QOBUZ_CAN_STREAM)
            if (clearAppCredentials) {
                remove(KEY_QOBUZ_APP_ID)
                remove(KEY_QOBUZ_APP_SECRET)
            }
        }.apply()
    }

    companion object {
        /**
         * Whether a cookie header carries a secret Innertube requests can be
         * signed with.
         *
         * Matched on the cookie *name*, which reads as pedantry and is not. The
         * test used to be `cookie.contains("SAPISID")`, and `__Secure-3PAPISID`
         * contains "SAPISID" — so a jar holding only the `__Secure-` forms, which
         * is what a partitioned-cookie login produces, passed a check for a
         * cookie it did not have. The app then declared itself signed in and made
         * every request unsigned, which Google answers as a stranger. Library
         * reads degraded quietly and history was never written at all.
         */
        fun hasApiSid(cookieHeader: String): Boolean =
            cookieHeader.split(';').any { entry ->
                val name = entry.substringBefore('=').trim()
                val value = entry.substringAfter('=', "").trim()
                name in API_SID_NAMES && value.isNotEmpty()
            }

        private val API_SID_NAMES =
            setOf("SAPISID", "__Secure-3PAPISID", "__Secure-1PAPISID")

        private const val KEY_COOKIE = "cookie"
        private const val KEY_SESSIONS = "google_account_sessions_v2"
        private const val KEY_ACTIVE_ACCOUNT = "active_google_account_id_v2"
        private const val KEY_ACTIVE_PROFILE = "active_youtube_profile_id_v2"
        private const val KEY_CHANNEL_PAGE_ID = "channel_page_id"
        private const val KEY_CHANNEL_DATASYNC_ID = "channel_datasync_id"
        private const val KEY_CHANNEL_NAME = "channel_name"
        private const val KEY_CHANNEL_AUTH_USER = "channel_auth_user"
        private const val KEY_PENDING_TRANSITION_FROM = "pending_transition_from"
        private const val KEY_PENDING_TRANSITION_TO = "pending_transition_to"
        private const val KEY_TRANSITION_STARTED_AT = "transition_started_at"
        private const val KEY_DISCORD_TOKEN = "discord_token"
        private const val KEY_DISCORD_OAUTH_ACCESS_TOKEN = "discord_oauth_access_token"
        private const val KEY_DISCORD_OAUTH_REFRESH_TOKEN = "discord_oauth_refresh_token"
        private const val KEY_DISCORD_OAUTH_EXPIRES_AT_MS = "discord_oauth_expires_at_ms"
        private const val KEY_DISCORD_OAUTH_PENDING_VERIFIER = "discord_oauth_pending_verifier"
        private const val KEY_DISCORD_OAUTH_PENDING_STATE = "discord_oauth_pending_state"
        private const val KEY_DISCORD_OAUTH_PENDING_CREATED_AT = "discord_oauth_pending_created_at"
        private const val KEY_WEBDAV_PASSWORD = "webdav_password"
        private const val KEY_SMB_PASSWORD = "smb_password"
        private const val KEY_JELLYFIN_TOKEN = "jellyfin_token"
        private const val KEY_JELLYFIN_TOKEN_ORIGIN = "jellyfin_token_origin"
        private const val KEY_QOBUZ_USER_AUTH_TOKEN = "qobuz_user_auth_token"
        private const val KEY_QOBUZ_USER_ID = "qobuz_user_id"
        private const val KEY_QOBUZ_DISPLAY_NAME = "qobuz_display_name"
        private const val KEY_QOBUZ_SUBSCRIPTION_LABEL = "qobuz_subscription_label"
        private const val KEY_QOBUZ_CAN_STREAM = "qobuz_can_stream"
        private const val KEY_QOBUZ_APP_ID = "qobuz_app_id"
        private const val KEY_QOBUZ_APP_SECRET = "qobuz_app_secret"
        private const val SETTING_PREFIX = "setting."
    }
}
