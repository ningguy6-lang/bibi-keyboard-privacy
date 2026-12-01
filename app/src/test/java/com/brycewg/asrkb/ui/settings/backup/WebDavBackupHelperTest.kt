package com.brycewg.asrkb.ui.settings.backup

import org.junit.Assert.assertEquals
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test

class WebDavBackupHelperTest {
    @Test
    fun clipboardUsesTheConfiguredHttpsPath() {
        val webDav = checkNotNull(
            WebDavBackupHelper.fromInput("https://dav.example.test/remote.php/dav/files/user/", "user", "test-password")
        )
        assertEquals(
            "https://dav.example.test/remote.php/dav/files/user/BiBiKeyboard/clipboard.enc",
            webDav.clipboardDestination
        )
    }

    @Test
    fun oversizedClipboardIsRejectedBeforeAnyRequest() = runBlocking {
        val dav = requireNotNull(WebDavBackupHelper.fromInput("https://dav.example.test", "", ""))
        assertFalse(dav.uploadClipboard("a".repeat(65_537), "test-passphrase"))
        assertFalse(dav.uploadClipboard("文".repeat(30_000), "test-passphrase"))
    }

    @Test
    fun rejectsInsecureAndCredentialBearingAddresses() {
        assertNull(WebDavBackupHelper.fromInput("http://dav.example.test/", "user", "test-password"))
        assertNull(WebDavBackupHelper.fromInput("https://user:test-password@dav.example.test/", "", ""))
        assertNull(WebDavBackupHelper.fromInput("https://dav.example.test/?token=test", "user", "test-password"))
    }
}
