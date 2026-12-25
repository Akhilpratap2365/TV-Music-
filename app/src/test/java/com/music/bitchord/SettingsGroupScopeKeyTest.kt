package com.music.bitchord

import com.music.bitchord.ui.screens.SettingsGroupScope
import com.music.bitchord.ui.screens.SettingsSearch
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

class SettingsGroupScopeKeyTest {

    @Test
    fun distinctRowsReceiveDistinctDeterministicKeys() {
        fun collectKeys(): List<Any> {
            val scope = SettingsGroupScope(SettingsSearch(""), header = "Appearance")
            scope.row("Theme", "dark", "light") {}
            scope.row("App font", "typography") {}
            scope.row("Now Playing layout", "vinyl", "poster") {}
            return scope.entries.map { it.key }
        }

        val first = collectKeys()
        val second = collectKeys()
        assertEquals(3, first.toSet().size)
        assertEquals(first, second)
    }

    @Test
    fun explicitKeysSurviveQueryTransitionsWithoutCollidingAtIndexZero() {
        fun collectFor(query: String): List<Any> {
            val scope = SettingsGroupScope(SettingsSearch(query), header = "Appearance")
            scope.row("Full-screen cover art", "cover", "default", key = "default_layout_opt_cover") {}
            scope.row("Player theme", "theme", "default", key = "default_layout_opt_theme") {}
            scope.row("Hide volume bar", "Default", "volume", key = "hide_volume_bar_DEFAULT") {}
            scope.row("Hide volume bar", "Vinyl", "volume", key = "hide_volume_bar_VINYL") {}
            return scope.entries.map { it.key }
        }

        val volumeKeys = collectFor("volume")
        assertEquals(listOf("hide_volume_bar_DEFAULT", "hide_volume_bar_VINYL"), volumeKeys)

        val defaultKeys = collectFor("cover")
        assertEquals(listOf("default_layout_opt_cover"), defaultKeys)

        assertNotEquals(volumeKeys.first(), defaultKeys.first())
    }

    @Test
    fun duplicateKeywordsInSameGroupAreDisambiguatedDeterministically() {
        val scope = SettingsGroupScope(SettingsSearch(""), header = "Appearance")
        scope.row("Hide volume bar", "volume") {}
        scope.row("Hide volume bar", "volume") {}
        scope.row("Hide volume bar", "volume") {}

        val keys = scope.entries.map { it.key }
        assertEquals(3, keys.size)
        assertEquals(3, keys.toSet().size)
        assertEquals("Hide volume bar\u0000volume", keys[0])
        assertEquals("Hide volume bar\u0000volume" to 1, keys[1])
        assertEquals("Hide volume bar\u0000volume" to 2, keys[2])
    }

    @Test
    fun duplicateKeysStayDeterministicEvenWhenEarlierMatchingDiffers() {
        fun collect(query: String): List<Any> {
            val scope = SettingsGroupScope(SettingsSearch(query), header = "Appearance")
            scope.row("Alpha", key = "shared") {}
            scope.row("Beta", key = "shared") {}
            return scope.entries.map { it.key }
        }

        assertEquals(listOf("shared", "shared" to 1), collect(""))
        assertEquals(listOf("shared" to 1), collect("Beta"))
    }

    @Test
    fun explicitKeyStaysStableWhenStateDependentKeywordsChange() {
        fun collectAutomixKey(smartFade: Boolean): Any {
            val scope = SettingsGroupScope(SettingsSearch(""), header = "Playback")
            scope.row(
                "Automix",
                "crossfade",
                "Art transition".takeIf { smartFade },
                "Mini art transition".takeIf { smartFade },
                key = "automix",
            ) {}
            return scope.entries.single().key
        }

        assertEquals(collectAutomixKey(false), collectAutomixKey(true))
    }

    @Test
    fun searchOnlyRowStaysHiddenWhenBlankOrMatchingHeaderAndShowsOnExplicitKeyword() {
        fun runSearch(query: String): Pair<List<Any>, Boolean> {
            val search = SettingsSearch(query)
            val scope = SettingsGroupScope(search, header = "Audio Quality")
            scope.row("JioSaavn", "saavn", key = "jiosaavn", searchOnly = true) {}
            return scope.entries.map { it.key } to search.anyMatch
        }

        assertEquals(emptyList<Any>() to false, runSearch(""))
        assertEquals(emptyList<Any>() to false, runSearch("Audio Quality"))
        assertEquals(emptyList<Any>() to false, runSearch("audio"))
        assertEquals(listOf("jiosaavn") to true, runSearch("jiosaavn"))
        assertEquals(listOf("jiosaavn") to true, runSearch("saavn"))
        assertEquals(listOf("jiosaavn") to true, runSearch("JIO"))
    }
}
