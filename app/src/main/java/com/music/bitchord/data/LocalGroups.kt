package com.music.bitchord.data

import com.music.bitchord.data.model.BrowseType
import com.music.bitchord.data.model.Song
import com.music.bitchord.data.settings.LocalMusicSort
import com.music.bitchord.download.DownloadedCollection
import com.music.bitchord.download.Downloads
import java.text.Normalizer
import java.util.Locale

/**
 * One album, playlist or artist inside a device folder, opened from the
 * folder's Albums or Artists tab as a page of its own — the same release page
 * an album off YouTube gets, not a list drawn inline in the folder.
 *
 * [browseId] is what makes it a page. A release downloaded whole is its own
 * download record's page ([Downloads.pageIdFor]); anything grouped off tags is
 * a [LocalGroups] id naming the folder and the name, so the page can be read
 * again after a delete or a rescan, or reopened from the player's "Playing
 * from", without anything having to hold on to the rows.
 */
data class LocalGroup(
    val browseId: String,
    val title: String,
    /** The credit under the title: an album's artist, or blank. */
    val subtitle: String,
    val thumbnailUrl: String?,
    /** [BrowseType.ALBUM], [BrowseType.PLAYLIST] for a playlist downloaded whole, [BrowseType.OTHER] for an artist. */
    val type: BrowseType,
    /** In the release's own order — see [sortedForAlbum]. */
    val songs: List<Song>,
    /** The record this was downloaded whole under; null for a tag grouping. */
    val downloadId: String? = null,
    /** Optional embedded sort key (`ALBUMSORT`, `ARTISTSORT`, `ALBUMARTISTSORT`). */
    val sortTitle: String? = null,
    /** Optional embedded sort key for [subtitle] (album's `ALBUMARTISTSORT` / `ARTISTSORT`). */
    val sortSubtitle: String? = null,
) {
    /** Display text or embedded sort tag when present (used by sorting and the A–Z jump rail). */
    val effectiveSortTitle: String get() = sortTitle?.takeIf { it.isNotBlank() } ?: title
}

/**
 * The albums and artists a device folder's tracks group into, and the page ids
 * those groupings are addressed by.
 *
 * Kept out of the UI because both sides need it: the folder draws the
 * groupings, and the view model has to rebuild one from a fresh listing when
 * its page is reloaded or reopened by id.
 */
object LocalGroups {
    /**
     * Under `local:` like every other page whose tracks are already on the
     * device — which is what keeps the download button off it — but in a
     * segment of its own, so it is never mistaken for one of the folders.
     */
    const val PREFIX = "local:group:"
    const val VARIOUS_ARTISTS = "Various Artists"
    private val VARIOUS_ARTISTS_LOWER = VARIOUS_ARTISTS.lowercase(Locale.ROOT)
    private const val ALBUM = "album"
    private const val ARTIST = "artist"
    private const val ALBUM_ARTIST = "album-artist"
    private const val RELEASE = "release"
    private const val FOLDER = "folder"
    private const val GENRE = "genre"
    private const val YEAR = "year"

    private val VARIOUS_ARTISTS_ALIASES = setOf(
        "various artists",
        "various",
        "va",
        "v.a.",
        "v.a",
    )

    /**
     * Normalizes an explicit `ALBUMARTIST` tag, collapsing common compilation aliases
     * (`Various Artists`, `various artists`, `Various`, `VA`, `V.A.`) into [VARIOUS_ARTISTS].
     */
    fun normalizeAlbumArtist(raw: String?): String? {
        val trimmed = raw?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        return if (trimmed.lowercase(Locale.ROOT) in VARIOUS_ARTISTS_ALIASES) VARIOUS_ARTISTS else trimmed
    }

    /**
     * Resolves the display credit for a single album's tracks (Poweramp / UAPP / HiBy standard):
     * - Explicit `ALBUMARTIST` tags win when present (normalized via [normalizeAlbumArtist]);
     *   any `Various Artists` tag or conflicting explicit album artists resolve to [VARIOUS_ARTISTS].
     * - When no track carries an explicit `ALBUMARTIST`, splits each track's artists via
     *   [LocalArtistSplitter] (protecting atomic comma bands like `"Tyler, The Creator"` and
     *   library-learned album artists) and computes the artist intersection across tracks:
     *   a solo album with comma/feat. collaborations (`"Bruno Mars"` + `"Bruno Mars, Cardi B"`)
     *   keeps `"Bruno Mars"`, while genuinely unrelated tracks resolve to [VARIOUS_ARTISTS].
     */
    fun resolvedAlbumCredit(
        songs: List<Song>,
        libraryProtected: Set<String> = emptySet(),
    ): String {
        if (songs.isEmpty()) return ""
        val explicit = LinkedHashMap<String, String>()
        for (song in songs) {
            val normalized = normalizeAlbumArtist(song.localAlbumArtist) ?: continue
            if (normalized == VARIOUS_ARTISTS) return VARIOUS_ARTISTS
            explicit.putIfAbsent(normalized.lowercase(Locale.ROOT), normalized)
            if (explicit.size > 1) return VARIOUS_ARTISTS
        }
        if (explicit.size == 1) return explicit.values.first()

        var commonKeys: MutableSet<String>? = null
        val displayByKey = LinkedHashMap<String, String>()
        val leadCounts = HashMap<String, Int>()
        var creditedTracks = 0
        for (song in songs) {
            val parts = LocalArtistSplitter.split(song.artist, libraryProtected)
            if (parts.isEmpty()) continue
            creditedTracks++
            val trackKeys = LinkedHashSet<String>(parts.size)
            for ((idx, rawPart) in parts.withIndex()) {
                val normalized = normalizeAlbumArtist(rawPart) ?: rawPart
                if (normalized == VARIOUS_ARTISTS) return VARIOUS_ARTISTS
                val key = normalized.lowercase(Locale.ROOT)
                trackKeys.add(key)
                displayByKey.putIfAbsent(key, normalized)
                if (idx == 0) {
                    leadCounts[key] = (leadCounts[key] ?: 0) + 1
                }
            }
            if (commonKeys == null) {
                commonKeys = LinkedHashSet(trackKeys)
            } else {
                commonKeys.retainAll(trackKeys)
                if (commonKeys.isEmpty()) return VARIOUS_ARTISTS
            }
        }
        val winners = commonKeys ?: return ""
        val bestKey = winners.maxByOrNull { leadCounts[it] ?: 0 } ?: return ""
        val bestLeads = leadCounts[bestKey] ?: 0
        // Require strict lead majority so featured-only guests ("A feat. C" + "B feat. C")
        // or incidental cross-appearances ("A" + "B feat. A") still resolve to Various Artists.
        if (bestLeads <= creditedTracks / 2) return VARIOUS_ARTISTS
        return displayByKey[bestKey].orEmpty()
    }

    fun albumPageId(folderId: String, name: String): String = pageId(ALBUM, folderId, name)

    fun artistPageId(folderId: String, name: String): String = pageId(ARTIST, folderId, name)

    fun albumArtistPageId(folderId: String, name: String): String = pageId(ALBUM_ARTIST, folderId, name)

    /** One directory on the device, by its full path — see [foldersOf]. */
    fun directoryPageId(folderId: String, path: String): String = pageId(FOLDER, folderId, path)

    fun genrePageId(folderId: String, name: String): String = pageId(GENRE, folderId, name)

    fun yearPageId(folderId: String, year: String): String = pageId(YEAR, folderId, year)

    // `local:group:album:downloads:Some: Name` — the folder id is always
    // `local:<word>`, so only its word is stored and the name, which may hold
    // colons of its own, is everything after it.
    private fun pageId(kind: String, folderId: String, name: String) =
        "$PREFIX$kind:${folderId.removePrefix("local:")}:$name"

    private val KINDS = setOf(ALBUM, ARTIST, FOLDER, ALBUM_ARTIST, RELEASE, GENRE, YEAR)

    private class Parsed(val kind: String, val folderId: String, val name: String)

    private fun parse(browseId: String?): Parsed? {
        if (browseId == null || !browseId.startsWith(PREFIX)) return null
        val parts = browseId.removePrefix(PREFIX).split(':', limit = 3)
        if (parts.size != 3 || parts[0] !in KINDS || parts[1].isEmpty()) return null
        return Parsed(parts[0], "local:" + parts[1], parts[2])
    }

    /** The device folder [browseId] groups part of, or null if it isn't a grouping. */
    fun folderOf(browseId: String?): String? = parse(browseId)?.folderId

    /** What kind of page [browseId] is, or null if it isn't a grouping. */
    fun typeOf(browseId: String): BrowseType? =
        parse(browseId)?.let {
            when (it.kind) {
                ALBUM, RELEASE -> BrowseType.ALBUM
                // A directory is a list somebody put together by hand, which is
                // what a playlist is too — and it plays like one.
                FOLDER, GENRE, YEAR -> BrowseType.PLAYLIST
                else -> BrowseType.OTHER
            }
        }

    fun isArtist(browseId: String?): Boolean = parse(browseId)?.kind in setOf(ARTIST, ALBUM_ARTIST)

    fun isAlbumArtist(browseId: String?): Boolean = parse(browseId)?.kind == ALBUM_ARTIST

    fun isAlbum(browseId: String?): Boolean = parse(browseId)?.kind in setOf(ALBUM, RELEASE)

    fun isDirectory(browseId: String?): Boolean = parse(browseId)?.kind == FOLDER

    fun isGenre(browseId: String?): Boolean = parse(browseId)?.kind == GENRE

    fun isYear(browseId: String?): Boolean = parse(browseId)?.kind == YEAR

    /** The rows of [folderSongs] the grouping [browseId] names, in the order its page lists them. */
    fun songsOf(browseId: String, folderSongs: List<Song>, useCachedGroup: Boolean = true): List<Song> {
        if (useCachedGroup && folderSongs.isNotEmpty()) {
            val prefix = listPrefix(folderSongs)
            groupByIdCache[browseId]?.takeIf { it.first == prefix }?.let { return it.second.songs }
        }
        val group = parse(browseId) ?: return emptyList()
        return when (group.kind) {
            ALBUM -> folderSongs.filter { it.albumName?.trim().equals(group.name.trim(), ignoreCase = true) }.sortedForAlbum()
            RELEASE -> {
                val keys = releaseKeysFor(folderSongs)
                folderSongs.filter { keys[it] == group.name }.sortedForAlbum()
            }
            ALBUM_ARTIST -> {
                val credits = effectiveAlbumArtistsFor(folderSongs)
                folderSongs.filter { (credits[it] ?: it.albumCredit()).equals(group.name, ignoreCase = true) }.sortedByTitle()
            }
            FOLDER -> {
                val target = group.name.replace('\\', '/').trimEnd('/').ifEmpty { "/" }
                val prefix = if (target == "/") "/" else "$target/"
                folderSongs.filter { song ->
                    val dir = song.directory() ?: return@filter false
                    dir == target || dir.startsWith(prefix)
                }.sortedForFolder()
            }
            GENRE -> folderSongs.filter { it.matchesGenreKey(group.name) }.sortedByTitle()
            YEAR -> folderSongs.filter { it.yearKey() == group.name }.sortedByTitle()
            else -> {
                val protectedNames = LocalArtistSplitter.protectedNamesFromLibrary(folderSongs)
                val targetLower = group.name.trim().lowercase(Locale.ROOT)
                folderSongs.filter { song ->
                    LocalArtistSplitter.split(song.artist, protectedNames)
                        .any { it.lowercase(Locale.ROOT) == targetLower }
                }.sortedByTitle()
            }
        }
    }

    /**
     * The Albums tab: the releases downloaded whole, then whatever else the
     * files' own album tags group up.
     *
     * The two are merged rather than shown as separate sections because they are
     * the same kind of thing to whoever is looking for one — a folder of songs
     * with a name they remember. What matters is only that the *named* ones win
     * a collision: an album downloaded whole also stamps its name onto each of
     * its tracks (see `withAlbum` in MainActivity), so without this every one of
     * them would appear twice, once with its cover and once without.
     *
     * A playlist cannot be derived from tags at all — its tracks are off forty
     * different releases and none of them says which playlist it was pulled
     * from — so [collections] is the only way one appears here. Empty for
     * Local Music, where nothing was asked for through this app.
     *
     * Releases lead within their own alphabetical run rather than being sorted
     * together, because a tag grouping is a guess and a recorded release is not.
     */
    fun albumsOf(
        folderId: String,
        songs: List<Song>,
        collections: List<DownloadedCollection>,
        singlesTitle: String? = null,
    ): List<LocalGroup> {
        val asked = collections.map { collection ->
            LocalGroup(
                browseId = Downloads.pageIdFor(collection.id),
                title = collection.title,
                // A playlist's tracks are off forty releases, so the first
                // one's artist is no credit for it.
                subtitle = collection.subtitle.ifBlank {
                    if (collection.playlist) "" else collection.songs.firstOrNull()?.artist.orEmpty()
                },
                thumbnailUrl = collection.thumbnailUrl
                    ?.takeIf(String::isNotBlank)
                    ?.takeUnless(LocalArtwork::isKnownMissing)
                    ?: bestCover(collection.songs),
                type = if (collection.playlist) BrowseType.PLAYLIST else BrowseType.ALBUM,
                songs = collection.songs,
                downloadId = collection.id,
            )
        }
        val claimed = asked.mapTo(HashSet()) { it.title.lowercase(Locale.ROOT) }
        val protectedNames = LocalArtistSplitter.protectedNamesFromLibrary(songs)
        val releaseKeys = if (folderId == "local:all") releaseKeysFor(songs) else null
        val derived = songs
            .groupBy {
                if (releaseKeys != null) releaseKeys[it]
                else it.albumName?.trim()?.takeIf(String::isNotEmpty)?.lowercase(Locale.ROOT)
            }
            .mapNotNull { (key, group) ->
                val name = group.first().albumName?.trim()?.takeIf(String::isNotEmpty) ?: singlesTitle
                // Null is every track that never said what release it was off,
                // and there is no row to draw for "no album" — those are the
                // Songs tab's and nothing else's.
                if (name == null || name.lowercase(Locale.ROOT) in claimed) return@mapNotNull null
                album(folderId, name, group, protectedNames).let { album ->
                    if (folderId == "local:all" && key != null) album.copy(browseId = pageId(RELEASE, folderId, key)) else album
                }
            }
        return (asked + derived).sortedWith(
            compareByDescending<LocalGroup> { it.downloadId != null }
                .thenBy { it.title.lowercase(Locale.ROOT) },
        )
    }

    /**
     * The Artists tab, by name. No cover of their own: a track's sleeve is not
     * a picture of whoever made it, so the page opens on a placeholder.
     */
    fun artistsOf(folderId: String, songs: List<Song>, albumArtists: Boolean = false): List<LocalGroup> {
        if (!albumArtists) {
            val protectedNames = LocalArtistSplitter.protectedNamesFromLibrary(songs)
            val buckets = LinkedHashMap<String, ArrayList<Song>>()
            val displayByKey = HashMap<String, String>()
            val sortByKey = HashMap<String, String>()
            for (song in songs) {
                val names = LocalArtistSplitter.split(song.artist, protectedNames)
                val singleArtist = names.size == 1
                val artistSort = if (singleArtist) song.normalizedArtistSort() else null
                for (name in names) {
                    val key = name.lowercase(Locale.ROOT)
                    displayByKey.putIfAbsent(key, name)
                    if (artistSort != null) sortByKey.putIfAbsent(key, artistSort)
                    buckets.getOrPut(key) { ArrayList(4) }.add(song)
                }
            }
            return buckets.map { (key, group) ->
                val name = displayByKey[key].orEmpty()
                artist(folderId, name, group, sortTitle = sortByKey[key])
            }.sortedBy { it.effectiveSortTitle.lowercase(Locale.ROOT) }
        }
        val protectedNames = LocalArtistSplitter.protectedNamesFromLibrary(songs)
        val effective = effectiveAlbumArtistsFor(songs)
        val displayByKey = HashMap<String, String>()
        return songs.groupBy { song ->
            val credit = effective[song] ?: song.albumCredit()
            val key = credit.lowercase(Locale.ROOT)
            if (key == VARIOUS_ARTISTS_LOWER) {
                displayByKey[key] = VARIOUS_ARTISTS
            } else {
                displayByKey.putIfAbsent(key, credit)
            }
            key
        }.map { (key, group) ->
            val name = displayByKey[key].orEmpty()
            val sortKey = if (key == VARIOUS_ARTISTS_LOWER) {
                null
            } else {
                group.firstNotNullOfOrNull { it.normalizedAlbumArtistSort() }
                    ?: group.firstNotNullOfOrNull { song ->
                        val parts = LocalArtistSplitter.split(song.artist, protectedNames)
                        if (parts.size == 1 && parts[0].equals(name, ignoreCase = true)) song.normalizedArtistSort() else null
                    }
            }
            artist(folderId, name, group, sortTitle = sortKey).copy(browseId = pageId(ALBUM_ARTIST, folderId, name))
        }.sortedBy { it.effectiveSortTitle.lowercase(Locale.ROOT) }
    }

    /**
     * Fast `(albumsCount, albumArtistsCount)` for the Local Music hub, matching [albumsOf]
     * (`local:all`) and [artistsOf] (`albumArtists = true`) in a single release-key pass without
     * allocating [LocalGroup] objects, sorting tracks, or resolving covers.
     */
    fun hubAlbumCountsOf(songs: List<Song>): Pair<Int, Int> {
        if (songs.isEmpty()) return 0 to 0
        val releaseKeys = releaseKeysFor(songs)
        val albums = HashSet<String>(minOf(songs.size, 256))
        for (song in songs) {
            if (song.albumName.isNullOrBlank()) continue
            val key = releaseKeys[song] ?: continue
            if (key != "untagged") albums.add(key)
        }
        val credits = effectiveAlbumArtistsFor(songs, releaseKeys)
        val albumArtists = HashSet<String>(minOf(songs.size, 256))
        for (song in songs) {
            val credit = (credits[song] ?: song.albumCredit()).trim()
            if (credit.isNotEmpty()) albumArtists.add(credit.lowercase(Locale.ROOT))
        }
        return albums.size to albumArtists.size
    }

    fun albumCountOf(songs: List<Song>): Int = hubAlbumCountsOf(songs).first

    fun albumArtistCountOf(songs: List<Song>): Int = hubAlbumCountsOf(songs).second

    /**
     * The Folders tab: every directory on the device holding any of [songs],
     * the way a file manager would name it, with where it sits under it.
     *
     * A track with no path — one off a file server, or a scanner row that never
     * said — has no directory to be in, and is the Songs tab's alone. Two
     * directories of the same name in different places stay two rows; the
     * subtitle is what tells them apart.
     */
    fun foldersOf(
        folderId: String,
        songs: List<Song>,
        volumeLabels: Map<String, String> = emptyMap(),
        externalFallback: String = "External Storage",
    ): List<LocalGroup> =
        songs.groupBy { it.directory() }
            .mapNotNull { (path, group) ->
                if (path == null) return@mapNotNull null
                folder(folderId, path, group, volumeLabels, externalFallback)
            }
            .sortedWith(
                Comparator<LocalGroup> { a, b -> LocalAlphabet.compareNaturalIgnoreCase(a.title, b.title) }
                    .thenComparator { a, b -> LocalAlphabet.compareNaturalIgnoreCase(a.subtitle, b.subtitle) },
            )

    /**
     * The grouping [browseId] names, rebuilt from [songs] — its own rows, as
     * [songsOf] picks them — or null if it isn't a grouping.
     *
     * For a page opened by its id alone, such as from the player's "Playing
     * from", so it gets the same cover and credit as when its tab row opens it.
     */
    fun groupOf(
        browseId: String,
        songs: List<Song>,
        volumeLabels: Map<String, String> = emptyMap(),
        externalFallback: String = "External Storage",
    ): LocalGroup? {
        if (songs.isNotEmpty()) {
            val prefix = listPrefix(songs)
            groupByIdCache[browseId]?.takeIf { it.first == prefix }?.let { return it.second }
        }
        val group = parse(browseId) ?: return null
        return when (group.kind) {
            ALBUM -> album(group.folderId, group.name, songs)
            RELEASE -> album(group.folderId, songs.firstOrNull()?.albumName.orEmpty(), songs).copy(browseId = browseId)
            ALBUM_ARTIST -> artist(group.folderId, group.name, songs).copy(browseId = browseId)
            FOLDER -> folder(group.folderId, group.name, songs, volumeLabels, externalFallback)
            GENRE -> {
                val title = if (group.name == UNKNOWN_GENRE_KEY) {
                    "Unknown Genre"
                } else {
                    songs.firstNotNullOfOrNull { song ->
                        LocalGenreSplitter.split(song.localGenre)
                            .firstOrNull { it.lowercase(Locale.ROOT) == group.name }
                    } ?: group.name
                }
                genreGroup(group.folderId, group.name, title, songs)
            }
            YEAR -> {
                val title = if (group.name == UNKNOWN_YEAR_KEY) "Unknown Year" else group.name
                yearGroup(group.folderId, group.name, title, songs)
            }
            else -> artist(group.folderId, group.name, songs)
        }
    }

    /**
     * Picks up to [limit] distinct artwork URLs walking from newest to oldest tracks.
     * Deduplicates by both normalized album name (when present) and artwork URI so tracks from
     * the same album with distinct per-track embedded URIs never duplicate squares in a 2x2 collage.
     *
     * When [byDateAdded] is true, runs a single-pass O(N) top-[limit] scan without sorting or
     * copying the full track list.
     */
    fun latestUniqueCovers(
        songs: List<Song>,
        newestFirst: Boolean = false,
        byDateAdded: Boolean = false,
        limit: Int = 4,
    ): List<String> {
        if (songs.isEmpty() || limit <= 0) return emptyList()
        if (byDateAdded) {
            // Single O(N) pass selecting the newest candidate per distinct album (or per cover
            // URI for untagged tracks), avoiding sorting all N songs while preserving full
            // album + cover deduplication.
            class Candidate(
                val cover: String,
                val albumKey: String?,
                val dateAdded: Long,
                val order: Int,
            )
            fun Candidate.isNewerThan(other: Candidate): Boolean =
                dateAdded > other.dateAdded || (dateAdded == other.dateAdded && order < other.order)

            val bestBySlot = HashMap<String, Candidate>()
            for (i in songs.indices) {
                val song = songs[i]
                val cover = (song.localAlbumArtwork?.takeIf(String::isNotBlank)
                    ?: song.thumbnailUrl?.takeIf(String::isNotBlank))
                    ?.takeUnless(LocalArtwork::isKnownMissing)
                    ?: continue
                val dateAdded = song.localDateAddedSeconds ?: 0L
                val albumKey = song.albumName?.trim()?.takeIf(String::isNotEmpty)?.lowercase(Locale.ROOT)
                val slotKey = if (albumKey != null) "a:$albumKey" else "c:$cover"
                val cand = Candidate(cover, albumKey, dateAdded, i)
                val prev = bestBySlot[slotKey]
                if (prev == null || cand.isNewerThan(prev)) {
                    bestBySlot[slotKey] = cand
                }
            }
            if (bestBySlot.isEmpty()) return emptyList()
            val ranked = bestBySlot.values.sortedWith(
                compareByDescending<Candidate> { it.dateAdded }.thenBy { it.order },
            )
            val seenUris = LinkedHashSet<String>(limit * 2)
            val seenAlbums = HashSet<String>(limit * 2)
            val out = ArrayList<String>(limit)
            for (cand in ranked) {
                if (cand.albumKey != null && cand.albumKey in seenAlbums) continue
                if (!seenUris.add(cand.cover)) continue
                if (cand.albumKey != null) seenAlbums.add(cand.albumKey)
                out.add(cand.cover)
                if (out.size >= limit) break
            }
            return out
        }
        val ordered = if (newestFirst) songs else songs.asReversed()
        val seenUris = LinkedHashSet<String>(limit * 2)
        val seenAlbums = HashSet<String>(limit * 2)
        val out = ArrayList<String>(limit)
        for (song in ordered) {
            val cover = (song.localAlbumArtwork?.takeIf(String::isNotBlank)
                ?: song.thumbnailUrl?.takeIf(String::isNotBlank))
                ?.takeUnless(LocalArtwork::isKnownMissing)
                ?: continue
            val albumKey = song.albumName?.trim()?.takeIf(String::isNotEmpty)?.lowercase(Locale.ROOT)
            if (albumKey != null && albumKey in seenAlbums) continue
            if (!seenUris.add(cover)) continue
            if (albumKey != null) seenAlbums.add(albumKey)
            out.add(cover)
            if (out.size >= limit) break
        }
        return out
    }

    /** Resolves the best real cover artwork available across [songs], or null when none exists. */
    fun bestCover(songs: List<Song>): String? =
        LocalArtwork.albumCover(songs)?.takeUnless(LocalArtwork::isKnownMissing)
            ?: songs.firstNotNullOfOrNull {
                (it.localAlbumArtwork?.takeIf(String::isNotBlank)
                    ?: it.thumbnailUrl?.takeIf(String::isNotBlank))
                    ?.takeUnless(LocalArtwork::isKnownMissing)
            }

    private fun album(
        folderId: String,
        name: String,
        songs: List<Song>,
        libraryProtected: Set<String> = emptySet(),
    ): LocalGroup {
        val credit = resolvedAlbumCredit(songs, libraryProtected)
        val albumSort = songs.firstNotNullOfOrNull { it.normalizedAlbumSort() }
        val creditSort = if (credit.equals(VARIOUS_ARTISTS, ignoreCase = true)) {
            null
        } else {
            songs.firstNotNullOfOrNull { it.normalizedAlbumArtistSort() }
                ?: songs.firstNotNullOfOrNull { song ->
                    val parts = LocalArtistSplitter.split(song.artist, libraryProtected)
                    if (parts.size == 1 && parts[0].equals(credit, ignoreCase = true)) song.normalizedArtistSort() else null
                }
        }
        return LocalGroup(
            browseId = albumPageId(folderId, name),
            title = name,
            subtitle = credit,
            thumbnailUrl = bestCover(songs),
            type = BrowseType.ALBUM,
            songs = songs.sortedForAlbum(),
            sortTitle = albumSort,
            sortSubtitle = creditSort,
        )
    }

    private fun artist(
        folderId: String,
        name: String,
        songs: List<Song>,
        sortTitle: String? = null,
    ) = LocalGroup(
        browseId = artistPageId(folderId, name),
        title = name,
        subtitle = "",
        thumbnailUrl = bestCover(songs),
        type = BrowseType.OTHER,
        songs = songs.sortedByTitle(),
        sortTitle = sortTitle,
    )

    private fun folder(
        folderId: String,
        path: String,
        songs: List<Song>,
        volumeLabels: Map<String, String> = emptyMap(),
        externalFallback: String = "External Storage",
    ) = LocalGroup(
        browseId = directoryPageId(folderId, path),
        title = path.externalRoot(volumeLabels, externalFallback)?.takeIf { path == it.first }?.second
            ?: path.substringAfterLast('/').ifBlank { path },
        subtitle = if (path.externalRoot(volumeLabels, externalFallback)?.first == path) ""
            else path.substringBeforeLast('/', "").readablePath(volumeLabels, externalFallback),
        thumbnailUrl = bestCover(songs),
        type = BrowseType.PLAYLIST,
        songs = songs.sortedForFolder(),
    )

    fun genresOf(
        folderId: String,
        songs: List<Song>,
        unknownLabel: String = "Unknown Genre",
    ): List<LocalGroup> {
        val grouped = LinkedHashMap<String, MutableList<Song>>()
        val displayByKey = HashMap<String, String>()
        for (song in songs) {
            val splitGenres = LocalGenreSplitter.split(song.localGenre)
            if (splitGenres.isEmpty()) {
                grouped.getOrPut(UNKNOWN_GENRE_KEY) { ArrayList() }.add(song)
                displayByKey.putIfAbsent(UNKNOWN_GENRE_KEY, unknownLabel)
            } else {
                for (genre in splitGenres) {
                    val key = genre.lowercase(Locale.ROOT)
                    grouped.getOrPut(key) { ArrayList() }.add(song)
                    displayByKey.putIfAbsent(key, genre)
                }
            }
        }
        return grouped.map { (key, group) ->
            genreGroup(folderId, key, displayByKey[key] ?: unknownLabel, group)
        }.sortedWith(
            compareBy<LocalGroup> { it.browseId.endsWith(":$UNKNOWN_GENRE_KEY") }
                .thenBy { it.title.lowercase(Locale.ROOT) },
        )
    }

    fun yearsOf(
        folderId: String,
        songs: List<Song>,
        unknownLabel: String = "Unknown Year",
    ): List<LocalGroup> =
        songs.groupBy { it.yearKey() }
            .map { (key, group) ->
                val title = if (key == UNKNOWN_YEAR_KEY) unknownLabel else key
                yearGroup(folderId, key, title, group)
            }
            .sortedWith(
                compareBy<LocalGroup> { it.browseId.endsWith(":$UNKNOWN_YEAR_KEY") }
                    .thenByDescending { it.title.toIntOrNull() ?: Int.MIN_VALUE },
            )

    private fun genreGroup(folderId: String, key: String, title: String, songs: List<Song>) = LocalGroup(
        browseId = genrePageId(folderId, key),
        title = title,
        subtitle = "",
        thumbnailUrl = bestCover(songs),
        type = BrowseType.PLAYLIST,
        songs = songs.sortedByTitle(),
    )

    private fun yearGroup(folderId: String, key: String, title: String, songs: List<Song>) = LocalGroup(
        browseId = yearPageId(folderId, key),
        title = title,
        subtitle = "",
        thumbnailUrl = bestCover(songs),
        type = BrowseType.PLAYLIST,
        songs = songs.sortedByTitle(),
    )

    private const val UNKNOWN_GENRE_KEY = "__unknown_genre__"
    private const val UNKNOWN_YEAR_KEY = "__unknown_year__"

    private fun Song.matchesGenreKey(targetKey: String): Boolean {
        val splitGenres = LocalGenreSplitter.split(localGenre)
        if (splitGenres.isEmpty()) return targetKey == UNKNOWN_GENRE_KEY
        return splitGenres.any { it.lowercase(Locale.ROOT) == targetKey }
    }

    private fun Song.yearKey(): String =
        localYear?.takeIf { it > 0 }?.toString() ?: UNKNOWN_YEAR_KEY

    private fun Song.albumCredit() = normalizeAlbumArtist(localAlbumArtist) ?: artist

    // Process-scoped cache keyed by the current songs list identity so pushing into
    // Process-scoped cache keyed by the songs list identity + size so pushing into
    // a nested Album/Artist/Folder, switching between Songs / Hi-Res / Recently Added
    // / Albums / Artists / Folders, and pressing Back all hit in 0 ms without
    // wiping each other's cached groupings or sorted lists.
    private val groupTabCache = BoundedLruCache<String, List<LocalGroup>>(16)
    private val sortedGroupTabCache = BoundedLruCache<String, List<LocalGroup>>(24)
    private val groupByIdCache = BoundedLruCache<String, Pair<String, LocalGroup>>(256)
    private val sortedSongsCache = BoundedLruCache<String, List<Song>>(12)
    private val letterPositionsCache = BoundedLruCache<String, Map<String, Int>>(32)
    private val collageCoversCache = BoundedLruCache<String, List<String>>(256)

    private fun listPrefix(songs: List<Song>): String {
        val firstId = songs.firstOrNull()?.videoId.orEmpty()
        val lastId = songs.lastOrNull()?.videoId.orEmpty()
        return "${System.identityHashCode(songs)}:${songs.size}:$firstId:$lastId"
    }

    private fun listScopedKey(songs: List<Song>, key: String): String =
        "${listPrefix(songs)}|$key"

    private const val LARGE_LIBRARY_THRESHOLD = 5_000

    private fun groupTabCap(songCount: Int): Int = if (songCount >= LARGE_LIBRARY_THRESHOLD) 4 else 16
    private fun sortedGroupTabCap(songCount: Int): Int = if (songCount >= LARGE_LIBRARY_THRESHOLD) 6 else 24
    private fun sortedSongsCap(songCount: Int): Int = if (songCount >= LARGE_LIBRARY_THRESHOLD) 2 else 12
    private fun groupByIdCap(songCount: Int): Int = if (songCount >= LARGE_LIBRARY_THRESHOLD) 500 else 2_000
    private fun letterPositionsCap(songCount: Int): Int = if (songCount >= LARGE_LIBRARY_THRESHOLD) 8 else 32
    private fun collageCoversCap(songCount: Int): Int = if (songCount >= LARGE_LIBRARY_THRESHOLD) 256 else 512

    private fun trimCachesIfNeeded(songCount: Int = 0) {
        groupTabCache.trimToSize(groupTabCap(songCount))
        sortedGroupTabCache.trimToSize(sortedGroupTabCap(songCount))
        sortedSongsCache.trimToSize(sortedSongsCap(songCount))
        groupByIdCache.trimToSize(groupByIdCap(songCount))
        letterPositionsCache.trimToSize(letterPositionsCap(songCount))
        collageCoversCache.trimToSize(collageCoversCap(songCount))
    }

    /**
     * Reclaims stale list-scoped entries (including [groupByIdCache] snapshots) when
     * [LocalLibraryIndex] publishes a new list instance so reopened detail pages never
     * serve pre-rescan tags or track numbers.
     */
    internal fun evictStaleListCaches(activeSongs: List<Song>) {
        val activePrefix = listPrefix(activeSongs)
        val activeKeyPrefix = "$activePrefix|"
        groupTabCache.removeIf { k, _ -> !k.startsWith(activeKeyPrefix) }
        sortedGroupTabCache.removeIf { k, _ -> !k.startsWith(activeKeyPrefix) }
        sortedSongsCache.removeIf { k, _ -> !k.startsWith(activeKeyPrefix) }
        collageCoversCache.removeIf { k, _ -> !k.startsWith(activeKeyPrefix) }
        groupByIdCache.removeIf { _, v -> v.first != activePrefix }
    }

    internal fun clearCaches() {
        groupTabCache.clear()
        sortedGroupTabCache.clear()
        groupByIdCache.clear()
        sortedSongsCache.clear()
        letterPositionsCache.clear()
        collageCoversCache.clear()
    }

    internal fun peekLetterPositions(cacheKey: String): Map<String, Int>? =
        letterPositionsCache[cacheKey]

    internal fun getOrComputeLetterPositions(
        cacheKey: String,
        compute: () -> Map<String, Int>,
    ): Map<String, Int> =
        letterPositionsCache.getOrPut(cacheKey, maxEntries = letterPositionsCap(0), compute = compute)

    internal fun getOrComputeCollageCovers(
        group: LocalGroup,
        byDateAdded: Boolean,
        limit: Int = 4,
    ): List<String> {
        val key = listScopedKey(group.songs, "${group.browseId}:$byDateAdded:$limit")
        collageCoversCache[key]?.takeIf { cached -> cached.none(LocalArtwork::isKnownMissing) }?.let { return it }
        val covers = latestUniqueCovers(
            songs = group.songs,
            newestFirst = false,
            byDateAdded = byDateAdded,
            limit = limit,
        )
        collageCoversCache.put(key, covers, maxEntries = collageCoversCap(0))
        return covers
    }

    internal fun peekCachedTabGroups(songs: List<Song>, key: String): List<LocalGroup>? =
        groupTabCache[listScopedKey(songs, key)]

    internal fun getOrComputeTabGroups(
        songs: List<Song>,
        key: String,
        compute: () -> List<LocalGroup>,
    ): List<LocalGroup> {
        trimCachesIfNeeded(songs.size)
        val prefix = listPrefix(songs)
        val fullKey = "$prefix|$key"
        groupTabCache[fullKey]?.let { return it }
        val computed = compute()
        val stored = groupTabCache.putIfAbsentOrGet(fullKey, computed, maxEntries = groupTabCap(songs.size))
        val byIdCap = groupByIdCap(songs.size)
        for (g in stored) {
            groupByIdCache.put(g.browseId, prefix to g, maxEntries = byIdCap)
        }
        return stored
    }

    internal fun peekCachedSortedTabGroups(
        songs: List<Song>,
        tabKey: String,
        sort: LocalMusicSort,
        alphabetKey: String = "",
    ): List<LocalGroup>? =
        sortedGroupTabCache[listScopedKey(songs, "$tabKey|${sort.name}|$alphabetKey")]

    internal fun getOrComputeSortedTabGroups(
        songs: List<Song>,
        tabKey: String,
        sort: LocalMusicSort,
        alphabet: LocalAlphabet,
        computeBase: () -> List<LocalGroup>,
    ): List<LocalGroup> {
        trimCachesIfNeeded(songs.size)
        return sortedGroupTabCache.getOrPut(
            key = listScopedKey(songs, "$tabKey|${sort.name}|${alphabet.cacheKey}"),
            maxEntries = sortedGroupTabCap(songs.size),
        ) {
            val base = getOrComputeTabGroups(songs, tabKey, computeBase)
            base.sortedLocalGroups(sort, alphabet)
        }
    }

    internal fun peekCachedSortedSongs(songs: List<Song>, key: String): List<Song>? =
        sortedSongsCache[listScopedKey(songs, key)]

    internal fun getOrComputeSortedSongs(
        songs: List<Song>,
        key: String,
        compute: () -> List<Song>,
    ): List<Song> {
        trimCachesIfNeeded(songs.size)
        return sortedSongsCache.getOrPut(
            key = listScopedKey(songs, key),
            maxEntries = sortedSongsCap(songs.size),
            compute = compute,
        )
    }

    private val VOLUME_ID_REGEX = Regex("(?i)[0-9a-f]{4}-[0-9a-f]{4}")

    private fun Song.albumRoot(): String =
        directory()?.let { path ->
            if (LocalArtworkDecoration.isDiscSubfolderName(path.substringAfterLast('/'))) {
                path.substringBeforeLast('/', path)
            } else path
        }.orEmpty()

    /**
     * Computes stable release keys for [songs] (HiBy-style compilation grouping):
     * - Tracks sharing the same `(albumTitle, albumRoot)` (with `CD1`/`CD2`/`Disc N` collapsed)
     *   stay together in one album when they are untagged, tagged `Various Artists` (or aliases),
     *   or share a single explicit `ALBUMARTIST`.
     * - Only when the same flat `(albumTitle, albumRoot)` contains 2+ distinct explicit non-VA
     *   `ALBUMARTIST` tags (e.g. `Greatest Hits` by Queen and `Greatest Hits` by Bon Jovi in one
     *   flat folder) are they split by explicit album artist.
     */
    private fun releaseKeysFor(songs: List<Song>): java.util.IdentityHashMap<Song, String> {
        val explicitArtistsByFolderAlbum = HashMap<String, MutableSet<String>>()
        for (song in songs) {
            val titleLower = song.albumName?.trim()?.takeIf { it.isNotEmpty() }?.lowercase(Locale.ROOT) ?: continue
            val explicit = normalizeAlbumArtist(song.localAlbumArtist)
                ?.takeUnless { it == VARIOUS_ARTISTS }
                ?.lowercase(Locale.ROOT)
                ?: continue
            val folderAlbumKey = "${titleLower.length}:$titleLower|${song.albumRoot()}"
            explicitArtistsByFolderAlbum.getOrPut(folderAlbumKey) { HashSet(2) }.add(explicit)
        }
        val keys = java.util.IdentityHashMap<Song, String>(songs.size)
        for (song in songs) {
            val titleLower = song.albumName?.trim()?.takeIf { it.isNotEmpty() }?.lowercase(Locale.ROOT)
            if (titleLower == null) {
                keys[song] = "untagged"
                continue
            }
            val root = song.albumRoot()
            val folderAlbumKey = "${titleLower.length}:$titleLower|$root"
            val needsArtistSplit = (explicitArtistsByFolderAlbum[folderAlbumKey]?.size ?: 0) > 1
            val discriminator = if (needsArtistSplit) {
                normalizeAlbumArtist(song.localAlbumArtist)
                    ?.takeUnless { it == VARIOUS_ARTISTS }
                    ?.lowercase(Locale.ROOT)
                    .orEmpty()
            } else {
                ""
            }
            keys[song] = listOf(titleLower, discriminator, root).joinToString("") { "${it.length}:$it" }
        }
        return keys
    }

    /**
     * Computes each song's effective Album Artist across [songs]:
     * - Explicit `ALBUMARTIST` tags are normalized (collapsing `VA`/`V.A.`/`Various` into [VARIOUS_ARTISTS]).
     * - Tracks without an explicit `ALBUMARTIST` inherit their release bucket's [resolvedAlbumCredit]
     *   when they belong to an album (routing untagged multi-artist compilations under [VARIOUS_ARTISTS]),
     *   falling back to `song.artist` for standalone untagged tracks.
     */
    private fun effectiveAlbumArtistsFor(
        songs: List<Song>,
        precomputedReleaseKeys: java.util.IdentityHashMap<Song, String>? = null,
    ): java.util.IdentityHashMap<Song, String> {
        val releaseKeys = precomputedReleaseKeys ?: releaseKeysFor(songs)
        val buckets = HashMap<String, ArrayList<Song>>()
        for (song in songs) {
            val key = releaseKeys[song] ?: continue
            if (key != "untagged") {
                buckets.getOrPut(key) { ArrayList(4) }.add(song)
            }
        }
        val protectedNames = LocalArtistSplitter.protectedNamesFromLibrary(songs)
        val creditByRelease = HashMap<String, String>(buckets.size)
        for ((key, group) in buckets) {
            creditByRelease[key] = resolvedAlbumCredit(group, protectedNames)
        }
        val result = java.util.IdentityHashMap<Song, String>(songs.size)
        for (song in songs) {
            val explicit = normalizeAlbumArtist(song.localAlbumArtist)
            if (explicit != null) {
                result[song] = explicit
            } else {
                val key = releaseKeys[song]
                val resolved = if (key != null && key != "untagged") creditByRelease[key].orEmpty() else ""
                result[song] = resolved.ifBlank { song.artist }
            }
        }
        return result
    }

    /** Hierarchical view of a single directory in the Nested Folder Tree. */
    data class FolderTreeNode(
        val path: String,
        val title: String,
        val breadcrumbs: List<Pair<String, String>>,
        val childFolders: List<LocalGroup>,
        val directSongs: List<Song>,
        val allRecursiveSongs: List<Song>,
    )

    /**
     * Top-level folder roots for the Folders category, collapsing empty single-child
     * storage prefixes (e.g. `/storage/emulated/0`) down to the first meaningful
     * branching or track-holding directories so users browse hierarchically without
     * tapping through empty wrapper directories.
     */
    fun folderRootsOf(
        folderId: String,
        songs: List<Song>,
        volumeLabels: Map<String, String> = emptyMap(),
        externalFallback: String = "External Storage",
    ): List<LocalGroup> {
        val byDir = songs.groupBy { it.directory() }.filterKeys { it != null }
            .mapKeys { it.key!! }
        if (byDir.isEmpty()) return emptyList()

        // Group directories by their storage volume root so internal, SAF, and SD/USB stay separate.
        fun volumeRootOf(dir: String): String {
            if (dir == "/storage/emulated/0" || dir.startsWith("/storage/emulated/0/")) return "/storage/emulated/0"
            dir.safRoot()?.let { return it.first }
            dir.externalRoot(volumeLabels, externalFallback)?.let { return it.first }
            return "/"
        }

        val roots = mutableListOf<LocalGroup>()
        val byVolume = byDir.entries.groupBy { volumeRootOf(it.key) }
        for ((volRoot, entries) in byVolume) {
            val allInVol = entries.flatMap { it.value }
            val dirPaths = entries.map { it.key }
            // Find the deepest common prefix inside this volume, then list its immediate children
            // if no audio lives directly in that prefix; otherwise list the prefix itself.
            val common = deepestCommonDir(dirPaths, volRoot)
            val directAtCommon = byDir[common].orEmpty()
            val childDirs = immediateChildDirPaths(common, dirPaths)
            if (directAtCommon.isEmpty() && childDirs.isNotEmpty()) {
                for (childPath in childDirs) {
                    val recursive = songsUnderDir(childPath, byDir)
                    roots += folderNodeGroup(folderId, childPath, recursive, volumeLabels, externalFallback)
                }
            } else {
                roots += folderNodeGroup(folderId, common, allInVol, volumeLabels, externalFallback)
            }
        }
        return roots.sortedWith(
            Comparator<LocalGroup> { a, b -> LocalAlphabet.compareNaturalIgnoreCase(a.title, b.title) }
                .thenComparator { a, b -> LocalAlphabet.compareNaturalIgnoreCase(a.subtitle, b.subtitle) },
        )
    }

    /** Computes immediate child subfolders, direct tracks, recursive tracks, and breadcrumbs for [dirPath]. */
    fun folderTreeOf(
        folderId: String,
        dirPath: String,
        allSongs: List<Song>,
        volumeLabels: Map<String, String> = emptyMap(),
        externalFallback: String = "External Storage",
        internalLabel: String = "Internal Storage",
    ): FolderTreeNode {
        val norm = dirPath.replace('\\', '/').trimEnd('/').ifEmpty { "/" }
        val byDir = allSongs.groupBy { it.directory() }.filterKeys { it != null }.mapKeys { it.key!! }
        val directSongs = byDir[norm].orEmpty().sortedForFolder()
        val allRecursive = songsUnderDir(norm, byDir)
        val childPaths = immediateChildDirPaths(norm, byDir.keys)
        val childGroups = childPaths.map { child ->
            folderNodeGroup(folderId, child, songsUnderDir(child, byDir), volumeLabels, externalFallback)
        }.sortedWith { a, b -> LocalAlphabet.compareNaturalIgnoreCase(a.title, b.title) }

        val breadcrumbs = buildBreadcrumbs(norm, volumeLabels, externalFallback, internalLabel)
        val title = breadcrumbs.lastOrNull()?.second
            ?: norm.substringAfterLast('/').ifEmpty { norm }
        return FolderTreeNode(
            path = norm,
            title = title,
            breadcrumbs = breadcrumbs,
            childFolders = childGroups,
            directSongs = directSongs,
            allRecursiveSongs = allRecursive,
        )
    }

    /** Returns the raw directory path encoded in a `local:group:folder:...` browseId, or null. */
    fun directoryPathOf(browseId: String?): String? =
        browseId?.let(::parse)?.takeIf { it.kind == FOLDER }?.name

    private fun songsUnderDir(dirPath: String, byDir: Map<String, List<Song>>): List<Song> {
        val prefix = if (dirPath == "/") "/" else "$dirPath/"
        val out = ArrayList<Song>()
        for ((d, list) in byDir) {
            if (d == dirPath || d.startsWith(prefix)) out.addAll(list)
        }
        return out.sortedForFolder()
    }

    private fun immediateChildDirPaths(parent: String, allDirs: Collection<String>): List<String> {
        val prefix = if (parent == "/") "/" else "$parent/"
        val children = LinkedHashSet<String>()
        for (d in allDirs) {
            if (d.startsWith(prefix) && d.length > prefix.length) {
                val remainder = d.substring(prefix.length)
                val seg = remainder.substringBefore('/')
                if (seg.isNotEmpty()) {
                    children += if (parent == "/") "/$seg" else "$parent/$seg"
                }
            }
        }
        return children.toList()
    }

    private fun deepestCommonDir(paths: List<String>, floor: String): String {
        if (paths.isEmpty()) return floor
        if (paths.size == 1) return paths.first()
        val split = paths.map { it.trimEnd('/').split('/').filter(String::isNotEmpty) }
        val minLen = split.minOf { it.size }
        val common = mutableListOf<String>()
        for (i in 0 until minLen) {
            val seg = split[0][i]
            if (split.all { it[i] == seg }) common += seg else break
        }
        val candidate = if (common.isEmpty()) "/" else "/" + common.joinToString("/")
        return if (candidate.length < floor.length && paths.all { it == floor || it.startsWith("$floor/") }) floor else candidate
    }

    private fun buildBreadcrumbs(
        dirPath: String,
        volumeLabels: Map<String, String>,
        externalFallback: String,
        internalLabel: String = "Internal Storage",
    ): List<Pair<String, String>> {
        val crumbs = mutableListOf<Pair<String, String>>()
        val (volRoot, volLabel) = when {
            dirPath == "/storage/emulated/0" || dirPath.startsWith("/storage/emulated/0/") ->
                "/storage/emulated/0" to internalLabel
            else -> dirPath.safRoot()
                ?: dirPath.externalRoot(volumeLabels, externalFallback)
                ?: ("/" to "/")
        }
        crumbs += volRoot to volLabel
        val rel = dirPath.removePrefix(volRoot).trim('/')
        if (rel.isNotEmpty()) {
            var acc = volRoot.trimEnd('/')
            for (seg in rel.split('/')) {
                acc = "$acc/$seg"
                crumbs += acc to seg
            }
        }
        return crumbs
    }

    private fun folderNodeGroup(
        folderId: String,
        path: String,
        songs: List<Song>,
        volumeLabels: Map<String, String>,
        externalFallback: String,
    ): LocalGroup = folder(folderId, path, songs, volumeLabels, externalFallback)

    /** The directory a device file sits in, or null when its path isn't known. */
    internal fun directoryOf(song: Song): String? = song.directory()

    private fun Song.directory(): String? =
        localPath?.replace('\\', '/')?.substringBeforeLast('/', "")?.takeIf { it.isNotEmpty() }

    /**
     * `/storage/emulated/0/Music/Rock` as `Music/Rock`: the volume is the same
     * for nearly everything on a phone and reads as noise. A memory card keeps
     * its name, since that is exactly what tells its folders apart.
     */
    private fun String.readablePath(volumeLabels: Map<String, String>, externalFallback: String): String {
        if (startsWith("/storage/emulated/0")) return removePrefix("/storage/emulated/0").trimStart('/')
        safRoot()?.let { (root, label) ->
            return listOf(label, removePrefix(root).trimStart('/')).filter { it.isNotBlank() }.joinToString(" / ")
        }
        externalRoot(volumeLabels, externalFallback)?.let { (root, label) ->
            return listOf(label, removePrefix(root).trimStart('/')).filter { it.isNotBlank() }.joinToString(" / ")
        }
        return if (startsWith("/storage/")) removePrefix("/storage/") else trimStart('/')
    }

    /** Virtual SAF mount root (`/saf/<label>`) for non-POSIX DocumentProviders. */
    private fun String.safRoot(): Pair<String, String>? {
        if (!startsWith("/saf/")) return null
        val rootName = removePrefix("/saf/").substringBefore('/').trim()
        if (rootName.isEmpty()) return null
        return "/saf/$rootName" to rootName
    }

    /** Only the presentation changes; page IDs and song paths retain the actual volume root. */
    private fun String.externalRoot(volumeLabels: Map<String, String>, externalFallback: String): Pair<String, String>? {
        val root = volumeLabels.keys.filter { startsWith(it.trimEnd('/') + "/") || this == it.trimEnd('/') }
            .maxByOrNull { it.length }
            ?: run {
                val prefix = when {
                    startsWith("/storage/") -> "/storage/"
                    startsWith("/mnt/media_rw/") -> "/mnt/media_rw/"
                    else -> return null
                }
                val segment = removePrefix(prefix).substringBefore('/')
                if (!VOLUME_ID_REGEX.matches(segment)) return null
                prefix + segment
            }
        val lastSegment = root.substringAfterLast('/')
        val label = volumeLabels[root]?.trim().orEmpty()
            .takeUnless { it.isBlank() || it.equals(lastSegment, ignoreCase = true) ||
                VOLUME_ID_REGEX.matches(it) }
            ?: externalFallback
        return root to label
    }
}

/**
 * Whether this track is a hit for a query typed into a page's filter box — or
 * into the Search tab with its Library source picked, which has to find the
 * same tracks a folder would.
 */
fun Song.matchesSearch(query: String): Boolean = matchesSearch(SearchTerm(query))

/** [matchesSearch] for a term built once and tried against every row. */
fun Song.matchesSearch(term: SearchTerm): Boolean =
    term.matches(title) ||
        term.matches(artist) ||
        term.matches(albumName) ||
        term.matches(localAlbumArtist) ||
        // An untagged file is still found by the name it has on disk.
        term.matches(localPath?.substringAfterLast('/')) ||
        LocalGenreSplitter.split(localGenre).any { term.matches(it) }

/**
 * What was typed into a search box, with its accent-free form, so "beyonce"
 * finds "Beyoncé" and the other way round. Plain text is tried first; the
 * folded comparison only runs for a field or a term that has an accent or
 * another non-ASCII letter to fold, so a long all-ASCII library costs no more
 * than before.
 */
class SearchTerm(raw: String) {
    private val plain = raw.trim()
    private val folded = foldAccents(plain)
    private val termNeedsFold = plain.any { it.code > 127 }

    fun matches(field: String?): Boolean {
        if (field.isNullOrEmpty() || plain.isEmpty()) return false
        if (field.contains(plain, ignoreCase = true)) return true
        if (!termNeedsFold && field.none { it.code > 127 }) return false
        return foldAccents(field).contains(folded, ignoreCase = true)
    }
}

private val COMBINING_MARKS = Regex("\\p{M}+")

/** [text] without its accents: "Beyoncé" becomes "Beyonce". */
internal fun foldAccents(text: String): String =
    Normalizer.normalize(text, Normalizer.Form.NFD).replace(COMBINING_MARKS, "")

/** A group's songs by title, in the same alphabet the library's own title sort uses. */
private fun List<Song>.sortedByTitle(): List<Song> {
    val alphabet = LocalAlphabet(Locale.getDefault(), ignoreThe = false)
    return sortedWith { first, second ->
        alphabet.compareExplicit(first.title, first.normalizedTitleSort(), second.title, second.normalizedTitleSort())
    }
}

/**
 * Default order for a device folder (Poweramp / UAPP / HiBy standard):
 * grouped by natural directory path, then `Disc → Track → Natural Filename → Title`
 * when tracks carry disc/track tags, or `Natural Filename → Title` when untagged.
 */
internal fun List<Song>.sortedForFolder(): List<Song> {
    if (size <= 1) return this
    return sortedWith(
        Comparator<Song> { a, b ->
            LocalAlphabet.compareNaturalPathIgnoreCase(
                LocalGroups.directoryOf(a).orEmpty(),
                LocalGroups.directoryOf(b).orEmpty(),
            )
        }
            .thenBy { it.trackNumber == null && it.localDiscNumber == null }
            .thenBy { it.localDiscNumber ?: 1 }
            .thenBy { it.trackNumber ?: Int.MAX_VALUE }
            .thenComparator { a, b -> LocalAlphabet.compareNaturalIgnoreCase(a.normalizedFilename(), b.normalizedFilename()) }
            .thenComparator { a, b -> LocalAlphabet.compareNaturalIgnoreCase(a.title, b.title) },
    )
}

/**
 * Release order for one tag-derived album: `Disc → Track → Natural Filename → Title`
 * when any row carries a track or disc number (untagged rows sort last). When no track
 * or disc tag exists on real local files, falls back to natural filename order; pathless
 * synthetic/online lists keep their incoming order.
 */
fun List<Song>.sortedForAlbum(): List<Song> {
    if (any { it.trackNumber != null || it.localDiscNumber != null }) {
        return sortedWith(
            compareBy<Song> { it.trackNumber == null && it.localDiscNumber == null }
                .thenBy { it.localDiscNumber ?: 1 }
                .thenBy { it.trackNumber ?: Int.MAX_VALUE }
                .thenComparator { a, b -> LocalAlphabet.compareNaturalIgnoreCase(a.normalizedFilename(), b.normalizedFilename()) }
                .thenComparator { a, b -> LocalAlphabet.compareNaturalIgnoreCase(a.title, b.title) },
        )
    }
    if (any { !it.localPath.isNullOrBlank() || !it.localUri.isNullOrBlank() }) {
        return sortedWith(
            Comparator<Song> { a, b -> LocalAlphabet.compareNaturalIgnoreCase(a.normalizedFilename(), b.normalizedFilename()) }
                .thenComparator { a, b -> LocalAlphabet.compareNaturalIgnoreCase(a.title, b.title) },
        )
    }
    return this
}

/**
 * Whether a track list is one album's own tracks rather than an artist's mixed
 * rows: every song names the same album (case/whitespace-normalized) and at
 * least one carries a tag number. Only then does a numbered row show the tag's
 * number rather than its place.
 */
fun List<Song>.useTrackTags(): Boolean {
    if (isEmpty() || none { it.trackNumber != null }) return false
    val album = first().albumName?.trim()?.takeIf(String::isNotEmpty)?.lowercase(Locale.ROOT) ?: return false
    return all { it.albumName?.trim()?.lowercase(Locale.ROOT) == album }
}


/** How many of the newest songs the Recently Added tab lists. */
internal const val RECENT_LIMIT = 200

/** Choose the recent set before applying any display sort or search filter. */
internal fun recentlyAddedTracks(songs: List<Song>): List<Song> =
    songs.filter { (it.localDateAddedSeconds ?: 0) > 0 }
        .sortedForLibrary(LocalMusicSort.DATE_ADDED)
        .take(RECENT_LIMIT)
