package com.music.bitchord.data.lyrics

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.serialization.json.JsonObject

class LyricsProvidersTest {
    private fun json(value: String) = lyricsJson.parseToJsonElement(value) as JsonObject

    @Test
    fun youLyPlusRequestPreservesCreditsAndRecordingIdentity() {
        val primary = LyricsPlus.requestUrl(
            "https://lyricsplus.binimum.org", "Duet (Live)", "Lead, Guest", 196_840, "Concert +", null, "za0moRpUMVY",
        )
        assertEquals("Duet (Live)", primary.queryParameter("title"))
        assertEquals("Lead, Guest", primary.queryParameter("artist"))
        assertEquals("196", primary.queryParameter("duration"))
        assertEquals("Concert +", primary.queryParameter("album"))
        assertEquals("za0moRpUMVY", primary.queryParameter("id"))
        assertNull(primary.queryParameter("isrc"))
        val retry = LyricsPlus.requestUrl(
            "https://lyricsplus.binimum.org", "Duet (Live)", "Lead, Guest", 196_840, "Concert +", "AAABC1234567", "local:1",
        )
        assertEquals("AAABC1234567", retry.queryParameter("isrc"))
        assertNull(retry.queryParameter("id"))
    }

    @Test
    fun lyricsPlusUsesSyncedThenStructuredThenPlain() {
        val mixed = """{"syncedLyrics":"[00:02.30]Timed line","lyrics":[{"time":7000,"text":"Structured"}],"plainLyrics":"Plain"}"""
        val matched = LyricsPlus.decode(mixed)?.single { !it.isGap }
        assertEquals("Timed line", matched?.text)
        assertEquals(2300L, matched?.timeMs)
        assertEquals("Structured", LyricsPlus.decode(mixed.replace("[00:02.30]Timed line", "bad field"))
            ?.single { !it.isGap }?.text)
        val plain = LyricsPlus.decode("""{"syncedLyrics":" ","lyrics":{},"plainLyrics":"Plain line"}""")?.single()
        assertEquals("Plain line", plain?.text)
        assertEquals(0L, plain?.timeMs)
        assertNull(LyricsPlus.decode("""{"syncedLyrics":"not timed","lyrics":[],"plainLyrics":" "}"""))
    }

    @Test
    fun netEasePrefersWordTimingAndFallsBackToLrc() {
        val parsed = DirectCatalogLyrics.netEaseLines(json(
            """{"yrc":{"lyric":"[1500,800](1500,400,0)One (1900,400,-1)day"},"lrc":{"lyric":"[00:01.50]Fallback"}}""",
        ))?.last()
        assertEquals(listOf("One", "day"), parsed?.words?.map { it.text })
        assertEquals(1900L, parsed?.words?.last()?.startMs)
        val fallback = DirectCatalogLyrics.netEaseLines(json("""{"lrc":{"lyric":"[00:04.00]Another day"}}"""))?.last()
        assertEquals(4000L, fallback?.timeMs)
        assertFalse(fallback?.isWordSynced ?: true)
    }

    @Test
    fun qqMusicDecodesLineTimesAndCaptionsKeepDuration() {
        val encoded = java.util.Base64.getEncoder().encodeToString("[00:02.00]A line".toByteArray())
        assertEquals(2000L, DirectCatalogLyrics.qqLines(json("""{"lyric":"$encoded"}"""))?.last()?.timeMs)
        val cues = YouTubeTranscriptLyrics.parseCaptionEvents(json(
            """{"events":[{"tStartMs":100,"segs":[{"utf8":"♪"}]},{"tStartMs":200,"dDurationMs":530,"segs":[{"utf8":"First "},{"utf8":"line"}]}]}""",
        ))
        assertEquals("First line", cues?.single()?.text)
        assertEquals(730L, cues?.single()?.sungUntilMs)
    }

    @Test
    fun deezerFallsBackFromWordsToLineThenPlain() {
        val rich = DirectCatalogLyrics.deezerLines(json(
            """{"synchronizedWordByWordLines":[{"start":2000,"words":[{"start":2000,"end":2200,"word":"Go"}]}],"synchronizedLines":[{"milliseconds":4000,"line":"Line"}],"text":"Plain"}""",
        ))?.last()
        assertTrue(rich?.isWordSynced == true)
        val timed = DirectCatalogLyrics.deezerLines(json("""{"synchronizedLines":[{"milliseconds":4000,"line":"Line"}]}"""))?.last()
        assertEquals(4000L, timed?.timeMs)
        assertEquals("Plain", DirectCatalogLyrics.deezerLines(json("""{"text":"Plain"}"""))?.single()?.text)
    }

    @Test
    fun languageBeatsTimingAndTiesKeepProviderOrder() {
        val translated = result(LyricsSource.QQ_MUSIC, "中文歌词完整", true)
        val original = result(LyricsSource.LRCLIB, "우리 함께 노래해요")
        val timed = result(LyricsSource.LYRICS_PLUS, "우리 함께 노래해요", true)
        val sameTiming = result(LyricsSource.BETTER_LYRICS, "우리 함께 노래해요", true)
        assertEquals(original, chooseLyrics("노래", "Artist", null, listOf(translated, original)))
        assertEquals(timed, chooseLyrics("노래", "Artist", null, listOf(original, timed, sameTiming)))
        assertNull(chooseLyrics("노래", "Artist", null, listOf(translated)))
    }

    @Test
    fun nativeEvidenceAndCatalogPriorityRemainIndependentOfProviderOrder() {
        val latin = result(LyricsSource.LRCLIB, "You and I")
        val singleWrongLocale = result(LyricsSource.LYRICS_PLUS, "中文歌词完整", true)
        assertEquals(latin, chooseLyrics("Latin Title", "Artist", null, listOf(singleWrongLocale, latin)))

        val devanagari = result(LyricsSource.YOUTUBE_MUSIC, "तुम मेरी दुनिया हो", true)
        val originalRomanized = result(LyricsSource.BETTER_LYRICS, "mera dil tum hi ho")
        assertEquals(originalRomanized, chooseLyrics("Song", "Artist", null, listOf(devanagari, originalRomanized)))

        val catalog = result(LyricsSource.QQ_MUSIC, "我們一起唱歌")
        val other = result(LyricsSource.LRCLIB, "我們一起唱歌")
        assertEquals(catalog, chooseLyrics("我們一起唱歌", "Artist", null, listOf(other, catalog)))
    }

    private fun result(source: LyricsSource, text: String, wordTimed: Boolean = false) =
        LyricsRepository.Result(source, listOf(
            LyricLine(1000L, text, if (wordTimed) listOf(LyricWord(1000L, 2000L, text)) else emptyList()),
        ))

    @Test
    fun lrcLibRejectsUnrelatedSongWithMatchingDuration() {
        val unrelated = json(
            """{"trackName":"Different Song","artistName":"Someone Else","duration":240.0,"syncedLyrics":"[00:01.00]Wrong words"}""",
        )
        val matching = json(
            """{"trackName":"Lifetime (Reimagined)","artistName":"Ben&Ben","duration":241.0,"syncedLyrics":"[00:01.00]Right words"}""",
        )
        assertNull(LrcLib.bestSearchCandidate(listOf(unrelated), "Lifetime (Reimagined)", "Ben&Ben", 240))
        val lines = LrcLib.bestSearchCandidate(listOf(unrelated, matching), "Lifetime (Reimagined)", "Ben&Ben", 240)
        assertEquals("Right words", lines?.single { !it.isGap }?.text)
    }

    @Test
    fun kuGouRejectsUnrelatedSongHashAndKeywordCandidate() {
        val wrongSong = KuGou.SongInfo(hash = "bad", duration = 240, songname = "Other Track", singername = "Other Artist")
        val rightSong = KuGou.SongInfo(hash = "good", duration = 241, songname = "Lifetime", singername = "Ben&Ben")
        assertEquals(listOf("good"), KuGou.matchingSongHashes(listOf(wrongSong, rightSong), "Lifetime", "Ben&Ben", 240_000L))

        val wrongCand = KuGou.LyricsCandidate(id = "1", accesskey = "a", song = "Unrelated", singer = "Ben&Ben", duration = 240_000L)
        val rightCand = KuGou.LyricsCandidate(id = "2", accesskey = "b", song = "Lifetime", singer = "Ben&Ben", duration = 239_000L)
        assertEquals(
            listOf(rightCand),
            KuGou.matchingLyricsCandidates(listOf(wrongCand, rightCand), "Lifetime", "Ben&Ben", 240_000L, strictMetadata = true),
        )
    }

    @Test
    fun directCatalogRejectsSubstringFalsePositivesAndVersionMismatches() {
        val wrongTitle = DirectCatalogLyrics.Hit(1L, listOf("Someone Like Me"), listOf("Taylor Swift"), 200_000L)
        assertNull(DirectCatalogLyrics.best(listOf(wrongTitle), "Me", "Taylor Swift", 200_000L))

        val wrongArtist = DirectCatalogLyrics.Hit(2L, listOf("Lifetime"), listOf("Ben"), 240_000L)
        assertNull(DirectCatalogLyrics.best(listOf(wrongArtist), "Lifetime", "Ben&Ben", 240_000L))

        val liveCut = DirectCatalogLyrics.Hit(3L, listOf("Lifetime (Live)"), listOf("Ben&Ben"), 240_000L)
        assertNull(DirectCatalogLyrics.best(listOf(liveCut), "Lifetime", "Ben&Ben", 240_000L))

        val exact = DirectCatalogLyrics.Hit(4L, listOf("Lifetime"), listOf("Ben&Ben"), 241_000L)
        assertEquals(exact, DirectCatalogLyrics.best(listOf(wrongArtist, liveCut, exact), "Lifetime", "Ben&Ben", 240_000L))
    }

    @Test
    fun geniusRequiresBothTitleAndArtistMatch() {
        val artistOnly = json("""{"title":"A Completely Different Song","artist_names":"Ben&Ben","path":"/Ben-and-ben-other-lyrics","url":"https://genius.com/other"}""")
        val titleOnly = json("""{"title":"Lifetime","artist_names":"Justin Bieber","path":"/Justin-bieber-lifetime-lyrics","url":"https://genius.com/jb"}""")
        val translation = json("""{"title":"Lifetime","artist_names":"Ben&Ben","path":"/Genius-english-translations-lifetime-lyrics","url":"https://genius.com/tr"}""")
        val right = json("""{"title":"Lifetime","artist_names":"Ben&Ben","path":"/Ben-and-ben-lifetime-lyrics","url":"https://genius.com/ok"}""")

        assertNull(Genius.bestMatch(listOf(artistOnly, titleOnly, translation), "Lifetime", "Ben&Ben"))
        assertEquals(right, Genius.bestMatch(listOf(artistOnly, titleOnly, translation, right), "Lifetime", "Ben&Ben"))
    }

    @Test
    fun unisonRejectsMismatchedReturnedMetadata() {
        val wrong = Unison.Entry(song = "Wrong Song", artist = "Ben&Ben", lyrics = "[00:01.00]Nope")
        val right = Unison.Entry(song = "Lifetime", artist = "Ben&Ben", lyrics = "[00:01.00]Yes")
        assertFalse(Unison.matchesTarget(wrong, "Lifetime", "Ben&Ben"))
        assertTrue(Unison.matchesTarget(right, "Lifetime", "Ben&Ben"))
    }

    @Test
    fun lyricsPlusRejectsErrorPayloadsAndMismatchedMetadata() {
        assertNull(LyricsPlus.decode("""{"isError":true,"plainLyrics":"Not found"}"""))
        assertNull(LyricsPlus.decode("""{"error":"not found","plainLyrics":"Nope"}"""))
        // Empty string or 0 error field must NOT reject valid lyrics.
        assertEquals(
            "Valid line",
            LyricsPlus.decode("""{"error":"","plainLyrics":"Valid line"}""")?.single()?.text,
        )
        assertNull(
            LyricsPlus.decode(
                """{"trackName":"Other Song","artistName":"Someone Else","plainLyrics":"Wrong words"}""",
                expectedTitle = "Lifetime",
                expectedArtist = "Ben&Ben",
            ),
        )
    }

    @Test
    fun chooseLyricsDisqualifiesWrongSongWithCommonEnglishWordsAndPreservesCjkLineSplits() {
        // Two unrelated English songs that share common words ("the", "you", "and", "love", "baby", "yeah", "know").
        val ytmEnglish = LyricsRepository.Result(
            LyricsSource.YOUTUBE_MUSIC,
            listOf(
                LyricLine(1_000L, "You know the love baby yeah paper planes across the quiet morning sky"),
                LyricLine(5_000L, "Waiting through a lifetime hoping memories linger beside the harbor"),
            ),
        )
        val wrongEnglishSynced = LyricsRepository.Result(
            LyricsSource.BETTER_LYRICS,
            listOf(
                LyricLine(
                    1_000L,
                    "You know the love baby yeah neon engines thunder down desert highways",
                    listOf(LyricWord(1_000L, 2_000L, "You")),
                ),
                LyricLine(
                    5_000L,
                    "Chasing silver comets through midnight static under violet rooftops",
                    listOf(LyricWord(5_000L, 6_000L, "Chasing")),
                ),
            ),
        )
        assertEquals(
            ytmEnglish,
            chooseLyrics("Lifetime", "Ben&Ben", null, listOf(wrongEnglishSynced, ytmEnglish), durationMs = 240_000L),
        )

        // Same CJK song with different line splits: bigram cross-check keeps word-synced NetEase!
        val ytmCjk = LyricsRepository.Result(
            LyricsSource.YOUTUBE_MUSIC,
            listOf(
                LyricLine(1_000L, "經過沿海的公路越過漫漫河流"),
                LyricLine(5_000L, "我們在星光下唱著熟悉旋律"),
            ),
        )
        val rightCjkSynced = LyricsRepository.Result(
            LyricsSource.NETEASE,
            listOf(
                LyricLine(1_000L, "經過沿海的公路", listOf(LyricWord(1_000L, 2_000L, "經過"))),
                LyricLine(3_000L, "越過漫漫河流", listOf(LyricWord(3_000L, 4_000L, "越過"))),
                LyricLine(5_000L, "我們在星光下", listOf(LyricWord(5_000L, 6_000L, "我們"))),
                LyricLine(7_000L, "唱著熟悉旋律", listOf(LyricWord(7_000L, 8_000L, "唱著"))),
            ),
        )
        val wrongCjkSynced = LyricsRepository.Result(
            LyricsSource.QQ_MUSIC,
            listOf(
                LyricLine(1_000L, "完全不同的故事發生在冬天", listOf(LyricWord(1_000L, 2_000L, "完全"))),
                LyricLine(5_000L, "城市霓虹閃爍著孤獨身影", listOf(LyricWord(5_000L, 6_000L, "城市"))),
            ),
        )
        assertEquals(
            rightCjkSynced,
            chooseLyrics("沿海公路", "歌手", null, listOf(wrongCjkSynced, ytmCjk, rightCjkSynced), durationMs = 240_000L),
        )
        assertEquals(
            ytmCjk,
            chooseLyrics("沿海公路", "歌手", null, listOf(wrongCjkSynced, ytmCjk), durationMs = 240_000L),
        )
    }

    @Test
    fun lyricsMatcherPreservesIndicVowelSignsWhileFoldingLatinDiacritics() {
        assertEquals("rose", LyricsMatcher.normalized("ROSÉ"))
        assertEquals("प्यार", LyricsMatcher.normalized("प्यार"))
        assertFalse(LyricsMatcher.titlesMatch("पल", "पाल"))
        assertTrue(LyricsMatcher.titlesMatch("Don't Stop", "Dont Stop"))
        assertTrue(LyricsMatcher.artistsShareCredit("Sunmi (선미)", listOf("선미")))
        assertTrue(LyricsMatcher.artistsShareCredit("Sunmi (선미)", listOf("Sunmi")))
    }

    @Test
    fun syntheticParentheticalBackgroundDoesNotLetLowerProviderHijackPriority() {
        val lyricsPlusLines = listOf(
            LyricLine(61_425L, "Ayokong maghintay pa sa imposible"),
            LyricLine(87_865L, "Gusto ko lamang sa buhay ay yakapin mo ako"),
            LyricLine(92_174L, "(Yakapin mo ako)"),
            LyricLine(318_000L, "Feeling ko ang yaman-yaman ko"),
        ).withBackgroundVocals()
        val lrcLibLines = listOf(
            LyricLine(61_270L, "Ayokong maghintay pa sa imposible"),
            LyricLine(87_880L, "Gusto ko lamang sa buhay ay yakapin mo ako (yakapin mo ako)"),
            LyricLine(319_040L, "Feeling ko ang yaman-yaman ko"),
        ).withBackgroundVocals()

        val lp = LyricsRepository.Result(LyricsSource.LYRICS_PLUS, lyricsPlusLines)
        val lrc = LyricsRepository.Result(LyricsSource.LRCLIB, lrcLibLines)
        // Provider order puts LyricsPlus first; synthetic line-synced "(yakapin mo ako)" on LRCLIB must NOT hijack it.
        assertEquals(lp, chooseLyrics("Gusto Ko Lamang Sa Buhay", "The Itchyworms", null, listOf(lp, lrc), 320_841L))

        // Genuine independently-timed TTML background vocals still keep their voices bonus.
        val ttmlWithRealBg = LyricsRepository.Result(
            LyricsSource.BETTER_LYRICS,
            listOf(
                LyricLine(
                    61_425L,
                    "Gusto ko lamang sa buhay ay yakapin mo ako",
                    background = LyricLine(64_000L, "(yakapin mo ako)", listOf(LyricWord(64_000L, 65_000L, "(yakapin"))),
                ),
                LyricLine(318_000L, "Feeling ko ang yaman-yaman ko"),
            ),
        )
        assertEquals(
            ttmlWithRealBg,
            chooseLyrics("Gusto Ko Lamang Sa Buhay", "The Itchyworms", null, listOf(lp, ttmlWithRealBg), 320_841L),
        )
    }

    @Test
    fun chooseLyricsPrefersFullSpanTimingOverEarlyShiftedEvenWhenWordSynced() {
        val earlyShiftedWordSynced = LyricsRepository.Result(
            LyricsSource.BETTER_LYRICS,
            listOf(
                LyricLine(20_350L, "Ayokong maghintay pa sa imposible", listOf(LyricWord(20_350L, 21_000L, "Ayokong"))),
                LyricLine(276_020L, "Feeling ko ang yaman-yaman ko", listOf(LyricWord(276_020L, 277_000L, "Feeling"))),
            ),
        )
        val fullSpanLineSynced = LyricsRepository.Result(
            LyricsSource.LYRICS_PLUS,
            listOf(
                LyricLine(61_425L, "Ayokong maghintay pa sa imposible"),
                LyricLine(318_300L, "Feeling ko ang yaman-yaman ko"),
            ),
        )
        assertEquals(
            fullSpanLineSynced,
            chooseLyrics(
                "Gusto Ko Lamang Sa Buhay",
                "The Itchyworms",
                null,
                listOf(earlyShiftedWordSynced, fullSpanLineSynced),
                durationMs = 320_841L,
            ),
        )

        // Real long instrumental outro: even if a line-synced source appends a trailing
        // credit line near track end, both start at 15s (not uniformly shifted), so word-synced still wins!
        val outroWordSynced = LyricsRepository.Result(
            LyricsSource.BETTER_LYRICS,
            listOf(
                LyricLine(15_000L, "Welcome to the hotel", listOf(LyricWord(15_000L, 16_000L, "Welcome"))),
                LyricLine(240_000L, "You can never leave", listOf(LyricWord(240_000L, 241_000L, "You"))),
            ),
        )
        val outroLineSyncedWithTrailingCredit = LyricsRepository.Result(
            LyricsSource.LRCLIB,
            listOf(
                LyricLine(15_000L, "Welcome to the hotel"),
                LyricLine(240_000L, "You can never leave"),
                LyricLine(385_000L, "(Instrumental outro)"),
            ),
        )
        assertEquals(
            outroWordSynced,
            chooseLyrics(
                "Hotel California",
                "Eagles",
                null,
                listOf(outroLineSyncedWithTrailingCredit, outroWordSynced),
                durationMs = 390_000L,
            ),
        )
    }

    @Test
    fun chooseLyricsPrefersExactVideoTimingOverStudioShiftedOnIntroAndOutroVideo() {
        val exactVideo = LyricsRepository.Result(
            LyricsSource.YOUTUBE_MUSIC,
            listOf(
                LyricLine(0L, "Lifetime - Ben&Ben"),
                LyricLine(35_000L, "Waiting through a lifetime hoping memories linger beside the harbor"),
                LyricLine(238_000L, "Paper planes and quiet mornings hoping you would stay forever"),
            ),
        )
        val studioShiftedWordSynced = LyricsRepository.Result(
            LyricsSource.BETTER_LYRICS,
            listOf(
                LyricLine(0L, "Lifetime - Ben&Ben"),
                LyricLine(
                    5_000L,
                    "Waiting through a lifetime hoping memories linger beside the harbor",
                    listOf(LyricWord(5_000L, 6_000L, "Waiting")),
                ),
                LyricLine(
                    208_000L,
                    "Paper planes and quiet mornings hoping you would stay forever",
                    listOf(LyricWord(208_000L, 209_000L, "Paper")),
                ),
            ),
        )
        assertEquals(
            exactVideo,
            chooseLyrics("Lifetime", "Ben&Ben", null, listOf(studioShiftedWordSynced, exactVideo), durationMs = 270_000L),
        )
    }

    @Test
    fun lrcLibAndSimpMusicPreferIntroAlignedFullSpanTrackOverEarlyShiftedDuplicate() {
        val earlyHit = json(
            """{"trackName":"Gusto Ko Lamang Sa Buhay","artistName":"The Itchyworms","duration":321.0,"syncedLyrics":"[00:20.35] Ayokong maghintay\n[04:36.02] Feeling ko ang yaman-yaman ko"}""",
        )
        val alignedHit = json(
            """{"trackName":"Gusto Ko Lamang Sa Buhay","artistName":"The Itchyworms","duration":321.0,"syncedLyrics":"[01:01.27] Ayokong maghintay\n[05:19.04] Feeling ko ang yaman-yaman ko"}""",
        )
        val pickedLrc = LrcLib.bestSearchCandidate(listOf(earlyHit, alignedHit), "Gusto Ko Lamang Sa Buhay", "The Itchyworms", 320)
        assertEquals(61_270L, pickedLrc?.first { !it.isGap }?.timeMs)

        val simpTracks = listOf(
            SimpMusicLyrics.Track(duration = 321, plainLyrics = "Plain only"),
            SimpMusicLyrics.Track(duration = 321, syncedLyrics = "[00:20.35] Early\n[04:36.02] End"),
            SimpMusicLyrics.Track(duration = 321, syncedLyrics = "[01:01.27] Aligned\n[05:19.04] End"),
        )
        val pickedSimp = SimpMusicLyrics.bestTrack(simpTracks, 320_841L)
        assertEquals(61_270L, pickedSimp?.first { !it.isGap }?.timeMs)
    }

    @Test
    fun chooseLyricsDisqualifiesWrongSongWordSyncedCandidateAgainstExactVideoReference() {
        val exactLines = listOf(
            LyricLine(1_000L, "Was there a lifetime waiting for us in a world where I was yours"),
            LyricLine(5_000L, "Paper planes and quiet mornings hoping you would stay forever"),
        )
        val wrongWordSynced = listOf(
            LyricLine(
                1_000L,
                "Dancing under neon lights tonight driving fast down empty highways",
                listOf(LyricWord(1_000L, 2_000L, "Dancing")),
            ),
            LyricLine(
                5_000L,
                "Midnight radio playing loud chasing shadows through the summer rain",
                listOf(LyricWord(5_000L, 6_000L, "Midnight")),
            ),
        )
        val rightWordSynced = listOf(
            LyricLine(
                1_000L,
                "Was there a lifetime waiting for us in a world where I was yours",
                listOf(LyricWord(1_000L, 2_000L, "Was")),
            ),
            LyricLine(
                5_000L,
                "Paper planes and quiet mornings hoping you would stay forever",
                listOf(LyricWord(5_000L, 6_000L, "Paper")),
            ),
        )
        val ytm = LyricsRepository.Result(LyricsSource.YOUTUBE_MUSIC, exactLines)
        val badSynced = LyricsRepository.Result(LyricsSource.BETTER_LYRICS, wrongWordSynced)
        val goodSynced = LyricsRepository.Result(LyricsSource.LYRICS_PLUS, rightWordSynced)

        // Wrong-song word-synced candidate is excluded so exact-video YouTube Music wins.
        assertEquals(ytm, chooseLyrics("Lifetime", "Ben&Ben", null, listOf(badSynced, ytm), durationMs = 240_000L))
        // Right-song word-synced candidate still wins over plain/line YouTube Music lyrics.
        assertEquals(goodSynced, chooseLyrics("Lifetime", "Ben&Ben", null, listOf(badSynced, ytm, goodSynced), durationMs = 240_000L))
    }

    @Test
    fun chooseLyricsDoesNotDisqualifyTagalogOrSpanishCatalogLyricsAgainstEnglishYouTubeCaptions() {
        val englishCaptions = LyricsRepository.Result(
            LyricsSource.YOUTUBE_TRANSCRIPT,
            listOf(
                LyricLine(10_000L, "The only thing you want from me is your embrace when you're here with my heart"),
                LyricLine(20_000L, "Don't leave myself alone with all the memories we made together every night"),
            ),
        )
        val tagalogLyrics = LyricsRepository.Result(
            LyricsSource.LYRICS_PLUS,
            listOf(
                LyricLine(10_000L, "Gusto ko lamang sa buhay ay yakapin mo ako kaya hindi bakit naman ang mga ito"),
                LyricLine(20_000L, "Ikaw lang ang importante sa iyong mga bisig dama ko ang pag-ibig mo lagi"),
            ),
        )
        val tagalogWordSynced = LyricsRepository.Result(
            LyricsSource.BETTER_LYRICS,
            listOf(
                LyricLine(
                    10_000L,
                    "Gusto ko lamang sa buhay ay yakapin mo ako kaya hindi bakit naman ang mga ito",
                    listOf(LyricWord(10_000L, 11_000L, "Gusto")),
                ),
                LyricLine(
                    20_000L,
                    "Ikaw lang ang importante sa iyong mga bisig dama ko ang pag-ibig mo lagi",
                    listOf(LyricWord(20_000L, 21_000L, "Ikaw")),
                ),
            ),
        )
        // Majority of catalog providers are Tagalog ("tl"), while YouTube captions are English ("en"):
        // cross-check must NOT disqualify Tagalog lyrics against English captions.
        assertEquals(
            tagalogWordSynced,
            chooseLyrics("Gusto Ko Lamang Sa Buhay", "The Itchyworms", null, listOf(englishCaptions, tagalogLyrics, tagalogWordSynced), durationMs = 240_000L),
        )
    }

    @Test
    fun timestampsFitDurationRejectsLyricsExtendingFarPastTrackLength() {
        val fits = listOf(LyricLine(10_000L, "Verse"), LyricLine(190_000L, "Outro"))
        val tooLong = listOf(LyricLine(10_000L, "Verse"), LyricLine(260_000L, "Different longer song"))
        val plain = listOf(LyricLine(0L, "Unsynced line"))
        assertTrue(LyricsMatcher.timestampsFitDuration(fits, durationMs = 180_000L))
        assertFalse(LyricsMatcher.timestampsFitDuration(tooLong, durationMs = 180_000L))
        assertTrue(LyricsMatcher.timestampsFitDuration(plain, durationMs = 180_000L))
    }
}
