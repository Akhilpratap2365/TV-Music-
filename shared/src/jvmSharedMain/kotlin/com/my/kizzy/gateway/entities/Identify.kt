package com.my.kizzy.gateway.entities

import com.my.kizzy.gateway.entities.presence.Presence
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
data class Identify(
    @SerialName("capabilities")
    val capabilities: Int,
    @SerialName("compress")
    val compress: Boolean,
    @SerialName("properties")
    val properties: Properties,
    @SerialName("client_state")
    val clientState: ClientState = ClientState(),
    @SerialName("presence")
    val presence: Presence? = null,
    @SerialName("token")
    val token: String,
) {
    companion object {
        const val DEFAULT_CAPABILITIES = 16381

        fun String.toIdentifyPayload(
            properties: Properties,
            status: String = "online",
        ) = Identify(
            capabilities = DEFAULT_CAPABILITIES,
            compress = false,
            properties = properties,
            presence = Presence(
                status = status,
                since = 0,
                activities = emptyList(),
                afk = false,
            ),
            token = this,
        )

        fun String.toIdentifyPayload(
            os: String = "Android",
            browser: String = "Discord Android",
            device: String = "Generic Android Device",
            status: String = "online",
        ) = toIdentifyPayload(
            properties = Properties(
                os = os,
                browser = browser,
                device = device,
            ),
            status = status,
        )
    }
}

/**
 * Gateway v10 IDENTIFY payload for Discord Social SDK OAuth2 Bearer tokens
 * (`openid sdk.social_layer_presence`). Uses `intents = 0` and `"Bearer <token>"`.
 */
@Serializable
data class OAuthIdentify(
    @SerialName("token")
    val token: String,
    @SerialName("intents")
    val intents: Int = 0,
    @SerialName("properties")
    val properties: Properties,
    @SerialName("compress")
    val compress: Boolean = false,
) {
    companion object {
        fun String.toOAuthIdentifyPayload(
            properties: Properties,
        ): OAuthIdentify {
            val bearerToken = if (startsWith("Bearer ")) this else "Bearer $this"
            return OAuthIdentify(
                token = bearerToken,
                intents = 0,
                properties = properties,
                compress = false,
            )
        }
    }
}

@Serializable
data class ClientState(
    @SerialName("guild_versions")
    val guildVersions: Map<String, String> = emptyMap(),
    @SerialName("highest_last_message_id")
    val highestLastMessageId: String = "0",
    @SerialName("read_state_version")
    val readStateVersion: Int = 0,
    @SerialName("user_guild_settings_version")
    val userGuildSettingsVersion: Int = -1,
    @SerialName("user_settings_version")
    val userSettingsVersion: Int = -1,
    @SerialName("private_channels_version")
    val privateChannelsVersion: String = "0",
    @SerialName("api_code_version")
    val apiCodeVersion: Int = 0,
)

@Serializable
data class Properties(
    @SerialName("browser")
    val browser: String,
    @SerialName("device")
    val device: String,
    @SerialName("os")
    val os: String,
) {
    companion object {
        const val DEFAULT_ANDROID_USER_AGENT = "Discord-Android/314013;RNA"
    }
}
