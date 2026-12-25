package com.music.bitchord.ui.player

import android.os.Build
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AudioOutputPickerPolicyTest {

    @Test
    fun neverPromptsBelowAndroid12() {
        assertFalse(
            shouldPromptBluetoothConnect(
                sdkInt = Build.VERSION_CODES.R,
                hasPermission = false,
                alreadyAsked = false,
            ),
        )
    }

    @Test
    fun promptsOnceOnAndroid12PlusWhenMissingPermission() {
        assertTrue(
            shouldPromptBluetoothConnect(
                sdkInt = Build.VERSION_CODES.S,
                hasPermission = false,
                alreadyAsked = false,
            ),
        )
        assertTrue(
            shouldPromptBluetoothConnect(
                sdkInt = 36,
                hasPermission = false,
                alreadyAsked = false,
            ),
        )
    }

    @Test
    fun doesNotRepromptAfterAlreadyAsked() {
        assertFalse(
            shouldPromptBluetoothConnect(
                sdkInt = 36,
                hasPermission = false,
                alreadyAsked = true,
            ),
        )
    }

    @Test
    fun doesNotPromptWhenPermissionAlreadyGranted() {
        assertFalse(
            shouldPromptBluetoothConnect(
                sdkInt = 36,
                hasPermission = true,
                alreadyAsked = false,
            ),
        )
    }
}
