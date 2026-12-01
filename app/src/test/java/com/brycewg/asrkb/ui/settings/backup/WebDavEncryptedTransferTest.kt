package com.brycewg.asrkb.ui.settings.backup

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.brycewg.asrkb.ui.settings.compose.screens.EncryptedFileAction
import com.brycewg.asrkb.ui.settings.compose.screens.openFile
import com.brycewg.asrkb.ui.settings.compose.screens.writeFile
import com.brycewg.asrkb.store.Prefs
import com.brycewg.asrkb.store.credentialTestPrefs
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.runBlocking
import okhttp3.Credentials
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.tls.HandshakeCertificates
import okhttp3.tls.HeldCertificate
import okio.Buffer
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class WebDavEncryptedTransferTest {
    private val server = MockWebServer()
    private lateinit var dav: WebDavBackupHelper
    private lateinit var prefs: Prefs
    private val passphrase = "file-password-测试"
    private val base = "/dav/BiBiKeyboard/"

    @Before fun setUp() {
        val identity = HeldCertificate.Builder().addSubjectAlternativeName("localhost").build()
        val serverTls = HandshakeCertificates.Builder().heldCertificate(identity).build()
        server.useHttps(serverTls.sslSocketFactory(), false)
        server.start()
        val trust = HandshakeCertificates.Builder().addTrustedCertificate(identity.certificate).build()
        val client = OkHttpClient.Builder().sslSocketFactory(trust.sslSocketFactory(), trust.trustManager)
            .followRedirects(false).callTimeout(3, TimeUnit.SECONDS).build()
        dav = checkNotNull(WebDavBackupHelper.fromInput(server.url("/dav/").toString(), "user", "login-password", client))
        val context = ApplicationProvider.getApplicationContext<Context>()
        context.getSharedPreferences("asr_prefs", Context.MODE_PRIVATE).edit().clear().commit()
        prefs = credentialTestPrefs(context)
    }

    @After fun tearDown() = server.shutdown()

    private fun next() = checkNotNull(server.takeRequest(1, TimeUnit.SECONDS))
    private fun reply(bytes: ByteArray) = server.enqueue(MockResponse().setBody(Buffer().write(bytes)))

    @Test fun fullBackupPublishesOnlyAfterTheEncryptedUploadAndRestoresFromTheStablePath() = runBlocking {
        prefs.sfApiKey = "sample-provider-key"
        repeat(3) { server.enqueue(MockResponse().setResponseCode(201)) }
        dav.uploadDevice(prefs, passphrase, true)
        assertEquals("MKCOL", next().method)
        val put = next()
        val move = next()
        assertEquals("PUT", put.method)
        assertEquals("MOVE", move.method)
        assertEquals(put.path, move.path)
        assertTrue(put.path!!.startsWith(base + ".upload-"))
        assertEquals(server.url(base + "device-backup.enc").toString(), move.getHeader("Destination"))
        val body = put.body.readByteArray()
        assertFalse(body.toString(Charsets.UTF_8).contains("sample-provider-key"))
        prefs.sfApiKey = ""
        reply(body)
        assertTrue(dav.restoreDevice(prefs, passphrase))
        assertEquals("sample-provider-key", prefs.sfApiKey)
        assertEquals(base + "device-backup.enc", next().path)
        reply(body)
        assertThrows(InvalidEncryptedFile::class.java) { runBlocking { dav.restoreDevice(prefs, "wrong") } }
        assertEquals(5, server.requestCount)
    }

    @Test fun fullFilesCanMoveBetweenWebDavAndLocalStorageInBothDirections() = runBlocking {
        val file = LocalDocuments.newFile(prefs.appContext)
        try {
            prefs.sfApiKey = "synthetic-test-key"
            prefs.settingsThemeMode = "dark"
            EncryptedFileAction.SaveDevice.writeFile(prefs, file, passphrase, false, null) {}
            prefs.sfApiKey = ""
            prefs.settingsThemeMode = "light"
            reply(file.readBytes())
            assertTrue(dav.restoreDevice(prefs, passphrase))
            assertEquals("dark", prefs.settingsThemeMode)
            assertEquals("", prefs.sfApiKey)
            next()

            prefs.sfApiKey = "portable-test-key"
            repeat(3) { server.enqueue(MockResponse().setResponseCode(201)) }
            dav.uploadDevice(prefs, passphrase, true)
            next()
            file.writeBytes(next().body.readByteArray())
            next()
            prefs.sfApiKey = ""
            EncryptedFileAction.RestoreDevice.openFile(prefs, file, passphrase) {}
            assertEquals("portable-test-key", prefs.sfApiKey)
        } finally {
            file.delete()
        }
        Unit
    }

    @Test fun failedUploadOnlyDeletesItsOwnStagingObject() {
        server.enqueue(MockResponse().setResponseCode(405))
        server.enqueue(MockResponse().setResponseCode(507))
        server.enqueue(MockResponse().setResponseCode(204))
        assertThrows(IOException::class.java) { runBlocking { dav.uploadDevice(prefs, passphrase, false) } }
        next()
        val writing = next()
        val cleanup = next()
        assertEquals("DELETE", cleanup.method)
        assertEquals(writing.path, cleanup.path)
        assertFalse(cleanup.path!!.endsWith("/device-backup.enc"))
        assertEquals(3, server.requestCount)
    }

    @Test fun clipboardUploadContainsOnlyCiphertextAndCanBeOpenedWithTheFilePassword() = runBlocking {
        prefs.sfApiKey = "private-api-key"
        val clipboard = "Only this clipboard selection 📋"
        server.enqueue(MockResponse().setResponseCode(405))
        server.enqueue(MockResponse().setResponseCode(201))
        assertTrue(dav.uploadClipboard(clipboard, passphrase))
        val mkdir = next()
        assertEquals("MKCOL", mkdir.method)
        assertEquals(base, mkdir.path)
        val put = next()
        assertEquals("PUT", put.method)
        assertEquals(base + "clipboard.enc", put.path)
        assertEquals(Credentials.basic("user", "login-password", Charsets.UTF_8), put.getHeader("Authorization"))
        assertEquals("application/octet-stream", put.getHeader("Content-Type"))
        val bytes = put.body.readByteArray()
        for (value in listOf(clipboard, "private-api-key", passphrase, "login-password")) {
            assertFalse(bytes.toString(Charsets.UTF_8).contains(value))
        }
        assertFalse(put.headers.toMultimap().toString().contains(passphrase))
        reply(bytes)
        assertEquals(clipboard, dav.downloadClipboard(passphrase))
        assertEquals(base + "clipboard.enc", next().path)
    }

    @Test fun wrongPasswordAndUnencryptedClipboardFailWithoutAnotherRequest() = runBlocking {
        val source = "sample clipboard text".encodeToByteArray()
        reply(BackupEncryption.encryptClipboard(source, passphrase))
        assertThrows(InvalidEncryptedFile::class.java) { runBlocking { dav.downloadClipboard("incorrect") } }
        reply(source)
        assertThrows(InvalidEncryptedFile::class.java) { runBlocking { dav.downloadClipboard(passphrase) } }
        assertEquals(2, server.requestCount)
    }

    @Test fun missingObjectsAreReportedAtTheirOwnDestinations() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(404))
        server.enqueue(MockResponse().setResponseCode(404))
        assertFalse(dav.restoreDevice(prefs, passphrase))
        assertNull(dav.downloadClipboard(passphrase))
        assertEquals(base + "device-backup.enc", next().path)
        assertEquals(base + "clipboard.enc", next().path)
        assertEquals(2, server.requestCount)
    }

    @Test fun rejectsBlankPasswordsBeforeNetworkAndBoundsChunkedDownloads() {
        assertThrows(IllegalArgumentException::class.java) { runBlocking { dav.uploadClipboard("private", "  ") } }
        assertThrows(IllegalArgumentException::class.java) { runBlocking { dav.downloadClipboard("") } }
        assertEquals(0, server.requestCount)
        val oversized = "x".repeat(BackupEncryption.MAX_CLIPBOARD_FILE_BYTES + 1)
        server.enqueue(MockResponse().setChunkedBody(oversized, 8192))
        assertThrows(InvalidEncryptedFile::class.java) { runBlocking { dav.downloadClipboard(passphrase) } }
        assertEquals(1, server.requestCount)
    }
}
