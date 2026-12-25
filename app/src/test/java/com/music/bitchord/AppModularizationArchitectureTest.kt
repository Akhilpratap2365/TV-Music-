package com.music.bitchord

import java.io.File
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Locks the line-count budgets established by the app-shell modularization so
 * [MainActivity], [SettingsSheet], [DetailScreen], and [MainViewModel] never
 * silently regress back into monoliths or reintroduce DEX register exceptions.
 */
class AppModularizationArchitectureTest {

    @Test
    fun mainActivityStaysUnderLineBudget() {
        assertLineBudget(
            relativePath = "src/main/java/com/music/bitchord/MainActivity.kt",
            maxLines = MAX_MAIN_ACTIVITY_LINES,
        )
    }

    @Test
    fun settingsSheetStaysUnderLineBudget() {
        assertLineBudget(
            relativePath = "src/main/java/com/music/bitchord/ui/screens/SettingsSheet.kt",
            maxLines = MAX_SETTINGS_SHEET_LINES,
        )
    }

    @Test
    fun detailScreenStaysUnderLineBudget() {
        assertLineBudget(
            relativePath = "src/main/java/com/music/bitchord/ui/screens/DetailScreen.kt",
            maxLines = MAX_DETAIL_SCREEN_LINES,
        )
    }

    @Test
    fun mainViewModelStaysUnderLineBudget() {
        assertLineBudget(
            relativePath = "src/main/java/com/music/bitchord/ui/MainViewModel.kt",
            maxLines = MAX_MAIN_VIEW_MODEL_LINES,
        )
    }

    @Test
    fun dexRegisterBudgetTestHasNoLegacyExceptions() {
        val testFile = resolveAppFile("src/test/java/com/music/bitchord/DexRegisterBudgetTest.kt")
        val content = testFile.readText()
        assertFalse(
            "DexRegisterBudgetTest must enforce universal <= 240 register budget without legacyBudgetFor exceptions.",
            content.contains("legacyBudgetFor"),
        )
    }

    @Test
    fun modularizedDelegatesAndShellModulesExist() {
        val expectedFiles = listOf(
            "src/main/java/com/music/bitchord/ui/app/AppFrostedMenus.kt",
            "src/main/java/com/music/bitchord/ui/app/AppShellState.kt",
            "src/main/java/com/music/bitchord/ui/app/AppShellBundles.kt",
            "src/main/java/com/music/bitchord/ui/app/AppPlaybackActions.kt",
            "src/main/java/com/music/bitchord/ui/app/AppPageHost.kt",
            "src/main/java/com/music/bitchord/ui/app/AppChromeBars.kt",
            "src/main/java/com/music/bitchord/ui/app/AppNowPlayingHost.kt",
            "src/main/java/com/music/bitchord/ui/app/AppActionMenus.kt",
            "src/main/java/com/music/bitchord/ui/app/AppOverlaysHost.kt",
            "src/main/java/com/music/bitchord/ui/screens/SettingsPrimitives.kt",
            "src/main/java/com/music/bitchord/ui/screens/SettingsChoicePages.kt",
            "src/main/java/com/music/bitchord/ui/screens/SettingsAudioSections.kt",
            "src/main/java/com/music/bitchord/ui/screens/SettingsGeneralSections.kt",
            "src/main/java/com/music/bitchord/ui/screens/DetailHeaders.kt",
            "src/main/java/com/music/bitchord/ui/screens/DetailRowsAndShelves.kt",
            "src/main/java/com/music/bitchord/ui/screens/DetailContentList.kt",
            "src/main/java/com/music/bitchord/ui/viewmodel/LyricsViewModelDelegate.kt",
            "src/main/java/com/music/bitchord/ui/viewmodel/SearchViewModelDelegate.kt",
            "src/main/java/com/music/bitchord/ui/viewmodel/FeedViewModelDelegate.kt",
            "src/main/java/com/music/bitchord/ui/viewmodel/LocalLibraryViewModelDelegate.kt",
            "src/main/java/com/music/bitchord/ui/viewmodel/AccountSessionViewModelDelegate.kt",
        )
        for (relative in expectedFiles) {
            val file = resolveAppFile(relative)
            assertTrue("Expected modularized file $relative to exist and be non-empty", file.length() > 0L)
        }
    }

    private fun assertLineBudget(relativePath: String, maxLines: Int) {
        val file = resolveAppFile(relativePath)
        val lineCount = file.readLines().size
        assertTrue(
            "$relativePath has $lineCount lines, exceeding modularization budget of $maxLines lines. " +
                "Extract new logic into a focused helper or delegate instead of growing the monolith.",
            lineCount <= maxLines,
        )
    }

    private fun resolveAppFile(relativeToApp: String): File {
        val candidates = listOf(
            File(relativeToApp),
            File("app/$relativeToApp"),
        )
        return candidates.firstOrNull { it.isFile }
            ?: error("Could not locate $relativeToApp from working directory ${File(".").absolutePath}")
    }

    private companion object {
        const val MAX_MAIN_ACTIVITY_LINES = 700
        const val MAX_SETTINGS_SHEET_LINES = 850
        const val MAX_DETAIL_SCREEN_LINES = 1_700
        const val MAX_MAIN_VIEW_MODEL_LINES = 2_900
    }
}
