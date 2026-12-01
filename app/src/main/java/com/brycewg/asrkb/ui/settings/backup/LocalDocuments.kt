package com.brycewg.asrkb.ui.settings.backup

import android.content.ContentResolver
import android.content.Context
import android.net.Uri
import android.os.ParcelFileDescriptor
import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit

/** Only ciphertext is staged for Android's document picker, including across activity recreation. */
internal object LocalDocuments {
    const val MIME = "application/octet-stream"
    private const val DIRECTORY = "encrypted-documents"

    fun newFile(context: Context): File {
        val dir = File(context.cacheDir, DIRECTORY)
        check(dir.isDirectory || dir.mkdirs())
        return File.createTempFile("export-", ".enc", dir)
    }

    fun stagedFile(context: Context, name: String): File {
        require(File(name).name == name && name.startsWith("export-") && name.endsWith(".enc"))
        return File(File(context.cacheDir, DIRECTORY), name)
    }

    fun clearAbandoned(context: Context) {
        val cutoff = System.currentTimeMillis() - TimeUnit.DAYS.toMillis(1)
        File(context.cacheDir, DIRECTORY).listFiles()?.forEach { if (it.lastModified() < cutoff) it.delete() }
    }

    fun publish(context: Context, file: File, uri: Uri, checkActive: () -> Unit) {
        require(uri.scheme == ContentResolver.SCHEME_CONTENT)
        file.inputStream().use { input ->
            checkActive()
            val target = context.contentResolver.openFileDescriptor(uri, "wt") ?: throw IOException()
            ParcelFileDescriptor.AutoCloseOutputStream(target).use { output ->
                try {
                    copyBounded(input, output, file.length(), checkActive)
                    output.flush()
                } catch (error: Exception) {
                    // A provider with reliable descriptors can discard a partial write.
                    try { target.closeWithError("Incomplete encrypted file") } catch (_: IOException) { }
                    throw error
                }
            }
        }
    }

    fun <T> open(
        context: Context, uri: Uri, maxBytes: Long, checkActive: () -> Unit, read: (File) -> T
    ): T {
        require(uri.scheme == ContentResolver.SCHEME_CONTENT)
        val file = newFile(context)
        try {
            val source = context.contentResolver.openInputStream(uri) ?: throw IOException()
            source.use { input ->
                val limit = minOf(maxBytes, file.parentFile!!.usableSpace)
                file.outputStream().use { copyBounded(input, it, limit, checkActive) }
            }
            checkActive()
            return read(file)
        } finally {
            file.delete()
        }
    }
}
