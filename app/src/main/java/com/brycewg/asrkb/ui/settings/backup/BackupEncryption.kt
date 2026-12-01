package com.brycewg.asrkb.ui.settings.backup

import com.google.crypto.tink.InsecureSecretKeyAccess
import com.google.crypto.tink.KeysetHandle
import com.google.crypto.tink.StreamingAead
import com.google.crypto.tink.streamingaead.AesGcmHkdfStreamingKey
import com.google.crypto.tink.streamingaead.PredefinedStreamingAeadParameters
import com.google.crypto.tink.streamingaead.StreamingAeadConfig2026
import com.google.crypto.tink.util.SecretBytes
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.File
import java.io.FilterInputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.security.GeneralSecurityException
import java.security.SecureRandom
import java.util.zip.ZipException
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec

internal class InvalidEncryptedFile : IOException()

internal enum class ArchivePurpose(context: String) {
    Device("BiBiKeyboard/WebDAV/device-backup/v1"),
    Export("BiBiKeyboard/file-export/v1");

    val associatedData = context.encodeToByteArray()
}

internal object BackupEncryption {
    const val BUFFER_BYTES = 128 * 1024
    const val MAX_ARCHIVE_BYTES = 1L shl 51 // Tink's per-file bound for the 1 MiB template.
    const val MAX_CLIPBOARD_BYTES = 64 * 1024
    const val MAX_CLIPBOARD_FILE_BYTES = MAX_CLIPBOARD_BYTES + 1024 // Room for the salt and Tink framing.
    private const val SALT_BYTES = 16
    private const val PASSWORD_ITERATIONS = 600_000
    private val template = PredefinedStreamingAeadParameters.AES256_GCM_HKDF_1MB
    private val random = SecureRandom()
    private val clipboardContext = "BiBiKeyboard/WebDAV/clipboard/v1".encodeToByteArray()

    // Each file contains the public password salt followed by an unmodified Tink ciphertext.
    private fun primitive(password: String, salt: ByteArray): StreamingAead {
        require(password.isNotBlank())
        val chars = password.toCharArray()
        val spec = try {
            PBEKeySpec(chars, salt, PASSWORD_ITERATIONS, template.keySizeBytes * 8)
        } finally {
            chars.fill('\u0000')
        }
        val derived = try {
            SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
        } finally {
            spec.clearPassword()
        }
        val key = try {
            AesGcmHkdfStreamingKey.create(template, SecretBytes.copyFrom(derived, InsecureSecretKeyAccess.get()))
        } finally {
            derived.fill(0)
        }
        return KeysetHandle.newBuilder()
            .addEntry(KeysetHandle.importKey(key).withFixedId(1).makePrimary())
            .build()
            .getPrimitive(StreamingAeadConfig2026.get(), StreamingAead::class.java)
    }

    private fun encrypt(target: OutputStream, password: String, context: ByteArray, write: (OutputStream) -> Unit) {
        val salt = ByteArray(SALT_BYTES).also(random::nextBytes)
        val cipher = primitive(password, salt)
        target.write(salt)
        cipher.newEncryptingStream(target, context).use(write)
    }

    private inline fun <T> readCiphertext(read: () -> T): T = try {
        read()
    } catch (_: IOException) {
        throw InvalidEncryptedFile()
    } catch (_: GeneralSecurityException) {
        throw InvalidEncryptedFile()
    }

    private fun decrypt(source: InputStream, password: String, context: ByteArray): InputStream {
        val salt = ByteArray(SALT_BYTES)
        readCiphertext { DataInputStream(source).readFully(salt) }
        val cipher = primitive(password, salt)
        val decrypted = readCiphertext { cipher.newDecryptingStream(source, context) }
        // Only input/authentication errors map to "unreadable file". Disk errors while staging remain distinct.
        return object : FilterInputStream(decrypted) {
            override fun read(): Int = readCiphertext { super.read() }
            override fun read(bytes: ByteArray, offset: Int, length: Int): Int =
                readCiphertext { super.read(bytes, offset, length) }
        }
    }

    fun encryptClipboard(text: ByteArray, password: String): ByteArray {
        require(text.size in 1..MAX_CLIPBOARD_BYTES)
        val output = ByteArrayOutputStream(text.size + 128)
        encrypt(output, password, clipboardContext) { it.write(text) }
        return output.toByteArray()
    }

    fun decryptClipboard(file: ByteArray, password: String): ByteArray {
        if (file.size !in SALT_BYTES + 1..MAX_CLIPBOARD_FILE_BYTES) throw InvalidEncryptedFile()
        val text = decrypt(file.inputStream(), password, clipboardContext).use { it.readBytes() }
        if (text.size !in 1..MAX_CLIPBOARD_BYTES) {
            text.fill(0)
            throw InvalidEncryptedFile()
        }
        return text
    }

    fun writeArchive(
        output: OutputStream, password: String, purpose: ArchivePurpose = ArchivePurpose.Device,
        write: (ZipOutputStream) -> Unit
    ) =
        encrypt(output, password, purpose.associatedData) { encrypted ->
            ZipOutputStream(encrypted.buffered(BUFFER_BYTES)).use(write)
        }

    /** The caller stages data privately and commits only after the stream reaches authenticated EOF. */
    fun <T> readArchive(
        file: File, password: String, checkActive: () -> Unit, purpose: ArchivePurpose = ArchivePurpose.Device,
        read: (ZipInputStream) -> T
    ): T {
        if (file.length() !in (SALT_BYTES + 1L)..MAX_ARCHIVE_BYTES) throw InvalidEncryptedFile()
        return file.inputStream().use { raw ->
            decrypt(raw, password, purpose.associatedData).use { plaintext ->
                ZipInputStream(plaintext.buffered(BUFFER_BYTES)).use { zip ->
                    val result = try { read(zip) } catch (_: ZipException) { throw InvalidEncryptedFile() }
                    // ZipInputStream stops at the central directory. Authenticate the tail before committing.
                    val tail = ByteArray(BUFFER_BYTES)
                    try {
                        while (plaintext.read(tail) != -1) checkActive()
                    } finally {
                        tail.fill(0)
                    }
                    result
                }
            }
        }
    }
}
