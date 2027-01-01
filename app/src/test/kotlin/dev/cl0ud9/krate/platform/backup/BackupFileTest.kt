package dev.cl0ud9.krate.platform.backup

import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

private const val PACKAGE = "com.example.app"
private const val NOW = 2_000_000L

class BackupFileTest {
    @get:Rule
    val folder = TemporaryFolder()

    private val backup = SavedBackup("\"theme\": \"dark\",\n\"name\": \"Zoë\"", 1_000_000L)

    private fun read(text: String) = readBackupFile(text.toByteArray(), PACKAGE, NOW)

    private fun file(
        version: String = "1",
        app: String = PACKAGE,
        settings: String = "\"a\": 1",
        savedAt: String = "5",
    ) = """{"kind":"krate-app-backup","version":$version,"app":"$app","savedAt":$savedAt,""" +
        """"settings":${JsonPrimitive(settings)}}"""

    @Test
    fun `a saved file loads back with the same settings and time`() {
        val bytes = encodeBackupFile(PACKAGE, "App", backup)

        assertEquals(BackupFileReading.Ready(backup), readBackupFile(bytes, PACKAGE, NOW))
    }

    @Test
    fun `a file of another app is named, not loaded`() {
        val bytes = encodeBackupFile("com.example.other", "Other", backup)

        assertEquals(BackupFileReading.OtherApp("Other"), readBackupFile(bytes, PACKAGE, NOW))
    }

    @Test
    fun `anything that isn't a Krate backup is turned down`() {
        val whole = encodeBackupFile(PACKAGE, "App", backup).decodeToString()
        val garbage =
            listOf(
                "",
                "not json",
                "[1, 2]",
                "{\"theme\": \"dark\"}",
                whole.dropLast(10),
                file(settings = "  "),
                file(app = ""),
                file(version = "\"1\""),
            )

        garbage.forEach { assertEquals(it, BackupFileReading.NotABackup, read(it)) }
        val binary = byteArrayOf(0xC3.toByte(), 0x28, 0x00, 0xFF.toByte())
        assertEquals(BackupFileReading.NotABackup, readBackupFile(binary, PACKAGE, NOW))
    }

    @Test
    fun `a file from a newer Krate says so`() {
        assertEquals(BackupFileReading.NewerKrate, read(file(version = "2")))
    }

    @Test
    fun `a missing or future date counts as now`() {
        val ready = read(file(savedAt = "${NOW + 1}")) as BackupFileReading.Ready

        assertEquals(NOW, ready.backup.savedAtMillis)
    }

    @Test
    fun `a byte order mark is ignored`() {
        assertTrue(read("\uFEFF" + file()) is BackupFileReading.Ready)
    }

    @Test
    fun `an oversized file is turned down, and read no further than one byte past the limit`() {
        val huge = ByteArray(MAX_BACKUP_FILE_BYTES + 5_000)

        val read = readUpTo(huge.inputStream(), MAX_BACKUP_FILE_BYTES)

        assertEquals(MAX_BACKUP_FILE_BYTES + 1, read.size)
        assertEquals(BackupFileReading.TooLarge, readBackupFile(read, PACKAGE, NOW))
    }

    @Test
    fun `a short stream is read whole`() {
        val bytes = ByteArray(20_000) { it.toByte() }

        assertArrayEquals(bytes, readUpTo(bytes.inputStream(), MAX_BACKUP_FILE_BYTES))
    }

    @Test
    fun `the file name keeps the app's name, without what a file name can't hold`() {
        assertEquals("YouTube-RE-settings-backup.json", backupFileName("YouTube RE"))
        assertEquals("a-b-settings-backup.json", backupFileName("../a/b"))
        assertEquals("app-settings-backup.json", backupFileName("///"))
    }

    @Test
    fun `a good backup is only replaced after asking`() {
        val ready = BackupFileReading.Ready(backup)
        val other = SavedBackup("\"theme\": \"light\"", 3L)

        assertEquals(BackupLoadPlan.Save(backup), planBackupLoad(ready, null, "App"))
        assertEquals(BackupLoadPlan.Confirm(backup, other), planBackupLoad(ready, other, "App"))
        assertEquals(BackupLoadPlan.AlreadyThere, planBackupLoad(ready, backup.copy(savedAtMillis = 9L), "App"))
    }

    @Test
    fun `a file that can't be used never leads to a save`() {
        val bad =
            listOf(
                BackupFileReading.OtherApp("Other"),
                BackupFileReading.NewerKrate,
                BackupFileReading.TooLarge,
                BackupFileReading.NotABackup,
                BackupFileReading.Unreadable,
            )

        bad.forEach { assertTrue(planBackupLoad(it, backup, "App") is BackupLoadPlan.Refuse) }
    }

    @Test
    fun `writing replaces the old file whole and leaves nothing beside it`() {
        val target = File(folder.root, "backups/app.txt")

        assertTrue(writeWhole(target, "first"))
        assertTrue(writeWhole(target, "second", modifiedAtMillis = 1_600_000_000_000L))

        assertEquals("second", target.readText())
        assertEquals(1_600_000_000_000L, target.lastModified())
        assertEquals(listOf("app.txt"), target.parentFile?.list()?.toList())
    }

    @Test
    fun `a write that can't happen says so`() {
        val notAFolder = folder.newFile("taken")

        assertFalse(writeWhole(File(notAFolder, "app.txt"), "text"))
    }
}
