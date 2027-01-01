package dev.cl0ud9.krate.platform.backup

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.io.File

// an app's settings as the text it exported them to, and when Krate saved it
data class SavedBackup(
    val text: String,
    val savedAtMillis: Long,
)

// one saved backup per app, kept in Krate's own storage where no other app can read it
object AppBackups {
    private const val DIRECTORY = "app-backups"

    private val mutableChanges = MutableStateFlow(0)

    // moves on whenever a backup is saved or deleted, so screens read it again
    val changes: StateFlow<Int> = mutableChanges.asStateFlow()

    // false when it couldn't be written; the backup that was there stays as it was then. [savedAtMillis] keeps the
    // time of a backup loaded from a file, instead of calling it new
    fun save(
        context: Context,
        packageName: String,
        text: String,
        savedAtMillis: Long? = null,
    ): Boolean {
        val saved = writeWhole(fileFor(context, packageName), text, savedAtMillis)
        if (saved) mutableChanges.update { it + 1 }
        return saved
    }

    fun read(
        context: Context,
        packageName: String,
    ): SavedBackup? =
        fileFor(context, packageName)
            .takeIf { it.isFile }
            ?.let { file -> runCatching { SavedBackup(file.readText(), file.lastModified()) }.getOrNull() }
            ?.takeIf { it.text.isNotBlank() }

    fun delete(
        context: Context,
        packageName: String,
    ) {
        fileFor(context, packageName).delete()
        mutableChanges.update { it + 1 }
    }

    private fun fileFor(
        context: Context,
        packageName: String,
    ) = File(File(context.filesDir, DIRECTORY), "$packageName.txt")
}
