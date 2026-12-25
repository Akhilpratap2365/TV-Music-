package com.music.bitchord.data

import android.content.Context
import android.util.AtomicFile
import android.util.Log
import com.music.bitchord.data.model.Song
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.File
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.decodeFromStream
import kotlinx.serialization.json.encodeToStream

@Serializable
internal data class LocalIndexCachedEntry(
    val song: Song,
    val lastModifiedMs: Long = 0L,
    val sizeBytes: Long = 0L,
    val coverSignature: String = "",
    val artworkRevisionVersion: Int = 0,
    val tagSchemaVersion: Int = 0,
)

@Serializable
internal data class LocalIndexFileRevision(val modifiedMs: Long, val sizeBytes: Long)

@Serializable
internal data class LocalIndexSavedV2(
    val source: String,
    val mediaStoreSignature: String? = null,
    val entries: List<LocalIndexCachedEntry> = emptyList(),
    val rejectedFiles: Map<String, LocalIndexFileRevision> = emptyMap(),
    val cueSignature: String = "",
    val cueExpansion: PlaylistFileParser.CueExpansionPlan? = null,
) {
    fun publishedSongs(): List<Song> {
        val raw = entries.map { it.song }
        return cueExpansion?.applyTo(raw) ?: raw
    }
}

@Serializable
internal data class LocalIndexSavedV1(
    val source: String,
    val songs: List<Song>,
)

/**
 * Streaming JSON persistence and v1 -> v2 migration for the Local Music index.
 * Uses [AtomicFile] and buffered streams so large libraries never allocate a giant
 * JSON string in memory or leave half-written index files on crash.
 */
internal object LocalLibraryStore {
    private const val INDEX_V2_NAME = "local-music-index-v2.json"
    private const val INDEX_V1_NAME = "local-music-index-v1.json"
    private val json = Json { ignoreUnknownKeys = true }

    private fun fileV2(context: Context) = AtomicFile(File(context.filesDir, INDEX_V2_NAME))
    private fun fileV1(context: Context) = File(context.filesDir, INDEX_V1_NAME)

    @OptIn(ExperimentalSerializationApi::class)
    fun readFromDisk(context: Context, currentSourceKey: () -> String): LocalIndexSavedV2? {
        val v2 = try {
            fileV2(context).openRead().use { input ->
                BufferedInputStream(input, 16 * 1024).use { buffered ->
                    json.decodeFromStream(LocalIndexSavedV2.serializer(), buffered)
                }
            }
        } catch (_: Throwable) {
            null
        }
        if (v2 != null) return v2
        // Migrate v1 cache seamlessly so existing users see their library immediately.
        val v1File = fileV1(context)
        if (v1File.exists()) {
            val v1 = try {
                v1File.inputStream().use { input ->
                    BufferedInputStream(input, 16 * 1024).use { buffered ->
                        json.decodeFromStream(LocalIndexSavedV1.serializer(), buffered)
                    }
                }
            } catch (_: Throwable) {
                null
            }
            if (v1 != null) {
                return LocalIndexSavedV2(
                    source = currentSourceKey(),
                    entries = v1.songs.map { song ->
                        LocalIndexCachedEntry(
                            song = song,
                            lastModifiedMs = (song.localDateModifiedSeconds ?: 0L) * 1_000L,
                        )
                    },
                )
            }
        }
        return null
    }

    @OptIn(ExperimentalSerializationApi::class)
    fun writeToDisk(
        context: Context,
        saved: LocalIndexSavedV2,
        canCommit: () -> Boolean,
        commitUnderLock: (commit: () -> Unit) -> Boolean,
    ): Boolean {
        if (!canCommit()) return false
        val atomic = fileV2(context)
        return try {
            val stream = atomic.startWrite()
            try {
                // Stream directly to disk instead of building a giant in-memory JSON String
                // (avoids OutOfMemoryError on 8,000+ track libraries).
                val buffered = BufferedOutputStream(stream, 16 * 1024)
                json.encodeToStream(LocalIndexSavedV2.serializer(), saved, buffered)
                buffered.flush()
                val committed = commitUnderLock { atomic.finishWrite(stream) }
                if (!committed) {
                    atomic.failWrite(stream)
                    return false
                }
                // Retire legacy v1 index once v2 is safely committed so a future corrupt v2
                // never resurrects a stale pre-migration library snapshot.
                runCatching {
                    val v1 = fileV1(context)
                    if (v1.exists()) v1.delete()
                }
            } catch (e: Throwable) {
                atomic.failWrite(stream)
                throw e
            }
            true
        } catch (e: Exception) {
            Log.w("LocalLibraryIndex", "Could not save Local Music index", e)
            false
        } catch (e: OutOfMemoryError) {
            Log.w("LocalLibraryIndex", "Out of memory saving Local Music index", e)
            false
        }
    }

    fun deleteFiles(context: Context) {
        fileV2(context).delete()
        fileV1(context).delete()
    }
}
