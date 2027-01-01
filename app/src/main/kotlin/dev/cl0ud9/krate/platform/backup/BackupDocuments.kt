package dev.cl0ud9.krate.platform.backup

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract

// the files the system picker hands back. Both of these read and write, so they're for a background thread. What's in
// them is never logged: an app's settings can hold account details

internal fun readBackupDocument(
    context: Context,
    uri: Uri,
    packageName: String,
): BackupFileReading {
    // a document provider can fail in its own ways, not only with IOException
    val bytes =
        runCatching {
            context.contentResolver.openInputStream(uri)?.use { readUpTo(it, MAX_BACKUP_FILE_BYTES) }
        }.getOrNull() ?: return BackupFileReading.Unreadable
    return readBackupFile(bytes, packageName, System.currentTimeMillis())
}

// false when it couldn't be written whole; the file the picker just made is then removed, not left empty or cut short
internal fun writeBackupDocument(
    context: Context,
    uri: Uri,
    bytes: ByteArray,
): Boolean {
    val written =
        runCatching {
            context.contentResolver.openOutputStream(uri, "wt")?.use { it.write(bytes) } != null
        }.getOrDefault(false)
    if (!written) removeBackupDocument(context, uri)
    return written
}

internal fun removeBackupDocument(
    context: Context,
    uri: Uri,
) {
    runCatching { DocumentsContract.deleteDocument(context.contentResolver, uri) }
}
