package com.music.bitchord

import android.content.SharedPreferences
import com.music.bitchord.data.BoundedLruCache
import com.music.bitchord.data.EmbeddedArtDiskCache
import com.music.bitchord.data.settings.LibraryViewType
import com.music.bitchord.data.settings.LocalMusicSort
import com.music.bitchord.data.settings.LocalMusicViewPrefs
import com.music.bitchord.ui.screens.LocalFolderTab
import com.music.bitchord.ui.screens.computeDetailListLayoutSpec
import com.music.bitchord.ui.screens.restoreLocalFolderState
import java.io.File
import java.nio.file.Files
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LocalMusicPhaseBArchitectureTest {

    private class InMemorySharedPreferences : SharedPreferences {
        val store = LinkedHashMap<String, Any?>()

        override fun getAll(): MutableMap<String, *> = LinkedHashMap(store)
        override fun getString(key: String, defValue: String?): String? = store[key] as? String ?: defValue
        @Suppress("UNCHECKED_CAST")
        override fun getStringSet(key: String, defValues: MutableSet<String>?): MutableSet<String>? =
            (store[key] as? Set<String>)?.toMutableSet() ?: defValues
        override fun getInt(key: String, defValue: Int): Int = store[key] as? Int ?: defValue
        override fun getLong(key: String, defValue: Long): Long = store[key] as? Long ?: defValue
        override fun getFloat(key: String, defValue: Float): Float = store[key] as? Float ?: defValue
        override fun getBoolean(key: String, defValue: Boolean): Boolean = store[key] as? Boolean ?: defValue
        override fun contains(key: String): Boolean = key in store
        override fun registerOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) {}
        override fun unregisterOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) {}

        override fun edit(): SharedPreferences.Editor = object : SharedPreferences.Editor {
            private val updates = LinkedHashMap<String, Any?>()
            private val removals = HashSet<String>()
            private var clearAll = false

            override fun putString(key: String, value: String?): SharedPreferences.Editor = apply {
                if (value == null) removals += key else updates[key] = value
            }
            override fun putStringSet(key: String, values: MutableSet<String>?): SharedPreferences.Editor = apply {
                if (values == null) removals += key else updates[key] = values.toSet()
            }
            override fun putInt(key: String, value: Int): SharedPreferences.Editor = apply { updates[key] = value }
            override fun putLong(key: String, value: Long): SharedPreferences.Editor = apply { updates[key] = value }
            override fun putFloat(key: String, value: Float): SharedPreferences.Editor = apply { updates[key] = value }
            override fun putBoolean(key: String, value: Boolean): SharedPreferences.Editor = apply { updates[key] = value }
            override fun remove(key: String): SharedPreferences.Editor = apply {
                updates.remove(key)
                removals += key
            }
            override fun clear(): SharedPreferences.Editor = apply {
                clearAll = true
                updates.clear()
                removals.clear()
            }
            override fun commit(): Boolean {
                apply()
                return true
            }
            override fun apply() {
                if (clearAll) store.clear()
                removals.forEach { store.remove(it) }
                store.putAll(updates)
            }
        }
    }

    @Test
    fun localMusicViewPrefsPreservesBackupKeySchemaAndRoundTrips() {
        val prefs = InMemorySharedPreferences()
        val browseId = "local:all"

        LocalMusicViewPrefs.setHiResOnly(prefs, browseId, true)
        LocalMusicViewPrefs.saveScrollPosition(prefs, browseId, LocalFolderTab.SONGS.name, 42, 128)
        LocalMusicViewPrefs.setTabViewType(prefs, browseId, LocalFolderTab.ALBUMS.name, LibraryViewType.GRID)
        LocalMusicViewPrefs.setTabSort(prefs, browseId, LocalFolderTab.ALBUMS.name, LocalMusicSort.YEAR_DESC)

        assertEquals(true, prefs.store["hires:local:all"])
        assertEquals("42:128", prefs.store["scroll:local:all:SONGS"])
        assertEquals("GRID", prefs.store["view:local:all:ALBUMS"])
        assertEquals("YEAR_DESC", prefs.store["sort:local:all:ALBUMS"])

        val restored = restoreLocalFolderState(
            prefs = prefs,
            browseId = browseId,
            folderTabs = LocalFolderTab.DEVICE,
            localCategory = null,
            restoreScroll = true,
        )
        assertTrue(restored.hiResOnly)
        assertEquals(LocalMusicSort.YEAR_DESC, restored.groupSorts[LocalFolderTab.ALBUMS])
        assertEquals(LibraryViewType.GRID, restored.viewTypes[LocalFolderTab.ALBUMS])
        assertEquals(42 to 128, restored.savedScrollByTab[LocalFolderTab.SONGS])

        // Changing sort on SONGS must clear stale saved scroll for SONGS.
        LocalMusicViewPrefs.setTabSort(prefs, browseId, LocalFolderTab.SONGS.name, LocalMusicSort.TITLE_DESC)
        assertFalse("scroll:local:all:SONGS" in prefs.store)
        assertEquals("TITLE_DESC", prefs.store["sort:local:all:SONGS"])

        // Saving 0:0 clears scroll key rather than cluttering backup prefs.
        LocalMusicViewPrefs.saveScrollPosition(prefs, browseId, LocalFolderTab.ALBUMS.name, 5, 10)
        assertTrue("scroll:local:all:ALBUMS" in prefs.store)
        LocalMusicViewPrefs.saveScrollPosition(prefs, browseId, LocalFolderTab.ALBUMS.name, 0, 0)
        assertFalse("scroll:local:all:ALBUMS" in prefs.store)

        // restoreScroll = false skips scroll restoration (e.g. Downloads / Cache folders).
        LocalMusicViewPrefs.saveScrollPosition(prefs, browseId, LocalFolderTab.SONGS.name, 9, 4)
        val noScroll = restoreLocalFolderState(
            prefs = prefs,
            browseId = browseId,
            folderTabs = LocalFolderTab.BASIC,
            localCategory = null,
            restoreScroll = false,
        )
        assertTrue(noScroll.savedScrollByTab.isEmpty())
    }

    @Test
    fun detailListLayoutSpecAlignsTabsRowAndContentStartIndices() {
        // Basic online album with description while searching.
        val onlineAlbum = computeDetailListLayoutSpec(
            searching = true,
            hasAlbumAbout = true,
            hasTabsOrNote = false,
            hasScanBanner = false,
            hasBackgroundStatus = false,
            hasCreatePlaylistRow = false,
            hasImportPlaylistRow = false,
            hasBreadcrumbsRow = false,
            childFolderCount = 0,
        )
        assertEquals(3, onlineAlbum.tabsRowIndex)
        assertEquals(3, onlineAlbum.contentStartIndex)

        // Local Playlists tab with tabs row, scan banner, bg status, create + import rows.
        val playlistsTab = computeDetailListLayoutSpec(
            searching = false,
            hasAlbumAbout = false,
            hasTabsOrNote = true,
            hasScanBanner = true,
            hasBackgroundStatus = true,
            hasCreatePlaylistRow = true,
            hasImportPlaylistRow = true,
            hasBreadcrumbsRow = false,
            childFolderCount = 0,
        )
        assertEquals(1, playlistsTab.tabsRowIndex)
        assertEquals(6, playlistsTab.contentStartIndex)

        // Nested directory at root (breadcrumbs.size == 1 -> no breadcrumb row) with 3 child folders.
        val rootDir = computeDetailListLayoutSpec(
            searching = false,
            hasAlbumAbout = false,
            hasTabsOrNote = false,
            hasScanBanner = false,
            hasBackgroundStatus = false,
            hasCreatePlaylistRow = false,
            hasImportPlaylistRow = false,
            hasBreadcrumbsRow = false,
            childFolderCount = 3,
        )
        assertEquals(4, rootDir.contentStartIndex)

        // Deeper directory with breadcrumbs row + 3 child folders.
        val nestedDir = computeDetailListLayoutSpec(
            searching = false,
            hasAlbumAbout = false,
            hasTabsOrNote = false,
            hasScanBanner = false,
            hasBackgroundStatus = false,
            hasCreatePlaylistRow = false,
            hasImportPlaylistRow = false,
            hasBreadcrumbsRow = true,
            childFolderCount = 3,
        )
        assertEquals(5, nestedDir.contentStartIndex)
    }

    @Test
    fun boundedLruCacheEvictsLeastRecentlyUsedAndComputesOffLock() {
        val cache = BoundedLruCache<String, Int>(4)
        cache.put("a", 1, maxEntries = 3)
        cache.put("b", 2, maxEntries = 3)
        cache.put("c", 3, maxEntries = 3)

        // Touch "a" so "b" becomes least recently used.
        assertEquals(1, cache["a"])
        cache.put("d", 4, maxEntries = 3)

        assertNull("Oldest untouched entry should be evicted", cache["b"])
        assertEquals(1, cache["a"])
        assertEquals(3, cache["c"])
        assertEquals(4, cache["d"])

        // getOrPut computes outside the lock (re-entrant read succeeds without deadlock).
        val computed = cache.getOrPut("e", maxEntries = 3) {
            (cache["a"] ?: 0) + 99
        }
        assertEquals(100, computed)
        assertEquals(3, cache.size)

        cache.removeIf { k, _ -> k == "e" }
        assertNull(cache["e"])
    }

    @Test
    fun embeddedArtDiskCacheWritesAtomicallyAndEvictsLru() {
        val dir = Files.createTempDirectory("rechord-embedded-art-test").toFile()
        try {
            val payload1 = ByteArray(100) { 1 }
            val payload2 = ByteArray(100) { 2 }
            val payload3 = ByteArray(100) { 3 }

            // Entry exceeding single-entry cap is rejected cleanly.
            assertNull(
                EmbeddedArtDiskCache.putOrGet(
                    dir = dir,
                    key = "huge",
                    picture = ByteArray(128) { 9 },
                    maxTotalBytes = 1024,
                    maxFiles = 10,
                    maxEntryBytes = 64,
                ),
            )

            val uri1 = EmbeddedArtDiskCache.putOrGet(dir, "k1", payload1, maxTotalBytes = 250, maxFiles = 2)
            assertNotNull(uri1)
            val file1 = File(uri1!!.removePrefix("file://"))
            assertTrue(file1.isFile)
            assertTrue(file1.readBytes().contentEquals(payload1))
            assertTrue(dir.listFiles().orEmpty().none { it.name.endsWith(".tmp") })

            val uri2 = EmbeddedArtDiskCache.putOrGet(dir, "k2", payload2, maxTotalBytes = 250, maxFiles = 2)
            assertNotNull(uri2)
            val file2 = File(uri2!!.removePrefix("file://"))

            // Make file1 newer than file2 so file2 is the LRU eviction candidate.
            file2.setLastModified(1_000_000L)
            file1.setLastModified(2_000_000L)

            val uri3 = EmbeddedArtDiskCache.putOrGet(dir, "k3", payload3, maxTotalBytes = 250, maxFiles = 2)
            assertNotNull(uri3)
            val file3 = File(uri3!!.removePrefix("file://"))

            assertTrue("More recently used file1 should survive", file1.exists())
            assertFalse("Least recently used file2 should be evicted", file2.exists())
            assertTrue("Newly written file3 should exist", file3.exists())
            assertEquals(2, dir.listFiles().orEmpty().count { it.name.endsWith(".img") })

            EmbeddedArtDiskCache.clear(dir)
            assertFalse(dir.exists())
        } finally {
            dir.deleteRecursively()
        }
    }
}
