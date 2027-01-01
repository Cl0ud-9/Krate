package dev.cl0ud9.krate.platform.backup

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import java.io.ByteArrayOutputStream
import java.io.InputStream

// a saved backup as a file the person keeps: the app's settings text, with which app it came from and when, so a file
// is only ever loaded back into the app it belongs to

internal const val MAX_BACKUP_FILE_BYTES = 2 * 1024 * 1024
internal const val BACKUP_FILE_TYPE = "application/json"

private const val KIND = "krate-app-backup"
private const val VERSION = 1
private const val READ_CHUNK = 8 * 1024

// what a picked file turned out to be
internal sealed interface BackupFileReading {
    data class Ready(
        val backup: SavedBackup,
    ) : BackupFileReading

    data class OtherApp(
        val appName: String,
    ) : BackupFileReading

    data object NewerKrate : BackupFileReading

    data object TooLarge : BackupFileReading

    data object NotABackup : BackupFileReading

    data object Unreadable : BackupFileReading
}

internal fun encodeBackupFile(
    packageName: String,
    appName: String,
    backup: SavedBackup,
): ByteArray =
    buildJsonObject {
        put("kind", KIND)
        put("version", VERSION)
        put("app", packageName)
        put("name", appName)
        put("savedAt", backup.savedAtMillis)
        put("settings", backup.text)
    }.toString().toByteArray()

// [packageName] is the app the file is being loaded into; [nowMillis] stands in for a missing or impossible date
internal fun readBackupFile(
    bytes: ByteArray,
    packageName: String,
    nowMillis: Long,
): BackupFileReading {
    val file = parse(bytes)
    val version = file?.number("version")
    return when {
        bytes.size > MAX_BACKUP_FILE_BYTES -> BackupFileReading.TooLarge
        file == null || file.string("kind") != KIND || version == null -> BackupFileReading.NotABackup
        version > VERSION -> BackupFileReading.NewerKrate
        else -> contentsOf(file, packageName, nowMillis)
    }
}

private fun contentsOf(
    file: JsonObject,
    packageName: String,
    nowMillis: Long,
): BackupFileReading {
    val app = file.string("app")
    val settings = file.string("settings")
    return when {
        app.isNullOrBlank() || settings.isNullOrBlank() -> BackupFileReading.NotABackup
        app != packageName -> BackupFileReading.OtherApp(file.string("name")?.takeIf { it.isNotBlank() } ?: app)
        else -> {
            val savedAt = file.number("savedAt")?.takeIf { it in 1..nowMillis } ?: nowMillis
            BackupFileReading.Ready(SavedBackup(settings, savedAt))
        }
    }
}

// null for anything that isn't a JSON object in UTF-8, or is too large to be worth reading
private fun parse(bytes: ByteArray): JsonObject? {
    if (bytes.size > MAX_BACKUP_FILE_BYTES) return null
    return runCatching {
        val text = bytes.decodeToString(throwOnInvalidSequence = true).removePrefix("\uFEFF")
        Json.parseToJsonElement(text).jsonObject
    }.getOrNull()
}

private fun JsonObject.string(key: String): String? = (get(key) as? JsonPrimitive)?.takeIf { it.isString }?.content

private fun JsonObject.number(key: String): Long? =
    (get(key) as? JsonPrimitive)?.takeUnless { it.isString }?.content?.toLongOrNull()

// the whole stream, or one byte past [limit] for anything longer, so a file of any size costs no more than that
internal fun readUpTo(
    input: InputStream,
    limit: Int,
): ByteArray {
    val out = ByteArrayOutputStream()
    val buffer = ByteArray(READ_CHUNK)
    while (out.size() <= limit) {
        val read = input.read(buffer, 0, minOf(buffer.size, limit + 1 - out.size()))
        if (read < 0) break
        out.write(buffer, 0, read)
    }
    return out.toByteArray()
}

// a name a file manager shows plainly: the app's, with anything a file name can't hold left out
internal fun backupFileName(appName: String): String {
    val safe = appName.replace(Regex("[^\\p{L}\\p{N}._-]+"), "-").trim('-', '.')
    return "${safe.ifEmpty { "app" }}-settings-backup.json"
}

// what loading a file should do, given what's saved for the app now
internal sealed interface BackupLoadPlan {
    data class Save(
        val backup: SavedBackup,
    ) : BackupLoadPlan

    // there's a good backup in the way: asked about first
    data class Confirm(
        val backup: SavedBackup,
        val replacing: SavedBackup,
    ) : BackupLoadPlan

    data object AlreadyThere : BackupLoadPlan

    data class Refuse(
        val reason: String,
    ) : BackupLoadPlan
}

internal fun planBackupLoad(
    reading: BackupFileReading,
    existing: SavedBackup?,
    appName: String,
): BackupLoadPlan =
    when (reading) {
        is BackupFileReading.Ready ->
            when {
                existing == null -> BackupLoadPlan.Save(reading.backup)
                existing.text == reading.backup.text -> BackupLoadPlan.AlreadyThere
                else -> BackupLoadPlan.Confirm(reading.backup, existing)
            }
        is BackupFileReading.OtherApp ->
            BackupLoadPlan.Refuse("That file is a backup of ${reading.appName}, not $appName.")
        BackupFileReading.NewerKrate ->
            BackupLoadPlan.Refuse("That file comes from a newer Krate. Update this one and try again.")
        BackupFileReading.TooLarge -> BackupLoadPlan.Refuse("That file is far too large to be a settings backup.")
        BackupFileReading.NotABackup ->
            BackupLoadPlan.Refuse("That isn't a backup file saved by Krate, so nothing was changed.")
        BackupFileReading.Unreadable -> BackupLoadPlan.Refuse("Krate couldn't read that file. Try picking it again.")
    }
