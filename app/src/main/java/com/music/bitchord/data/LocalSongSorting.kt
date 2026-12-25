package com.music.bitchord.data

import com.music.bitchord.data.model.Song
import com.music.bitchord.data.settings.LocalMusicSort
import com.music.bitchord.data.settings.SongSort
import java.util.Locale

/**
 * Pure, single-source-of-truth sorting engine for local libraries, detail pages,
 * and grouped tabs (`Albums`, `Artists`, `Genres`, `Years`, `Folders`).
 *
 * Every sort comparator normalizes missing/invalid metadata (`0` year, `<= 0` sample rate,
 * blank genre/album) identically so missing values always sort last in both directions.
 */

internal fun Song.normalizedGenre(): String? =
    LocalGenreSplitter.split(localGenre).firstOrNull()

internal fun Song.normalizedArtist(): String? =
    artist.trim().takeIf { it.isNotEmpty() }

internal fun Song.normalizedAlbum(): String? =
    albumName?.trim()?.takeIf { it.isNotEmpty() }

internal fun Song.normalizedYear(): Int? =
    localYear?.takeIf { it > 0 }

internal fun Song.normalizedSampleRateHz(): Int? =
    localSampleRateHz?.takeIf { it > 0 }

internal fun Song.normalizedBitsPerSample(): Int? =
    localBitsPerSample?.takeIf { it > 0 }

internal fun Song.normalizedDateAddedSeconds(): Long? =
    localDateAddedSeconds?.takeIf { it > 0L }

internal fun Song.normalizedDateModifiedSeconds(): Long? =
    localDateModifiedSeconds?.takeIf { it > 0L }

internal fun Song.normalizedFileSizeBytes(): Long? =
    localFileSizeBytes?.takeIf { it > 0L }

internal fun Song.normalizedFolderPath(): String? {
    LocalGroups.directoryOf(this)?.let { return it }
    val uri = localUri?.takeIf { it.isNotBlank() } ?: return null
    val decoded = runCatching { java.net.URLDecoder.decode(uri, "UTF-8") }.getOrDefault(uri)
        .replace('\\', '/')
    val parent = decoded.substringBeforeLast('/', "").trimEnd('/')
    return parent.takeIf { it.isNotEmpty() && !it.endsWith(":/") && it != "content:" }
}

internal fun Song.normalizedTitleSort(): String? =
    localTitleSort?.trim()?.takeIf { it.isNotEmpty() }

internal fun Song.normalizedArtistSort(): String? =
    localArtistSort?.trim()?.takeIf { it.isNotEmpty() }

internal fun Song.normalizedAlbumSort(): String? =
    localAlbumSort?.trim()?.takeIf { it.isNotEmpty() }

internal fun Song.normalizedAlbumArtistSort(): String? =
    localAlbumArtistSort?.trim()?.takeIf { it.isNotEmpty() }

internal fun Song.effectiveTitleSortKey(): String =
    normalizedTitleSort() ?: title

internal fun Song.normalizedFilename(): String {
    localPath?.substringAfterLast('/')?.substringAfterLast('\\')?.takeIf { it.isNotBlank() }?.let { return it }
    val uriTail = localUri?.substringAfterLast('/')?.takeIf { it.isNotBlank() }
    if (uriTail != null) {
        val decoded = runCatching { java.net.URLDecoder.decode(uriTail, "UTF-8") }.getOrDefault(uriTail)
            .substringAfterLast('/')
            .substringAfterLast(':')
        // Avoid sorting MediaStore content:// URIs by their bare numeric row ID (`1000042`).
        if (decoded.isNotBlank() && !decoded.all { it.isDigit() }) {
            return decoded
        }
    }
    return title
}

private val HUMAN_DURATION_HOURS = Regex("""(?i)\b(\d+)\s*(?:hours?|hrs?|hr|h)\b""")
private val HUMAN_DURATION_MINUTES = Regex("""(?i)\b(\d+)\s*(?:minutes?|mins?|min|m)\b""")
private val HUMAN_DURATION_SECONDS = Regex("""(?i)\b(\d+)\s*(?:seconds?|secs?|sec|s)\b""")

internal fun parseDurationSeconds(text: String?): Int? {
    if (text.isNullOrBlank()) return null
    val trimmed = text.trim()
    val parts = trimmed.split(':').mapNotNull { it.toIntOrNull() }
    when (parts.size) {
        2 -> return parts[0] * 60 + parts[1]
        3 -> return parts[0] * 3600 + parts[1] * 60 + parts[2]
    }
    // Support human-readable podcast runtimes (e.g. "2 hr 43 min", "45 min", "1h 12m") in online playlists.
    val hours = HUMAN_DURATION_HOURS.find(trimmed)?.groupValues?.get(1)?.toIntOrNull()
    val minutes = HUMAN_DURATION_MINUTES.find(trimmed)?.groupValues?.get(1)?.toIntOrNull()
    val seconds = HUMAN_DURATION_SECONDS.find(trimmed)?.groupValues?.get(1)?.toIntOrNull()
    if (hours == null && minutes == null && seconds == null) return null
    return (hours ?: 0) * 3600 + (minutes ?: 0) * 60 + (seconds ?: 0)
}

private fun titleComparator(alphabet: LocalAlphabet): Comparator<Song> =
    Comparator { a, b ->
        alphabet.compareExplicit(a.title, a.normalizedTitleSort(), b.title, b.normalizedTitleSort())
    }

private val TIE_BREAKER: Comparator<Song> =
    compareBy<Song> { it.videoId }.thenBy { it.setVideoId.orEmpty() }

private fun canonicalAlbumSorts(songs: List<Song>): Map<String, String> {
    val map = HashMap<String, String>()
    for (song in songs) {
        val sort = song.normalizedAlbumSort() ?: continue
        val album = song.normalizedAlbum()?.lowercase(Locale.ROOT) ?: continue
        map.putIfAbsent(album, sort)
    }
    return map
}

private fun canonicalArtistSorts(songs: List<Song>): Map<String, String> {
    val map = HashMap<String, String>()
    for (song in songs) {
        val sort = song.normalizedArtistSort() ?: continue
        val artist = song.normalizedArtist()?.lowercase(Locale.ROOT) ?: continue
        map.putIfAbsent(artist, sort)
    }
    return map
}

private fun artistComparator(
    alphabet: LocalAlphabet,
    descending: Boolean,
    secondary: Comparator<Song>,
    canonicalArtistSort: Map<String, String> = emptyMap(),
): Comparator<Song> = compareBy<Song> { it.normalizedArtist() == null }
    .thenComparator { a, b ->
        val aa = a.normalizedArtist().orEmpty()
        val ab = b.normalizedArtist().orEmpty()
        val sa = canonicalArtistSort[aa.lowercase(Locale.ROOT)] ?: a.normalizedArtistSort()
        val sb = canonicalArtistSort[ab.lowercase(Locale.ROOT)] ?: b.normalizedArtistSort()
        if (descending) {
            alphabet.compareExplicit(ab, sb, aa, sa)
        } else {
            alphabet.compareExplicit(aa, sa, ab, sb)
        }
    }
    .then(secondary)

private fun albumTrackComparator(
    alphabet: LocalAlphabet,
    byTitle: Comparator<Song>,
    descendingAlbum: Boolean = false,
    canonicalAlbumSort: Map<String, String> = emptyMap(),
): Comparator<Song> = compareBy<Song> { it.normalizedAlbum() == null }
    .thenComparator { a, b ->
        val aa = a.normalizedAlbum().orEmpty()
        val ab = b.normalizedAlbum().orEmpty()
        val sa = canonicalAlbumSort[aa.lowercase(Locale.ROOT)] ?: a.normalizedAlbumSort()
        val sb = canonicalAlbumSort[ab.lowercase(Locale.ROOT)] ?: b.normalizedAlbumSort()
        if (descendingAlbum) {
            alphabet.compareExplicit(ab, sb, aa, sa)
        } else {
            alphabet.compareExplicit(aa, sa, ab, sb)
        }
    }
    .thenBy { it.localDiscNumber ?: 1 }
    .thenBy { it.trackNumber ?: Int.MAX_VALUE }
    .thenComparator { a, b -> LocalAlphabet.compareNaturalIgnoreCase(a.normalizedFilename(), b.normalizedFilename()) }
    .then(byTitle)
    .then(TIE_BREAKER)

private fun genreComparator(
    alphabet: LocalAlphabet,
    descending: Boolean,
    secondary: Comparator<Song>,
): Comparator<Song> = compareBy<Song> { it.normalizedGenre() == null }
    .thenComparator { a, b ->
        val ga = a.normalizedGenre().orEmpty()
        val gb = b.normalizedGenre().orEmpty()
        if (descending) alphabet.compare(gb, ga) else alphabet.compare(ga, gb)
    }
    .then(secondary)

private fun yearComparator(
    descending: Boolean,
    secondary: Comparator<Song>,
): Comparator<Song> = if (descending) {
    compareByDescending<Song> { it.normalizedYear() ?: Int.MIN_VALUE }.then(secondary)
} else {
    compareBy<Song> { it.normalizedYear() ?: Int.MAX_VALUE }.then(secondary)
}

private fun sampleRateComparator(
    descending: Boolean,
    byTitle: Comparator<Song>,
): Comparator<Song> = if (descending) {
    compareByDescending<Song> { it.normalizedSampleRateHz() ?: 0 }
        .thenByDescending { it.normalizedBitsPerSample() ?: 0 }
        .then(byTitle)
        .thenBy { it.videoId }
} else {
    compareBy<Song> { it.normalizedSampleRateHz() == null }
        .thenBy { it.normalizedSampleRateHz() ?: Int.MAX_VALUE }
        .thenBy { it.normalizedBitsPerSample() ?: Int.MAX_VALUE }
        .then(byTitle)
        .thenBy { it.videoId }
}

private fun durationComparator(
    descending: Boolean,
    byTitle: Comparator<Song>,
): Comparator<Song> = if (descending) {
    compareByDescending<Song> { parseDurationSeconds(it.durationText) ?: -1 }
        .then(byTitle)
        .thenBy { it.videoId }
} else {
    compareBy<Song> { parseDurationSeconds(it.durationText) ?: Int.MAX_VALUE }
        .then(byTitle)
        .thenBy { it.videoId }
}

private fun filenameComparator(
    descending: Boolean,
    byTitle: Comparator<Song>,
): Comparator<Song> = if (descending) {
    Comparator<Song> { a, b -> LocalAlphabet.compareNaturalIgnoreCase(b.normalizedFilename(), a.normalizedFilename()) }
        .then(byTitle)
        .thenBy { it.videoId }
} else {
    Comparator<Song> { a, b -> LocalAlphabet.compareNaturalIgnoreCase(a.normalizedFilename(), b.normalizedFilename()) }
        .then(byTitle)
        .thenBy { it.videoId }
}

private fun folderPathComparator(
    descending: Boolean,
    byTitle: Comparator<Song>,
): Comparator<Song> = compareBy<Song> { it.normalizedFolderPath() == null }
    .thenComparator { a, b ->
        val pa = a.normalizedFolderPath().orEmpty()
        val pb = b.normalizedFolderPath().orEmpty()
        if (descending) LocalAlphabet.compareNaturalPathIgnoreCase(pb, pa)
        else LocalAlphabet.compareNaturalPathIgnoreCase(pa, pb)
    }
    .thenBy { it.trackNumber == null && it.localDiscNumber == null }
    .thenBy { it.localDiscNumber ?: 1 }
    .thenBy { it.trackNumber ?: Int.MAX_VALUE }
    .thenComparator { a, b -> LocalAlphabet.compareNaturalIgnoreCase(a.normalizedFilename(), b.normalizedFilename()) }
    .then(byTitle)
    .then(TIE_BREAKER)

private fun fileSizeComparator(
    descending: Boolean,
    byTitle: Comparator<Song>,
): Comparator<Song> = if (descending) {
    compareByDescending<Song> { it.normalizedFileSizeBytes() ?: Long.MIN_VALUE }
        .then(byTitle)
        .then(TIE_BREAKER)
} else {
    compareBy<Song> { it.normalizedFileSizeBytes() ?: Long.MAX_VALUE }
        .then(byTitle)
        .then(TIE_BREAKER)
}

private fun dateModifiedComparator(
    descending: Boolean,
    byTitle: Comparator<Song>,
): Comparator<Song> = if (descending) {
    compareByDescending<Song> { it.normalizedDateModifiedSeconds() ?: Long.MIN_VALUE }
        .then(byTitle)
        .then(TIE_BREAKER)
} else {
    compareBy<Song> { it.normalizedDateModifiedSeconds() ?: Long.MAX_VALUE }
        .then(byTitle)
        .then(TIE_BREAKER)
}

private fun dateAddedSecondsComparator(
    descending: Boolean,
    byTitle: Comparator<Song>,
): Comparator<Song> = if (descending) {
    compareByDescending<Song> { it.normalizedDateAddedSeconds() ?: Long.MIN_VALUE }
        .then(byTitle)
        .then(TIE_BREAKER)
} else {
    compareBy<Song> { it.normalizedDateAddedSeconds() ?: Long.MAX_VALUE }
        .then(byTitle)
        .then(TIE_BREAKER)
}

/** Group dates/years/sample rates reflect the strongest tagged track in the group. Missing values sort last. */
internal fun List<LocalGroup>.sortedLocalGroups(
    order: LocalMusicSort,
    alphabet: LocalAlphabet,
): List<LocalGroup> {
    // Keep the built-in Offline Liked playlist pinned first in the Local Playlists tab.
    if (any { OfflinePlaylists.isLikedPage(it.browseId) }) {
        val (pinned, rest) = partition { OfflinePlaylists.isLikedPage(it.browseId) }
        return pinned + rest.sortedLocalGroups(order, alphabet)
    }
    val byTitle = Comparator<LocalGroup> { first, second ->
        alphabet.compareExplicit(first.title, first.sortTitle, second.title, second.sortTitle)
    }.thenBy { it.browseId }
    return when (order) {
        LocalMusicSort.TITLE_ASC, LocalMusicSort.FILENAME_ASC, LocalMusicSort.ALBUM_ASC,
        LocalMusicSort.TRACK_NUMBER_ASC, LocalMusicSort.FOLDER_PATH_ASC -> sortedWith(byTitle)
        LocalMusicSort.TITLE_DESC, LocalMusicSort.FILENAME_DESC, LocalMusicSort.ALBUM_DESC,
        LocalMusicSort.TRACK_NUMBER_DESC, LocalMusicSort.FOLDER_PATH_DESC -> sortedWith(byTitle.reversed())
        LocalMusicSort.ARTIST_ASC -> sortedWith(
            compareBy<LocalGroup> { it.subtitle.isBlank() }
                .thenComparator { a, b ->
                    alphabet.compareExplicit(a.subtitle.trim(), a.sortSubtitle, b.subtitle.trim(), b.sortSubtitle)
                }
                .then(byTitle),
        )
        LocalMusicSort.ARTIST_DESC -> sortedWith(
            compareBy<LocalGroup> { it.subtitle.isBlank() }
                .thenComparator { a, b ->
                    alphabet.compareExplicit(b.subtitle.trim(), b.sortSubtitle, a.subtitle.trim(), a.sortSubtitle)
                }
                .then(byTitle),
        )
        LocalMusicSort.FILE_SIZE_DESC -> map { g -> g to g.songs.sumOf { it.normalizedFileSizeBytes() ?: 0L } }
            .sortedWith(
                compareBy<Pair<LocalGroup, Long>> { it.second <= 0L }
                    .thenByDescending { it.second }
                    .thenComparator { a, b -> byTitle.compare(a.first, b.first) },
            )
            .map { it.first }
        LocalMusicSort.FILE_SIZE_ASC -> map { g -> g to g.songs.sumOf { it.normalizedFileSizeBytes() ?: 0L } }
            .sortedWith(
                compareBy<Pair<LocalGroup, Long>> { it.second <= 0L }
                    .thenBy { it.second }
                    .thenComparator { a, b -> byTitle.compare(a.first, b.first) },
            )
            .map { it.first }
        LocalMusicSort.YEAR_DESC -> map { g -> g to (g.songs.mapNotNull { it.normalizedYear() }.maxOrNull() ?: Int.MIN_VALUE) }
            .sortedWith(compareByDescending<Pair<LocalGroup, Int>> { it.second }.thenComparator { a, b -> byTitle.compare(a.first, b.first) })
            .map { it.first }
        LocalMusicSort.YEAR_ASC -> map { g -> g to (g.songs.mapNotNull { it.normalizedYear() }.minOrNull() ?: Int.MAX_VALUE) }
            .sortedWith(compareBy<Pair<LocalGroup, Int>> { it.second }.thenComparator { a, b -> byTitle.compare(a.first, b.first) })
            .map { it.first }
        LocalMusicSort.DURATION_DESC -> map { g -> g to g.songs.sumOf { parseDurationSeconds(it.durationText) ?: 0 } }
            .sortedWith(compareByDescending<Pair<LocalGroup, Int>> { it.second }.thenComparator { a, b -> byTitle.compare(a.first, b.first) })
            .map { it.first }
        LocalMusicSort.DURATION_ASC -> map { g -> g to g.songs.sumOf { parseDurationSeconds(it.durationText) ?: 0 } }
            .sortedWith(compareBy<Pair<LocalGroup, Int>> { it.second }.thenComparator { a, b -> byTitle.compare(a.first, b.first) })
            .map { it.first }
        LocalMusicSort.SAMPLE_RATE_DESC -> map { g -> g to (g.songs.mapNotNull { it.normalizedSampleRateHz() }.maxOrNull() ?: 0) }
            .sortedWith(compareByDescending<Pair<LocalGroup, Int>> { it.second }.thenComparator { a, b -> byTitle.compare(a.first, b.first) })
            .map { it.first }
        LocalMusicSort.SAMPLE_RATE_ASC -> map { g -> g to (g.songs.mapNotNull { it.normalizedSampleRateHz() }.minOrNull() ?: Int.MAX_VALUE) }
            .sortedWith(compareBy<Pair<LocalGroup, Int>> { it.second }.thenComparator { a, b -> byTitle.compare(a.first, b.first) })
            .map { it.first }
        LocalMusicSort.TRACK_COUNT_DESC -> sortedWith(
            compareByDescending<LocalGroup> { it.songs.size }.then(byTitle),
        )
        LocalMusicSort.TRACK_COUNT_ASC -> sortedWith(
            compareBy<LocalGroup> { it.songs.size }.then(byTitle),
        )
        LocalMusicSort.GENRE_ASC, LocalMusicSort.GENRE_DESC -> {
            val byGenre = map { group ->
                group to group.songs.firstNotNullOfOrNull { it.normalizedGenre() }
            }
            val cmp = compareBy<Pair<LocalGroup, String?>> { it.second == null }
                .thenComparator { a, b ->
                    val ga = a.second.orEmpty()
                    val gb = b.second.orEmpty()
                    if (order == LocalMusicSort.GENRE_ASC) alphabet.compare(ga, gb) else alphabet.compare(gb, ga)
                }
                .thenComparator { a, b -> byTitle.compare(a.first, b.first) }
            byGenre.sortedWith(cmp).map { it.first }
        }
        LocalMusicSort.DATE_MODIFIED, LocalMusicSort.DATE_MODIFIED_OLDEST -> {
            val dated = map { group ->
                group to group.songs.mapNotNull { it.normalizedDateModifiedSeconds() }.maxOrNull()
            }
            val datedFirst = if (order == LocalMusicSort.DATE_MODIFIED) {
                compareByDescending<Pair<LocalGroup, Long?>> { it.second ?: Long.MIN_VALUE }
            } else {
                compareBy<Pair<LocalGroup, Long?>> { it.second ?: Long.MAX_VALUE }
            }
            dated.sortedWith(datedFirst.thenComparator { a, b -> byTitle.compare(a.first, b.first) })
                .map { it.first }
        }
        LocalMusicSort.DATE_ADDED, LocalMusicSort.DATE_ADDED_OLDEST -> {
            val dated = map { group ->
                group to group.songs.mapNotNull { it.normalizedDateAddedSeconds() }.maxOrNull()
            }
            val datedFirst = if (order == LocalMusicSort.DATE_ADDED) {
                compareByDescending<Pair<LocalGroup, Long?>> { it.second ?: Long.MIN_VALUE }
            } else {
                compareBy<Pair<LocalGroup, Long?>> { it.second ?: Long.MAX_VALUE }
            }
            dated.sortedWith(datedFirst.thenComparator { a, b -> byTitle.compare(a.first, b.first) })
                .map { it.first }
        }
    }
}

/** A device folder's running order, per the sort its top bar menu picked. */
fun List<Song>.sortedForLibrary(order: LocalMusicSort): List<Song> =
    sortedForLibrary(order, LocalAlphabet(Locale.getDefault(), ignoreThe = false))

internal fun List<Song>.sortedForLibrary(
    order: LocalMusicSort,
    alphabet: LocalAlphabet,
): List<Song> {
    val byTitle = titleComparator(alphabet)
    val albumSorts = canonicalAlbumSorts(this)
    val artistSorts = canonicalArtistSorts(this)
    val byAlbumTrack = albumTrackComparator(alphabet, byTitle, canonicalAlbumSort = albumSorts)
    return when (order) {
        LocalMusicSort.TITLE_ASC -> sortedWith(byTitle.then(TIE_BREAKER))
        LocalMusicSort.TITLE_DESC -> sortedWith(byTitle.reversed().then(TIE_BREAKER))
        LocalMusicSort.DATE_ADDED -> sortedWith(dateAddedSecondsComparator(descending = true, byTitle))
        LocalMusicSort.DATE_ADDED_OLDEST -> sortedWith(dateAddedSecondsComparator(descending = false, byTitle))
        LocalMusicSort.DATE_MODIFIED -> sortedWith(dateModifiedComparator(descending = true, byTitle))
        LocalMusicSort.DATE_MODIFIED_OLDEST -> sortedWith(dateModifiedComparator(descending = false, byTitle))
        LocalMusicSort.GENRE_ASC -> sortedWith(genreComparator(alphabet, descending = false, byAlbumTrack))
        LocalMusicSort.GENRE_DESC -> sortedWith(genreComparator(alphabet, descending = true, byAlbumTrack))
        LocalMusicSort.ARTIST_ASC -> sortedWith(artistComparator(alphabet, descending = false, byAlbumTrack, artistSorts))
        LocalMusicSort.ARTIST_DESC -> sortedWith(artistComparator(alphabet, descending = true, byAlbumTrack, artistSorts))
        LocalMusicSort.ALBUM_ASC -> sortedWith(byAlbumTrack)
        LocalMusicSort.ALBUM_DESC -> sortedWith(albumTrackComparator(alphabet, byTitle, descendingAlbum = true, canonicalAlbumSort = albumSorts))
        LocalMusicSort.YEAR_DESC -> sortedWith(yearComparator(descending = true, byAlbumTrack))
        LocalMusicSort.YEAR_ASC -> sortedWith(yearComparator(descending = false, byAlbumTrack))
        LocalMusicSort.DURATION_DESC -> sortedWith(durationComparator(descending = true, byTitle))
        LocalMusicSort.DURATION_ASC -> sortedWith(durationComparator(descending = false, byTitle))
        LocalMusicSort.FILENAME_ASC -> sortedWith(filenameComparator(descending = false, byTitle))
        LocalMusicSort.FILENAME_DESC -> sortedWith(filenameComparator(descending = true, byTitle))
        LocalMusicSort.FOLDER_PATH_ASC -> sortedWith(folderPathComparator(descending = false, byTitle))
        LocalMusicSort.FOLDER_PATH_DESC -> sortedWith(folderPathComparator(descending = true, byTitle))
        LocalMusicSort.FILE_SIZE_DESC -> sortedWith(fileSizeComparator(descending = true, byTitle))
        LocalMusicSort.FILE_SIZE_ASC -> sortedWith(fileSizeComparator(descending = false, byTitle))
        LocalMusicSort.SAMPLE_RATE_DESC -> sortedWith(sampleRateComparator(descending = true, byTitle))
        LocalMusicSort.SAMPLE_RATE_ASC -> sortedWith(sampleRateComparator(descending = false, byTitle))
        LocalMusicSort.TRACK_NUMBER_ASC -> sortedWith(
            compareBy<Song> { it.trackNumber == null && it.localDiscNumber == null }
                .thenBy { it.normalizedAlbum() == null }
                .thenComparator { a, b ->
                    val aa = a.normalizedAlbum().orEmpty()
                    val ab = b.normalizedAlbum().orEmpty()
                    alphabet.compareExplicit(
                        aa,
                        albumSorts[aa.lowercase(Locale.ROOT)] ?: a.normalizedAlbumSort(),
                        ab,
                        albumSorts[ab.lowercase(Locale.ROOT)] ?: b.normalizedAlbumSort(),
                    )
                }
                .thenBy { it.localDiscNumber ?: 1 }
                .thenBy { it.trackNumber ?: Int.MAX_VALUE }
                .thenComparator { a, b -> LocalAlphabet.compareNaturalIgnoreCase(a.normalizedFilename(), b.normalizedFilename()) }
                .then(byTitle).then(TIE_BREAKER),
        )
        LocalMusicSort.TRACK_NUMBER_DESC -> sortedWith(
            compareBy<Song> { it.trackNumber == null && it.localDiscNumber == null }
                .thenBy { it.normalizedAlbum() == null }
                .thenComparator { a, b ->
                    val aa = a.normalizedAlbum().orEmpty()
                    val ab = b.normalizedAlbum().orEmpty()
                    alphabet.compareExplicit(
                        aa,
                        albumSorts[aa.lowercase(Locale.ROOT)] ?: a.normalizedAlbumSort(),
                        ab,
                        albumSorts[ab.lowercase(Locale.ROOT)] ?: b.normalizedAlbumSort(),
                    )
                }
                .thenByDescending { it.localDiscNumber ?: 1 }
                .thenByDescending { it.trackNumber ?: Int.MIN_VALUE }
                .thenComparator { a, b -> LocalAlphabet.compareNaturalIgnoreCase(b.normalizedFilename(), a.normalizedFilename()) }
                .then(byTitle).then(TIE_BREAKER),
        )
        LocalMusicSort.TRACK_COUNT_DESC, LocalMusicSort.TRACK_COUNT_ASC -> sortedWith(byTitle.then(TIE_BREAKER))
    }
}

/** A release, artist, album-artist, or playlist page's running order, per its [SongSort]. */
internal fun List<Song>.sortedForDetailPage(
    sort: SongSort,
    alphabet: LocalAlphabet = LocalAlphabet(Locale.getDefault(), ignoreThe = false),
    defaultDateOrderNewestFirst: Boolean = true,
): List<Song> {
    val byTitle = titleComparator(alphabet)
    val albumSorts = canonicalAlbumSorts(this)
    val artistSorts = canonicalArtistSorts(this)
    val byAlbumTrack = albumTrackComparator(alphabet, byTitle, canonicalAlbumSort = albumSorts)
    // Keep album -> disc -> track order for local/tagged libraries; preserve pure
    // alphabetical tie-breaking on online playlists whose tracks carry no track numbers.
    val secondaryOrder = if (any { it.trackNumber != null || it.localDiscNumber != null }) {
        byAlbumTrack
    } else {
        byTitle.then(TIE_BREAKER)
    }
    return when (sort) {
        SongSort.DEFAULT -> this
        // Group by album (no-op on a single album, prevents interleaving Track 1s on
        // Album Artist / Artist pages), then disc number, then track number.
        // Untagged rows go after tagged ones in their original order.
        SongSort.TRACK_NUMBER -> if (none { it.trackNumber != null || it.localDiscNumber != null }) {
            this
        } else {
            withIndex()
                .sortedWith(
                    compareBy<IndexedValue<Song>> { (_, song) -> song.trackNumber == null && song.localDiscNumber == null }
                        .thenBy { (_, song) -> song.normalizedAlbum() == null }
                        .thenComparator { (_, a), (_, b) ->
                            val aa = a.normalizedAlbum().orEmpty()
                            val ab = b.normalizedAlbum().orEmpty()
                            alphabet.compareExplicit(
                                aa,
                                albumSorts[aa.lowercase(Locale.ROOT)] ?: a.normalizedAlbumSort(),
                                ab,
                                albumSorts[ab.lowercase(Locale.ROOT)] ?: b.normalizedAlbumSort(),
                            )
                        }
                        .thenBy { (_, song) -> song.localDiscNumber ?: 1 }
                        .thenBy { (_, song) -> song.trackNumber ?: Int.MAX_VALUE }
                        .thenBy { (position, _) -> position },
                )
                .map { it.value }
        }
        SongSort.TRACK_NUMBER_DESC -> if (none { it.trackNumber != null || it.localDiscNumber != null }) {
            this
        } else {
            withIndex()
                .sortedWith(
                    compareBy<IndexedValue<Song>> { (_, song) -> song.trackNumber == null && song.localDiscNumber == null }
                        .thenBy { (_, song) -> song.normalizedAlbum() == null }
                        .thenComparator { (_, a), (_, b) ->
                            val aa = a.normalizedAlbum().orEmpty()
                            val ab = b.normalizedAlbum().orEmpty()
                            alphabet.compareExplicit(
                                aa,
                                albumSorts[aa.lowercase(Locale.ROOT)] ?: a.normalizedAlbumSort(),
                                ab,
                                albumSorts[ab.lowercase(Locale.ROOT)] ?: b.normalizedAlbumSort(),
                            )
                        }
                        .thenByDescending { (_, song) -> song.localDiscNumber ?: 1 }
                        .thenByDescending { (_, song) -> song.trackNumber ?: Int.MIN_VALUE }
                        .thenBy { (position, _) -> position },
                )
                .map { it.value }
        }
        SongSort.TITLE_ASC -> sortedWith(byTitle.then(TIE_BREAKER))
        SongSort.TITLE_DESC -> sortedWith(byTitle.reversed().then(TIE_BREAKER))
        SongSort.ARTIST_ASC -> sortedWith(artistComparator(alphabet, descending = false, secondaryOrder, artistSorts))
        SongSort.ARTIST_DESC -> sortedWith(artistComparator(alphabet, descending = true, secondaryOrder, artistSorts))
        SongSort.ALBUM_ASC -> sortedWith(byAlbumTrack)
        SongSort.ALBUM_DESC -> sortedWith(albumTrackComparator(alphabet, byTitle, descendingAlbum = true, canonicalAlbumSort = albumSorts))
        SongSort.GENRE_ASC -> sortedWith(genreComparator(alphabet, descending = false, secondaryOrder))
        SongSort.GENRE_DESC -> sortedWith(genreComparator(alphabet, descending = true, secondaryOrder))
        SongSort.YEAR_DESC -> sortedWith(yearComparator(descending = true, secondaryOrder))
        SongSort.YEAR_ASC -> sortedWith(yearComparator(descending = false, secondaryOrder))
        SongSort.DATE_ADDED_ASC, SongSort.DATE_ADDED_DESC -> {
            val descending = sort == SongSort.DATE_ADDED_DESC
            when {
                any { it.playlistAddedOrdinal != null } -> {
                    val cmp = if (descending) {
                        compareByDescending<IndexedValue<Song>> { it.value.playlistAddedOrdinal ?: Long.MIN_VALUE }
                            .thenBy { it.index }
                    } else {
                        compareBy<IndexedValue<Song>> { it.value.playlistAddedOrdinal ?: Long.MAX_VALUE }
                            .thenByDescending { it.index }
                    }
                    withIndex().sortedWith(cmp).map { it.value }
                }
                any { it.normalizedDateAddedSeconds() != null } ->
                    sortedWith(dateAddedSecondsComparator(descending = descending, byTitle))
                else -> {
                    val cmp = if (descending) {
                        compareByDescending<IndexedValue<Song>> { (pos, _) ->
                            if (defaultDateOrderNewestFirst) (size - pos).toLong() else (pos + 1).toLong()
                        }.thenBy { it.index }
                    } else {
                        compareBy<IndexedValue<Song>> { (pos, _) ->
                            if (defaultDateOrderNewestFirst) (size - pos).toLong() else (pos + 1).toLong()
                        }.thenByDescending { it.index }
                    }
                    withIndex().sortedWith(cmp).map { it.value }
                }
            }
        }
        SongSort.DATE_MODIFIED_ASC -> sortedWith(dateModifiedComparator(descending = false, byTitle))
        SongSort.DATE_MODIFIED_DESC -> sortedWith(dateModifiedComparator(descending = true, byTitle))
        SongSort.DURATION_DESC -> sortedWith(durationComparator(descending = true, byTitle))
        SongSort.DURATION_ASC -> sortedWith(durationComparator(descending = false, byTitle))
        SongSort.FILENAME_ASC -> sortedWith(filenameComparator(descending = false, byTitle))
        SongSort.FILENAME_DESC -> sortedWith(filenameComparator(descending = true, byTitle))
        SongSort.FOLDER_PATH_ASC -> sortedWith(folderPathComparator(descending = false, byTitle))
        SongSort.FOLDER_PATH_DESC -> sortedWith(folderPathComparator(descending = true, byTitle))
        SongSort.FILE_SIZE_DESC -> sortedWith(fileSizeComparator(descending = true, byTitle))
        SongSort.FILE_SIZE_ASC -> sortedWith(fileSizeComparator(descending = false, byTitle))
        SongSort.SAMPLE_RATE_DESC -> sortedWith(sampleRateComparator(descending = true, byTitle))
        SongSort.SAMPLE_RATE_ASC -> sortedWith(sampleRateComparator(descending = false, byTitle))
        SongSort.TRACK_COUNT_DESC, SongSort.TRACK_COUNT_ASC -> this
    }
}
