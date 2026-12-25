package com.music.bitchord.playback

import androidx.media3.common.Player
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MediaSessionAuthorizationTest {

    @Test
    fun `own app and system media controllers are allowed`() {
        assertTrue(isControllerAllowed("com.music.bitchord", "com.music.bitchord", false, false, false))
        assertTrue(isControllerAllowed("com.android.systemui", "com.music.bitchord", false, false, false))
        assertTrue(isControllerAllowed("com.android.bluetooth", "com.music.bitchord", false, false, false))
        assertTrue(isControllerAllowed("com.google.android.bluetooth", "com.music.bitchord", false, false, false))
        assertTrue(isControllerAllowed("com.google.android.projection.gearhead", "com.music.bitchord", false, false, false))
    }

    @Test
    fun `automotive and trusted controllers keep working`() {
        assertTrue(isControllerAllowed("vendor.car", "com.music.bitchord", false, true, false))
        assertTrue(isControllerAllowed("vendor.companion", "com.music.bitchord", false, false, true))
        assertTrue(isControllerAllowed("vendor.trusted", "com.music.bitchord", true, false, false))
    }

    @Test
    fun `media notification controller receives full access`() {
        assertEquals(
            ControllerAccess.FULL,
            resolveControllerAccess(
                packageName = "com.oem.systemui",
                ownPackage = "com.music.bitchord",
                trusted = false,
                mediaNotification = true,
                automotive = false,
                autoCompanion = false,
                notificationListener = false,
            ),
        )
    }

    @Test
    fun `user-enabled smartwatch notification listener receives transport-only access`() {
        listOf(
            "com.samsung.android.app.watchmanager",
            "com.garmin.android.apps.connectmobile",
            "com.huawei.health",
            "com.huami.watch.hmwatchmanager",
            "com.xiaomi.wearable",
            "com.fitbit.FitbitMobile",
        ).forEach { pkg ->
            assertEquals(
                pkg,
                ControllerAccess.TRANSPORT_ONLY,
                resolveControllerAccess(
                    packageName = pkg,
                    ownPackage = "com.music.bitchord",
                    trusted = false,
                    mediaNotification = false,
                    automotive = false,
                    autoCompanion = false,
                    notificationListener = true,
                ),
            )
        }
    }

    @Test
    fun `an unknown third-party app is rejected`() {
        assertFalse(isControllerAllowed("com.example.malware", "com.music.bitchord", false, false, false))
        assertEquals(
            ControllerAccess.REJECT,
            resolveControllerAccess(
                packageName = "com.example.malware",
                ownPackage = "com.music.bitchord",
                trusted = false,
                mediaNotification = false,
                automotive = false,
                autoCompanion = false,
                notificationListener = false,
            ),
        )
    }

    @Test
    fun `transport-only player commands allow playback controls without queue mutation`() {
        assertTrue(Player.COMMAND_PLAY_PAUSE in TRANSPORT_ONLY_COMMAND_IDS)
        assertTrue(Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM in TRANSPORT_ONLY_COMMAND_IDS)
        assertTrue(Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM in TRANSPORT_ONLY_COMMAND_IDS)
        assertTrue(Player.COMMAND_SEEK_IN_CURRENT_MEDIA_ITEM in TRANSPORT_ONLY_COMMAND_IDS)
        assertTrue(Player.COMMAND_GET_METADATA in TRANSPORT_ONLY_COMMAND_IDS)
        assertFalse(Player.COMMAND_SET_MEDIA_ITEM in TRANSPORT_ONLY_COMMAND_IDS)
        assertFalse(Player.COMMAND_CHANGE_MEDIA_ITEMS in TRANSPORT_ONLY_COMMAND_IDS)
        assertFalse(Player.COMMAND_SET_SHUFFLE_MODE in TRANSPORT_ONLY_COMMAND_IDS)
        assertFalse(Player.COMMAND_SET_REPEAT_MODE in TRANSPORT_ONLY_COMMAND_IDS)
    }
}
