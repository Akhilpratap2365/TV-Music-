/*
 *
 *  ******************************************************************
 *  *  * Copyright (C) 2022
 *  *  * Ready.kt is part of Kizzy
 *  *  *  and can not be copied and/or distributed without the express
 *  *  * permission of yzziK(Vaibhav)
 *  *  *****************************************************************
 *
 *
 */

package com.my.kizzy.gateway.entities

import com.my.kizzy.rpc.UserInfo
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
data class Ready(
    @SerialName("resume_gateway_url")
    val resumeGatewayUrl: String? = null,
    @SerialName("session_id")
    val sessionId: String? = null,
    @SerialName("user")
    val user: ReadyUser? = null,
)

@Serializable
data class ReadyUser(
    @SerialName("id")
    val id: String? = null,
    @SerialName("username")
    val username: String? = null,
    @SerialName("global_name")
    val globalName: String? = null,
    @SerialName("avatar")
    val avatar: String? = null,
) {
    fun toUserInfo(): UserInfo? {
        val uid = id?.takeIf { it.isNotBlank() } ?: return null
        val uname = username?.takeIf { it.isNotBlank() } ?: return null
        val displayName = globalName?.takeIf { it.isNotBlank() } ?: uname
        val avatarUrl = avatar?.takeIf { it.isNotBlank() }
            ?.let { "https://cdn.discordapp.com/avatars/$uid/$it.png" }
        return UserInfo(id = uid, username = uname, name = displayName, avatar = avatarUrl)
    }
}
