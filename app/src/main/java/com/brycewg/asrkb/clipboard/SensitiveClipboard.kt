package com.brycewg.asrkb.clipboard

import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.os.PersistableBundle

/** Marks text as sensitive when the user explicitly copies it. */
internal fun copySensitiveText(context: Context, label: String, text: String): Boolean {
    val clipboard = context.getSystemService(ClipboardManager::class.java) ?: return false
    val clip = ClipData.newPlainText(label, text).apply {
        description.extras = PersistableBundle().apply {
            putBoolean(ClipDescription.EXTRA_IS_SENSITIVE, true)
        }
    }
    return try {
        clipboard.setPrimaryClip(clip)
        true
    } catch (_: RuntimeException) {
        false
    }
}
