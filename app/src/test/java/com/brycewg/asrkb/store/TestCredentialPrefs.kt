package com.brycewg.asrkb.store

import android.content.Context
import javax.crypto.KeyGenerator

private val testStorageKey = KeyGenerator.getInstance("AES").run {
    init(256)
    generateKey()
}

internal fun credentialTestPrefs(context: Context): Prefs = Prefs(context) { testStorageKey }
