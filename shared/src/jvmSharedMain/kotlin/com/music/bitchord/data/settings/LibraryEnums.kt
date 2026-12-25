package com.music.bitchord.data.settings

/**
 * Stable persisted ordering for a Library "Show all" grid (Playlists, Albums,
 * Artists, Subscriptions, Podcasts, On device). Options shown in the menu are
 * filtered dynamically to the metadata present on that shelf's items.
 */
enum class LibrarySort {
    /** Whatever order the shelf itself arrived in — YouTube Music's own. */
    DEFAULT,
    TITLE_ASC,
    TITLE_DESC,
    ARTIST_ASC,
    ARTIST_DESC,
    YEAR_DESC,
    YEAR_ASC,
    TRACK_COUNT_DESC,
    TRACK_COUNT_ASC,
}

/** Display mode for music lists: compact rows or grid cards. */
enum class LibraryViewType {
    LIST,
    GRID,
}
