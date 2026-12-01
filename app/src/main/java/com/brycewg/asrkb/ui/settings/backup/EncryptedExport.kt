package com.brycewg.asrkb.ui.settings.backup

import com.brycewg.asrkb.store.PrefsBackup
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.util.zip.ZipEntry

/** Each export contains exactly one known, size-limited ZIP member inside a Tink stream. */
internal enum class EncryptedExport(val member: String, val maxBytes: Int) {
    Appearance("appearance.json", PrefsBackup.MAX_BYTES),
    KeyboardLayout("keyboard-layout.json", 1024 * 1024),
    Diagnostics("diagnostics.jsonl", 4 * 1024 * 1024);

    // Room for incompressible DEFLATE data, the ZIP directory, salt and Tink framing.
    val maxFileBytes: Long get() = maxBytes + 64L * 1024

    fun write(output: OutputStream, password: String, writeContent: (OutputStream) -> Unit) {
        BackupEncryption.writeArchive(output, password, ArchivePurpose.Export) { zip ->
            zip.putNextEntry(ZipEntry(member))
            var count = 0L
            val entry = object : OutputStream() {
                override fun write(value: Int) {
                    require(++count <= maxBytes)
                    zip.write(value)
                }
                override fun write(bytes: ByteArray, offset: Int, length: Int) {
                    count += length
                    require(count <= maxBytes)
                    zip.write(bytes, offset, length)
                }
            }
            writeContent(entry)
            require(count > 0)
            zip.closeEntry()
        }
    }

    fun read(file: File, password: String, checkActive: () -> Unit = {}): ByteArray {
        if (file.length() > maxFileBytes) throw InvalidEncryptedFile()
        return BackupEncryption.readArchive(file, password, checkActive, ArchivePurpose.Export) { zip ->
            val entry = zip.nextEntry ?: throw InvalidEncryptedFile()
            if (entry.name != member || entry.size > maxBytes) throw InvalidEncryptedFile()
            val contents = ByteArrayOutputStream()
            copyBounded(zip, contents, maxBytes.toLong(), checkActive)
            if (contents.size() == 0 || zip.nextEntry != null) throw InvalidEncryptedFile()
            contents.toByteArray()
        }
    }
}

internal fun copyBounded(input: InputStream, output: OutputStream, maxBytes: Long, checkActive: () -> Unit) {
    val buffer = ByteArray(BackupEncryption.BUFFER_BYTES)
    var remaining = maxBytes
    try {
        while (true) {
            checkActive()
            val size = input.read(buffer)
            if (size < 0) return
            if (size > remaining) throw InvalidEncryptedFile()
            output.write(buffer, 0, size)
            remaining -= size
        }
    } finally {
        buffer.fill(0)
    }
}
