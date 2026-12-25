package com.music.bitchord.playback

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Keeps playback from drifting back into one file. See docs/PLAYBACK-ARCHITECTURE.md. */
class PlaybackArchitectureTest {
    private val playback: File = listOf("src/main/java", "app/src/main/java")
        .map { File(it, "com/music/bitchord/playback") }
        .first { it.isDirectory }

    private val sources = playback.walkTopDown().filter { it.extension == "kt" }.toList()

    private fun File.code() = readLines().filterNot {
        val line = it.trim()
        line.startsWith("*") || line.startsWith("//") || line.startsWith("/*")
    }

    private fun filesCalling(call: String) = sources
        .filter { file -> file.code().any { call in it } }
        .map { it.relativeTo(playback).invariantSeparatorsPath }

    @Test
    fun onlyTheOutputRouterPicksThePlayersDevice() {
        assertEquals(listOf("output/OutputRouter.kt"), filesCalling(".setPreferredAudioDevice("))
    }

    @Test
    fun outputChangesReachTheCoordinatorThroughOneDoor() {
        assertEquals(listOf("PlaybackService.kt"), filesCalling("outputCoordinator.request("))
        val requests = File(playback, "PlaybackService.kt").code().count { "outputCoordinator.request(" in it }
        assertEquals(1, requests)
    }

    /**
     * The session's facade refreshes after the player's callbacks. Read from one,
     * it is a step behind, and the watch shows "loading" for the whole song.
     */
    @Test
    fun widgetsAndTheWatchAreToldWhatThePlayerSaysNow() {
        val publish = File(playback, "PlaybackService.kt").code()
            .dropWhile { "private fun publishWidgetState(" !in it }
            .takeWhile { it != "    }" }
        assertTrue(publish.any { "val reported: Player = sessionFacade?.currentDelegate ?: exoPlayer" in it })
        assertTrue(publish.none { "mediaSession" in it })
    }

    @Test
    fun theServiceOnlyGetsSmaller() {
        val lines = File(playback, "PlaybackService.kt").readLines().size
        assertTrue(
            "PlaybackService.kt has $lines lines. Put new behaviour in its own unit; " +
                "lower the budget when the file shrinks.",
            lines <= SERVICE_LINE_BUDGET,
        )
    }

    private companion object {
        const val SERVICE_LINE_BUDGET = 2_550
    }
}
