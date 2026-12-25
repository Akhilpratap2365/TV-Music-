package com.music.bitchord.data.tags

import java.io.File
import java.io.IOException
import java.nio.file.Files
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LocalTagStorageReplaceTest {

    @Test
    fun failedStagingLeavesTheTrackUntouched() {
        val dir = Files.createTempDirectory("rechord-tag-storage-stage").toFile()
        try {
            val target = File(dir, "song.mp3")
            val tmp = File(dir, ".song.mp3.rechord.tmp")
            val original = byteArrayOf(1, 2, 3, 4)
            target.writeBytes(original)
            tmp.writeBytes(byteArrayOf(9, 9, 9))
            var backups = 0

            val ok = LocalTagStorage.replaceDirectFile(
                tmp = tmp,
                target = target,
                ensureBackup = {
                    backups++
                    null
                },
                rename = { _, _ -> false },
                copy = { _, _ -> throw IOException("No space left on device") },
            )

            assertFalse("A failed staging copy must report failure", ok)
            assertArrayEquals("The original track must keep its old bytes", original, target.readBytes())
            assertFalse("A failed staging copy must not leave a partial .part file", partOf(target).exists())
            assertEquals("No backup is needed while the target is untouched", 0, backups)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun fallbackStagesAndRenamesTheCompleteCopy() {
        val dir = Files.createTempDirectory("rechord-tag-storage-rename").toFile()
        try {
            val target = File(dir, "song.mp3")
            val tmp = File(dir, ".song.mp3.rechord.tmp")
            val original = byteArrayOf(1, 2, 3, 4)
            target.writeBytes(original)
            tmp.writeBytes(byteArrayOf(9, 9, 9))
            var renames = 0

            val ok = LocalTagStorage.replaceDirectFile(
                tmp = tmp,
                target = target,
                ensureBackup = { error("The backup is not needed when the staged rename works") },
                rename = { from, to ->
                    if (++renames == 1) {
                        false
                    } else {
                        to.delete()
                        from.renameTo(to)
                    }
                },
                copy = { from, to ->
                    // The live file has not been touched while the staged copy is written.
                    assertArrayEquals(original, target.readBytes())
                    to.writeBytes(from.readBytes())
                },
            )

            assertTrue(ok)
            assertArrayEquals(byteArrayOf(9, 9, 9), target.readBytes())
            assertFalse(tmp.exists())
            assertFalse(partOf(target).exists())
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun refusedStagedRenameWritesTheCompleteCopyThrough() {
        val dir = Files.createTempDirectory("rechord-tag-storage-through").toFile()
        try {
            val target = File(dir, "song.mp3")
            val tmp = File(dir, ".song.mp3.rechord.tmp")
            target.writeBytes(byteArrayOf(1, 2, 3, 4))
            tmp.writeBytes(byteArrayOf(9, 9, 9))

            val ok = LocalTagStorage.replaceDirectFile(
                tmp = tmp,
                target = target,
                ensureBackup = { null },
                rename = { _, _ -> false },
                copy = { from, to -> to.writeBytes(from.readBytes()) },
            )

            assertTrue(ok)
            assertArrayEquals(byteArrayOf(9, 9, 9), target.readBytes())
            assertFalse(tmp.exists())
            assertFalse(partOf(target).exists())
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun interruptedLastResortWriteKeepsStagedCopyAndRestoresTheTrack() {
        val dir = Files.createTempDirectory("rechord-tag-storage-interrupted").toFile()
        try {
            val target = File(dir, "song.mp3")
            val tmp = File(dir, ".song.mp3.rechord.tmp")
            val backup = File(dir, "backup.mp3")
            val original = byteArrayOf(1, 2, 3, 4)
            target.writeBytes(original)
            tmp.writeBytes(byteArrayOf(9, 9, 9))
            backup.writeBytes(original)
            var copies = 0

            val ok = LocalTagStorage.replaceDirectFile(
                tmp = tmp,
                target = target,
                ensureBackup = { backup },
                rename = { _, _ -> false },
                copy = { from, to ->
                    when (++copies) {
                        1 -> to.writeBytes(from.readBytes())
                        2 -> {
                            // Cut off midway through overwriting the target.
                            to.writeBytes(byteArrayOf(9))
                            throw IOException("write interrupted")
                        }
                        else -> error("Unexpected copy #$copies")
                    }
                },
            )

            assertFalse(ok)
            val staged = partOf(target)
            assertTrue("The complete staged copy must survive", staged.exists())
            assertArrayEquals(byteArrayOf(9, 9, 9), staged.readBytes())
            assertArrayEquals("The original track must be restored from backup", original, target.readBytes())
            assertFalse("The redundant temp copy is cleaned up", tmp.exists())
        } finally {
            dir.deleteRecursively()
        }
    }

    private fun partOf(target: File) = File(target.parentFile, ".${target.name}.rechord.part")
}
