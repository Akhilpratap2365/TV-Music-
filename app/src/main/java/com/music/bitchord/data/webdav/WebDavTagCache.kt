package com.music.bitchord.data.webdav

import android.content.Context
import com.music.bitchord.data.FastAudioTagReader
import com.music.bitchord.data.remote.RemoteTagCache
import java.io.File

/**
 * Persistent disk cache for WebDAV audio header tags keyed by `webdav:<url>`
 * and validated by `(sizeBytes, lastModifiedMs, etag, FastAudioTagReader.SCHEMA_VERSION)`.
 *
 * Delegates to the shared [RemoteTagCache] backing store (`webdav_tag_cache.json`).
 */
object WebDavTagCache {

    private val delegate = RemoteTagCache("webdav_tag_cache.json")

    fun init(context: Context) = delegate.init(context)

    internal fun resetForTest(file: File?) = delegate.resetForTest(file)

    /** Releases the in-memory tag map under memory pressure when already persisted. */
    fun trimMemory() = delegate.trimMemory()

    fun get(
        id: String,
        size: Long,
        lastModifiedMs: Long,
        etag: String? = null,
    ): FastAudioTagReader.FastTags? =
        delegate.get(id, size, lastModifiedMs, etag)

    fun put(
        id: String,
        size: Long,
        lastModifiedMs: Long,
        tags: FastAudioTagReader.FastTags?,
        etag: String? = null,
    ) = delegate.put(id, size, lastModifiedMs, tags, etag)

    fun saveIfDirty() = delegate.saveIfDirty()
}
