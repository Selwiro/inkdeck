package ink.inkdeck.data

import java.io.File
import java.nio.file.Files
import java.text.SimpleDateFormat
import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** T033：自动备份保留策略与导出文件名。 */
class BackupStoreTest {

    private fun tempDir(): File = Files.createTempDirectory("inkdeck-backup-test").toFile()

    @Test
    fun pruneKeepsNewestFiveBackupsAndIgnoresOtherFiles() {
        val dir = tempDir()
        try {
            val names = listOf(
                "backup-2026-11-01-08.00.00.colpkg",
                "backup-2026-11-02-08.00.00.colpkg",
                "backup-2026-11-03-08.00.00.colpkg",
                "backup-2026-11-04-08.00.00.colpkg",
                "backup-2026-11-05-08.00.00.colpkg",
                "backup-2026-11-06-08.00.00.colpkg",
                "backup-2026-11-07-08.00.00.colpkg",
            )
            names.forEach { File(dir, it).writeBytes(byteArrayOf(1)) }
            // 非备份文件不能被误删：用户导出、手写笔记、别的扩展名。
            val userExport = File(dir, "inkdeck-collection-20261107-080000.colpkg").apply { writeBytes(byteArrayOf(2)) }
            val note = File(dir, "backup-notes.txt").apply { writeText("keep") }

            assertEquals(BackupStore.MAX_BACKUPS, 5)
            val removed = pruneBackups(dir)

            assertEquals(2, removed.size)
            assertTrue(removed.contains("backup-2026-11-01-08.00.00.colpkg"))
            assertTrue(removed.contains("backup-2026-11-02-08.00.00.colpkg"))
            names.drop(2).forEach { assertTrue("应保留最新 5 份：$it", File(dir, it).isFile) }
            assertTrue(userExport.isFile)
            assertTrue(note.isFile)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun pruneNoopWhenWithinLimit() {
        val dir = tempDir()
        try {
            repeat(3) { index -> File(dir, "backup-2026-11-0${index + 1}-08.00.00.colpkg").writeBytes(byteArrayOf(1)) }
            assertTrue(pruneBackups(dir, keep = 5).isEmpty())
            assertEquals(3, dir.listFiles()?.size)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun exportFileNameCarriesKindAndTimestamp() {
        val time = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).parse("2026-11-19 10:15:30")!!
        assertEquals("inkdeck-deck-20261119-101530.apkg", exportFileName(BackupKind.APKG, time))
        assertEquals(
            "inkdeck-collection-20261119-101530.colpkg",
            exportFileName(BackupKind.COLPKG, time),
        )
        // 两个类型的默认名不能相同，避免 SAF 覆盖提示混淆。
        assertFalse(exportFileName(BackupKind.APKG, time) == exportFileName(BackupKind.COLPKG, time))
    }
}
