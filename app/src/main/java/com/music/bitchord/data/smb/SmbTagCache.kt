package com.music.bitchord.data.smb

import android.content.Context
import com.music.bitchord.data.FastAudioTagReader
import com.music.bitchord.data.remote.RemoteTagCache
import java.io.File

/**
 * Persistent disk cache for SMB audio header tags keyed by
 * `smb:<host>/<share>/<path>` and validated by `(size, lastModifiedMs)`.
 *
 * Delegates to the shared [RemoteTagCache] backing store (`smb_tag_cache.json`).
 */
object SmbTagCache {

    private val delegate = RemoteTagCache("smb_tag_cache.json")

    fun init(context: Context) = delegate.init(context)

    internal fun resetForTest(file: File?) = delegate.resetForTest(file)

    /**
     * Releases the in-memory tag map under memory pressure when all entries are
     * already persisted on disk and no save is in flight; reloads lazily on next access.
     */
    fun trimMemory() = delegate.trimMemory()

    /**
     * Returns cached [FastAudioTagReader.FastTags] if [id] matches [size] and
     * [lastModifiedMs], or `null` on cache miss.
     */
    fun get(id: String, size: Long, lastModifiedMs: Long): FastAudioTagReader.FastTags? =
        delegate.get(id, size, lastModifiedMs)

    fun put(id: String, size: Long, lastModifiedMs: Long, tags: FastAudioTagReader.FastTags?) =
        delegate.put(id, size, lastModifiedMs, tags)

    fun saveIfDirty() = delegate.saveIfDirty()
}
