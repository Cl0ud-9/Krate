package dev.cl0ud9.krate.ui.util

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context

internal fun Context.copyText(text: String) {
    getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("plain text", text))
}
