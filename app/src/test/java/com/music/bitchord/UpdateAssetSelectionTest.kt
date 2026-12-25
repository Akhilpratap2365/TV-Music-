package com.music.bitchord

import android.content.Intent
import com.music.bitchord.data.AppUpdateChecker
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class UpdateAssetSelectionTest {

    private val release = Json.parseToJsonElement(
        """
        {"assets":[
          {"name":"BitChord-v1.9.1.apk","browser_download_url":"https://x/universal","state":"uploaded","digest":"sha256:${"a".repeat(64)}","size":100},
          {"name":"BitChord-v1.9.1_arm64-v8a.apk","browser_download_url":"https://x/arm64","state":"uploaded","digest":"sha256:${"b".repeat(64)}","size":70},
          {"name":"BitChord-v1.9.1_armeabi-v7a.apk","browser_download_url":"https://x/arm","state":"uploaded","digest":"sha256:${"c".repeat(64)}","size":60},
          {"name":"BitChordTV-v1.9.1.apk","browser_download_url":"https://x/tv","state":"uploaded","digest":"sha256:${"d".repeat(64)}","size":90}
        ]}
        """.trimIndent(),
    ).jsonObject

    @Test
    fun `the device ABI split wins over the universal APK`() {
        val asset = AppUpdateChecker.selectUpdateApk(release, listOf("arm64-v8a", "armeabi-v7a"), "BitChord-")
        assertEquals("BitChord-v1.9.1_arm64-v8a.apk", asset?.name)
        assertEquals("https://x/arm64", asset?.url)
        assertEquals("b".repeat(64), asset?.sha256)
        assertEquals(70L, asset?.size)
    }

    @Test
    fun `the universal APK is the fallback when no ABI matches`() {
        val asset = AppUpdateChecker.selectUpdateApk(release, listOf("x86_64"), "BitChord-")
        assertEquals("BitChord-v1.9.1.apk", asset?.name)
    }

    @Test
    fun `the TV APK is never selected by the phone prefix`() {
        val asset = AppUpdateChecker.selectUpdateApk(release, listOf("arm64-v8a"), "BitChord-")
        assertEquals("BitChord-v1.9.1_arm64-v8a.apk", asset?.name)
        assertNull(AppUpdateChecker.selectUpdateApk(release, emptyList(), "NoSuchPrefix-"))
    }

    @Test
    fun `a different or unreadable package is refused, never thrown`() {
        assertEquals(true, AppUpdateChecker.isExpectedPackage("com.music.bitchord", "com.music.bitchord"))
        // A dev build offered the release APK.
        assertEquals(false, AppUpdateChecker.isExpectedPackage("com.music.bitchord", "com.dev.bitchord"))
        assertEquals(false, AppUpdateChecker.isExpectedPackage(null, "com.music.bitchord"))
    }

    @Test
    fun `ReChord phone and universal-only TV assets stay isolated across ABIs`() {
        val rechordRelease = Json.parseToJsonElement(
            """
            {"assets":[
              {"name":"ReChord-v1.30.0.apk","browser_download_url":"https://x/phone-univ","state":"uploaded","digest":"sha256:${"1".repeat(64)}","size":100},
              {"name":"ReChord-v1.30.0_arm64-v8a.apk","browser_download_url":"https://x/phone-arm64","state":"uploaded","digest":"sha256:${"2".repeat(64)}","size":70},
              {"name":"ReChordTV-v1.30.0.apk","browser_download_url":"https://x/tv-univ","state":"uploaded","digest":"sha256:${"3".repeat(64)}","size":95}
            ]}
            """.trimIndent(),
        ).jsonObject

        assertEquals(
            "ReChord-v1.30.0_arm64-v8a.apk",
            AppUpdateChecker.selectUpdateApk(rechordRelease, listOf("arm64-v8a", "armeabi-v7a"), "ReChord-")?.name,
        )
        assertEquals(
            "ReChordTV-v1.30.0.apk",
            AppUpdateChecker.selectUpdateApk(rechordRelease, listOf("arm64-v8a", "armeabi-v7a"), "ReChordTV-")?.name,
        )
        assertEquals(
            "ReChordTV-v1.30.0.apk",
            AppUpdateChecker.selectUpdateApk(rechordRelease, listOf("armeabi-v7a"), "ReChordTV-")?.name,
        )
        assertEquals(
            "ReChordTV-v1.30.0.apk",
            AppUpdateChecker.selectUpdateApk(rechordRelease, listOf("x86_64"), "ReChordTV-")?.name,
        )
    }

    @Test
    fun `install intent uses ACTION_VIEW and adds NEW_TASK only for non-Activity contexts`() {
        val activitySpec = AppUpdateChecker.buildInstallIntentSpec(isActivityContext = true)
        assertEquals(Intent.ACTION_VIEW, activitySpec.action)
        assertEquals("application/vnd.android.package-archive", activitySpec.mimeType)
        assertEquals(Intent.FLAG_GRANT_READ_URI_PERMISSION, activitySpec.flags)

        val appSpec = AppUpdateChecker.buildInstallIntentSpec(isActivityContext = false)
        assertEquals(Intent.ACTION_VIEW, appSpec.action)
        assertEquals("application/vnd.android.package-archive", appSpec.mimeType)
        assertEquals(
            Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK,
            appSpec.flags,
        )
    }
}
