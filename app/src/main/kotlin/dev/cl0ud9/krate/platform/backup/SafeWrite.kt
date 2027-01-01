package dev.cl0ud9.krate.platform.backup

import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption

// written beside the file first and moved over it only once whole, so a full phone or a stopped process can't leave
// half a file where a good one was
internal fun writeWhole(
    file: File,
    text: String,
    modifiedAtMillis: Long? = null,
): Boolean {
    var staged: File? = null
    return try {
        file.parentFile?.mkdirs()
        val partial = File.createTempFile("staged-", ".tmp", file.parentFile).also { staged = it }
        partial.writeText(text)
        modifiedAtMillis?.let { partial.setLastModified(it) }
        Files.move(partial.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING)
        true
    } catch (_: IOException) {
        false
    } finally {
        staged?.delete()
    }
}
