package com.music.bitchord.data.jellyfin

import com.music.bitchord.data.model.Song
import com.music.bitchord.data.settings.AppSettings
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * Jellyfin library exposed as [Song] rows, shaped like the on-device, WebDAV,
 * and SMB libraries so the same Songs / Artists / Albums view can draw it.
 *
 * Errors (offline, timeout, 401 session expired) are never cached.
 */
object JellyfinRepository {

    private val sessionScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val sessionMutex = Mutex()

    fun isConfigured(): Boolean = JellyfinConfig.isConfigured(
        url = AppSettings.jellyfinUrl.value,
        userId = AppSettings.jellyfinUserId.value,
        token = AppSettings.jellyfinToken.value,
    )

    suspend fun getSongs(): List<Song> {
        val url = AppSettings.jellyfinUrl.value
        val userId = AppSettings.jellyfinUserId.value
        val token = AppSettings.jellyfinToken.value
        if (!JellyfinConfig.isConfigured(url, userId, token)) return emptyList()
        return JellyfinClient.listAudioSongs(
            baseUrl = url,
            userId = userId,
            token = token,
            deviceId = AppSettings.jellyfinDeviceId.value,
        ).getOrThrow()
    }

    suspend fun checkSavedConnection(): Result<Unit> {
        val url = AppSettings.jellyfinUrl.value
        val userId = AppSettings.jellyfinUserId.value
        val token = AppSettings.jellyfinToken.value
        if (!JellyfinConfig.isConfigured(url, userId, token)) {
            return Result.failure(IllegalStateException("Not configured"))
        }
        return JellyfinClient.checkConnection(
            baseUrl = url,
            userId = userId,
            token = token,
            deviceId = AppSettings.jellyfinDeviceId.value,
        )
    }

    suspend fun testConnection(
        url: String,
        username: String,
        password: String,
    ): Result<Unit> {
        val cleanUrl = url.trim()
        val cleanUser = username.trim()
        // Use a dedicated test device ID so authenticating for a connection test
        // never revokes the user's active saved session on Jellyfin servers that
        // enforce one token per (user, deviceId).
        val testDeviceId = "${AppSettings.jellyfinDeviceId.value}-test"
        return if (cleanUser.isBlank() && password.isBlank()) {
            JellyfinClient.ping(cleanUrl).map { Unit }
        } else {
            val session = JellyfinClient.authenticateByName(cleanUrl, cleanUser, password, testDeviceId)
                .getOrElse { return Result.failure(it) }
            // Best-effort cleanup of the temporary test session.
            JellyfinClient.logout(cleanUrl, session.accessToken, testDeviceId)
            Result.success(Unit)
        }
    }

    suspend fun signInAndSave(
        url: String,
        username: String,
        password: String,
    ): Result<Unit> = sessionMutex.withLock {
        withContext(Dispatchers.IO) {
            val cleanUrl = JellyfinConfig.normalizeUrl(url)
            val cleanUser = username.trim()
            val deviceId = AppSettings.jellyfinDeviceId.value
            val session = JellyfinClient.authenticateByName(cleanUrl, cleanUser, password, deviceId)
                .getOrElse { return@withContext Result.failure(it) }
            val previousUrl = AppSettings.jellyfinUrl.value
            val previousToken = AppSettings.jellyfinToken.value
            AppSettings.saveJellyfinSession(
                url = cleanUrl,
                username = session.userName,
                userId = session.userId,
                token = session.accessToken,
            )
            if (previousUrl.isNotBlank() && previousToken.isNotBlank() && previousToken != session.accessToken) {
                JellyfinClient.logout(previousUrl, previousToken, deviceId)
            }
            Result.success(Unit)
        }
    }

    suspend fun disconnect() {
        sessionScope.async {
            sessionMutex.withLock {
                val url = AppSettings.jellyfinUrl.value
                val token = AppSettings.jellyfinToken.value
                val deviceId = AppSettings.jellyfinDeviceId.value
                AppSettings.clearJellyfin()
                if (url.isNotBlank() && token.isNotBlank()) {
                    JellyfinClient.logout(url, token, deviceId)
                }
            }
        }.await()
    }
}
