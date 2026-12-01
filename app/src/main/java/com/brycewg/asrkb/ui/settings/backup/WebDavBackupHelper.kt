// Modified for the independent BiBi Keyboard Privacy edition.
package com.brycewg.asrkb.ui.settings.backup

import android.content.Context
import com.brycewg.asrkb.store.Prefs
import java.io.IOException
import java.io.File
import java.util.UUID
import java.nio.charset.CharacterCodingException
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.Credentials
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.RequestBody.Companion.asRequestBody
import okhttp3.RequestBody.Companion.toRequestBody

internal class WebDavBackupHelper private constructor(
    private val directory: HttpUrl,
    private val authorization: String?,
    private val calls: Call.Factory
) {
    suspend fun uploadDevice(prefs: Prefs, passphrase: String, includeKeys: Boolean) = withContext(Dispatchers.IO) {
        require(passphrase.isNotBlank())
        val job = currentCoroutineContext()
        val file = newSpool(prefs.appContext)
        try {
            DeviceBackup(prefs.appContext, prefs).write(file, passphrase, includeKeys) { job.ensureActive() }
            val mkcol = request(directory).method("MKCOL", ByteArray(0).toRequestBody()).build()
            exchange(mkcol) { if (!it.isSuccessful && it.code != 405) throw IOException("WebDAV directory unavailable") }
            val temporary = fileUrl(".upload-${UUID.randomUUID()}.enc")
            var published = false
            try {
                exchange(request(temporary).put(file.asRequestBody(BINARY)).build(), large = true) { requireSuccess(it) }
                val publish = request(temporary).header("Destination", fileUrl(DEVICE_FILE).toString())
                    .header("Overwrite", "T").method("MOVE", null).build()
                exchange(publish) { requireSuccess(it) }
                published = true
            } finally {
                if (!published) withContext(NonCancellable) {
                    runCatching { calls.newCall(request(temporary).delete().build()).execute().close() }
                }
            }
        } finally { file.delete() }
    }

    /** Returns false when the device archive is missing (HTTP 404). */
    suspend fun restoreDevice(prefs: Prefs, passphrase: String): Boolean = withContext(Dispatchers.IO) {
        require(passphrase.isNotBlank())
        val file = newSpool(prefs.appContext)
        try {
            val job = currentCoroutineContext()
            val found = exchange(request(fileUrl(DEVICE_FILE)).build(), large = true) { response ->
                if (response.code == 404) return@exchange false
                requireSuccess(response)
                val max = minOf(BackupEncryption.MAX_ARCHIVE_BYTES, file.parentFile!!.usableSpace)
                if (response.body.contentLength() > max) throw IOException("Insufficient space for backup")
                response.body.byteStream().use { input ->
                    file.outputStream().use { output ->
                        val buffer = ByteArray(BackupEncryption.BUFFER_BYTES)
                        var total = 0L
                        while (true) {
                            job.ensureActive()
                            val n = input.read(buffer)
                            if (n < 0) break
                            total += n
                            if (total > max) throw IOException("Backup exceeds available space")
                            output.write(buffer, 0, n)
                        }
                    }
                }
                true
            }
            if (found) DeviceBackup(prefs.appContext, prefs).restore(file, passphrase) { job.ensureActive() }
            found
        } finally { file.delete() }
    }

    private fun requireSuccess(response: Response) {
        if (!response.isSuccessful) throw IOException("WebDAV HTTP ${response.code}")
    }

    private suspend fun <T> exchange(req: Request, large: Boolean = false, handle: (Response) -> T): T = coroutineScope {
        val call = calls.newCall(req)
        if (large) call.timeout().clearTimeout()
        ensureActive()
        val cancellation = launch(Dispatchers.Unconfined, start = CoroutineStart.UNDISPATCHED) {
            try { awaitCancellation() } finally { call.cancel() }
        }
        try { call.execute().use(handle) } finally { cancellation.cancel() }
    }

    suspend fun uploadClipboard(text: String, passphrase: String): Boolean = withContext(Dispatchers.IO) {
        require(passphrase.isNotBlank())
        if (text.isEmpty() || text.length > BackupEncryption.MAX_CLIPBOARD_BYTES) return@withContext false
        val plaintext = text.encodeToByteArray()
        val file = try {
            if (plaintext.size > BackupEncryption.MAX_CLIPBOARD_BYTES) return@withContext false
            BackupEncryption.encryptClipboard(plaintext, passphrase)
        } finally {
            plaintext.fill(0)
        }
        val create = request(directory).method("MKCOL", ByteArray(0).toRequestBody()).build()
        val ready = exchange(create) { it.isSuccessful || it.code == 405 }
        if (!ready) return@withContext false
        exchange(request(fileUrl(CLIPBOARD_FILE)).put(file.toRequestBody(BINARY)).build()) { it.isSuccessful }
    }

    val clipboardDestination: String
        get() = fileUrl(CLIPBOARD_FILE).toString()

    val deviceDestination: String
        get() = fileUrl(DEVICE_FILE).toString()

    suspend fun downloadClipboard(passphrase: String): String? = withContext(Dispatchers.IO) {
        require(passphrase.isNotBlank())
        val file = exchange(request(fileUrl(CLIPBOARD_FILE)).build()) { response ->
            if (response.code == 404) return@exchange null
            requireSuccess(response)
            val source = response.body.source()
            val limit = BackupEncryption.MAX_CLIPBOARD_FILE_BYTES.toLong()
            if (response.body.contentLength() > limit || source.request(limit + 1)) throw InvalidEncryptedFile()
            source.readByteArray()
        } ?: return@withContext null
        currentCoroutineContext().ensureActive()
        decodeText(BackupEncryption.decryptClipboard(file, passphrase))
    }

    private fun decodeText(plaintext: ByteArray): String = try {
        if (plaintext.isEmpty()) throw InvalidEncryptedFile()
        plaintext.decodeToString(throwOnInvalidSequence = true)
    } catch (_: CharacterCodingException) {
        throw InvalidEncryptedFile()
    } finally {
        plaintext.fill(0)
    }

    private fun fileUrl(name: String): HttpUrl = directory.newBuilder().addPathSegment(name).build()

    private fun request(url: HttpUrl): Request.Builder = Request.Builder().url(url).apply {
        authorization?.let { header("Authorization", it) }
    }

    companion object {
        private const val CLIPBOARD_FILE = "clipboard.enc"
        private const val DEVICE_FILE = "device-backup.enc"
        private const val SPOOL_DIR = "webdav-transfer"

        private fun newSpool(context: Context): File {
            val dir = File(context.cacheDir, SPOOL_DIR)
            check(dir.isDirectory || dir.mkdir())
            return File.createTempFile("dav-", ".enc", dir)
        }

        fun clearInterruptedTransfers(context: Context) {
            File(context.cacheDir, SPOOL_DIR).listFiles()?.forEach { file ->
                if (file.name.startsWith("dav-") && file.extension == "enc" && file.isFile) file.delete()
            }
        }

        private val BINARY = "application/octet-stream".toMediaType()
        private val http by lazy {
            OkHttpClient.Builder()
                .followRedirects(false)
                .retryOnConnectionFailure(false)
                .callTimeout(30, TimeUnit.SECONDS)
                .build()
        }

        fun fromInput(rawUrl: String, username: String, password: String, calls: Call.Factory = http): WebDavBackupHelper? {
            val baseUrl = rawUrl.trim().toHttpUrlOrNull() ?: return null
            if (!baseUrl.isHttps || baseUrl.username.isNotEmpty() || baseUrl.password.isNotEmpty() ||
                baseUrl.query != null || baseUrl.fragment != null
            ) {
                return null
            }
            val directory = baseUrl.newBuilder()
                .encodedPath(baseUrl.encodedPath.trimEnd('/') + "/BiBiKeyboard/")
                .build()
            val authorization = username.trim().takeIf { it.isNotEmpty() }?.let {
                Credentials.basic(it, password, Charsets.UTF_8)
            }
            return WebDavBackupHelper(directory, authorization, calls)
        }
    }
}
