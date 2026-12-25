package com.music.bitchord.ui.components

import com.music.bitchord.data.model.Song
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class BulkPlaylistPickerStateTest {
    private fun download(id: String) = Song(
        videoId = id,
        title = id,
        artist = "Test Artist",
        thumbnailUrl = null,
        localUri = "file:///music/$id.m4a",
    )

    @Test
    fun holdsTheSelectedDownloadsUntilThePickerReportsCompletion() = runTest {
        val picker = BulkPlaylistPickerState()
        val first = download("first")
        val second = download("second")
        val selection = mutableListOf(first, second)

        val completion = async(start = CoroutineStart.UNDISPATCHED) { picker.pick(selection) }
        val request = requireNotNull(picker.request)
        selection.remove(first)
        selection.add(download("unselected"))

        assertEquals(listOf(first, second), request.songs)
        assertFalse(completion.isCompleted)
        assertFalse(picker.pick(selection))
        assertSame(request, picker.request)

        request.result.complete(true)
        assertTrue(completion.await())
        assertNull(picker.request)
    }

    @Test
    fun dismissalAndCallerCancellationReleaseThePicker() = runTest {
        val picker = BulkPlaylistPickerState()
        val downloads = listOf(download("first"), download("second"))
        assertFalse(picker.pick(emptyList()))
        assertNull(picker.request)

        val dismissed = async(start = CoroutineStart.UNDISPATCHED) { picker.pick(downloads) }
        requireNotNull(picker.request).result.complete(false)
        assertFalse(dismissed.await())
        assertNull(picker.request)

        val cancelled = async(start = CoroutineStart.UNDISPATCHED) { picker.pick(downloads) }
        cancelled.cancelAndJoin()
        assertNull(picker.request)
    }
}
