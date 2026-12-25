package com.music.bitchord.data.innertube

import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class OnlinePlaylistCoverTest {

    @Test
    fun parsesEncryptedBlobIdFromTopLevelAndNestedJson() {
        assertEquals(
            "blob-top-123",
            Innertube.parseScottyBlobId("""{"encryptedBlobId":"blob-top-123"}"""),
        )
        assertEquals(
            "blob-alt-456",
            Innertube.parseScottyBlobId("""{"playlistScottyEncryptedBlobId":"blob-alt-456"}"""),
        )
        assertEquals(
            "blob-nested-789",
            Innertube.parseScottyBlobId("""{"data":{"encryptedBlobId":"blob-nested-789"}}"""),
        )
    }

    @Test
    fun rejectsBlankHtmlOrMalformedScottyResponse() {
        assertNull(Innertube.parseScottyBlobId(""))
        assertNull(Innertube.parseScottyBlobId("   "))
        assertNull(Innertube.parseScottyBlobId("<html>error</html>"))
        assertNull(Innertube.parseScottyBlobId("""{"status":"ok"}"""))
        assertNull(Innertube.parseScottyBlobId("{not json"))
        assertNull(Innertube.parseScottyBlobId("""{"encryptedBlobId":{"nested":true}}"""))
        assertNull(Innertube.parseScottyBlobId("""{"data":{"encryptedBlobId":["bad"]}}"""))
    }

    @Test
    fun buildsSetAndRemoveCustomThumbnailActions() {
        val setAction = Innertube.buildSetCustomThumbnailAction("blob-abc")
        assertEquals("ACTION_SET_CUSTOM_THUMBNAIL", setAction["action"]?.jsonPrimitive?.content)
        val added = setAction["addedCustomThumbnail"]?.jsonObject
        assertEquals(
            "blob-abc",
            added?.get("playlistScottyEncryptedBlobId")?.jsonPrimitive?.content,
        )
        val imageKey = added?.get("imageKey")?.jsonObject
        assertEquals("PLAYLIST_IMAGE_TYPE_CUSTOM_THUMBNAIL", imageKey?.get("type")?.jsonPrimitive?.content)
        assertEquals("studio_square_thumbnail", imageKey?.get("name")?.jsonPrimitive?.content)
    }

    @Test
    fun validatesScottyUploadUrlHostAndScheme() {
        kotlin.test.assertTrue(Innertube.isAllowedUploadUrl("https://music.youtube.com/playlist_image_upload/abc"))
        kotlin.test.assertTrue(Innertube.isAllowedUploadUrl("https://upload.google.com/resumable/123"))
        kotlin.test.assertTrue(Innertube.isAllowedUploadUrl("https://youtube.com/upload"))
        kotlin.test.assertFalse(Innertube.isAllowedUploadUrl("http://music.youtube.com/upload"))
        kotlin.test.assertFalse(Innertube.isAllowedUploadUrl("https://evil.example.com/upload"))
        kotlin.test.assertFalse(Innertube.isAllowedUploadUrl("https://notyoutube.com/upload"))
        kotlin.test.assertFalse(Innertube.isAllowedUploadUrl("not a url"))
    }
}
