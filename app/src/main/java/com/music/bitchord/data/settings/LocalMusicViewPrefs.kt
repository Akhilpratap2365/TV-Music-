package com.music.bitchord.data.settings

import android.content.Context
import android.content.SharedPreferences

/**
 * Single read/write owner for per-folder Local Music view preferences
 * (`"local_music_view"` SharedPreferences): Hi-Res filter, per-tab sort order,
 * per-tab Grid/List layout, and saved scroll positions.
 *
 * Preserves the exact preference file name and key schema exported/imported by
 * [com.music.bitchord.data.stats.Backup].
 */
internal object LocalMusicViewPrefs {
    const val PREFS_NAME = "local_music_view"

    fun prefs(context: Context): SharedPreferences =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun hiResKey(browseId: String): String = "hires:$browseId"
    fun sortKey(browseId: String, tabName: String): String = "sort:$browseId:$tabName"
    fun viewKey(browseId: String, tabName: String): String = "view:$browseId:$tabName"
    fun scrollKey(browseId: String, tabName: String): String = "scroll:$browseId:$tabName"

    fun getHiResOnly(prefs: SharedPreferences, browseId: String): Boolean =
        prefs.getBoolean(hiResKey(browseId), false)

    fun setHiResOnly(context: Context, browseId: String, enabled: Boolean) =
        setHiResOnly(prefs(context), browseId, enabled)

    fun setHiResOnly(prefs: SharedPreferences, browseId: String, enabled: Boolean) {
        prefs.edit().putBoolean(hiResKey(browseId), enabled).apply()
    }

    fun getTabSort(
        prefs: SharedPreferences,
        browseId: String,
        tabName: String,
        allowedSorts: List<LocalMusicSort>,
    ): LocalMusicSort? {
        val saved = prefs.getString(sortKey(browseId, tabName), null) ?: return null
        return allowedSorts.firstOrNull { it.name == saved }
    }

    /**
     * Persists [sort] for `(browseId, tabName)` and clears any saved scroll offset
     * for that tab so changing sort order starts cleanly at the top.
     */
    fun setTabSort(
        context: Context,
        browseId: String,
        tabName: String,
        sort: LocalMusicSort,
    ) = setTabSort(prefs(context), browseId, tabName, sort)

    fun setTabSort(
        prefs: SharedPreferences,
        browseId: String,
        tabName: String,
        sort: LocalMusicSort,
    ) {
        prefs.edit()
            .putString(sortKey(browseId, tabName), sort.name)
            .remove(scrollKey(browseId, tabName))
            .apply()
    }

    fun getTabViewType(
        prefs: SharedPreferences,
        browseId: String,
        tabName: String,
    ): LibraryViewType? {
        val saved = prefs.getString(viewKey(browseId, tabName), null) ?: return null
        return LibraryViewType.entries.firstOrNull { it.name == saved }
    }

    fun setTabViewType(
        context: Context,
        browseId: String,
        tabName: String,
        viewType: LibraryViewType,
    ) = setTabViewType(prefs(context), browseId, tabName, viewType)

    fun setTabViewType(
        prefs: SharedPreferences,
        browseId: String,
        tabName: String,
        viewType: LibraryViewType,
    ) {
        prefs.edit().putString(viewKey(browseId, tabName), viewType.name).apply()
    }

    fun getScrollPosition(
        prefs: SharedPreferences,
        browseId: String,
        tabName: String,
    ): Pair<Int, Int>? {
        val parts = prefs.getString(scrollKey(browseId, tabName), null)?.split(':') ?: return null
        if (parts.size != 2) return null
        val index = parts[0].toIntOrNull() ?: return null
        val offset = parts[1].toIntOrNull() ?: return null
        return if (index >= 0 && offset >= 0) index to offset else null
    }

    fun saveScrollPosition(
        context: Context,
        browseId: String,
        tabName: String,
        index: Int,
        offset: Int,
    ) = saveScrollPosition(prefs(context), browseId, tabName, index, offset)

    fun saveScrollPosition(
        prefs: SharedPreferences,
        browseId: String,
        tabName: String,
        index: Int,
        offset: Int,
    ) {
        val key = scrollKey(browseId, tabName)
        if (index <= 0 && offset <= 0) {
            prefs.edit().remove(key).apply()
        } else {
            prefs.edit().putString(key, "${index.coerceAtLeast(0)}:${offset.coerceAtLeast(0)}").apply()
        }
    }

    fun clearScrollPosition(context: Context, browseId: String, tabName: String) =
        clearScrollPosition(prefs(context), browseId, tabName)

    fun clearScrollPosition(prefs: SharedPreferences, browseId: String, tabName: String) {
        prefs.edit().remove(scrollKey(browseId, tabName)).apply()
    }
}
