package com.brycewg.asrkb.ui.settings.backup

import com.google.crypto.tink.subtle.AesGcmHkdfStreaming
import java.io.DataInputStream
import java.util.Base64
import java.util.zip.Deflater
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class WebDavEncryptionTest {
    @get:Rule val temp = TemporaryFolder()
    private val password = " 密码🔑 abc "
    private val text = "跨设备\nclipboard".encodeToByteArray()

    @Test fun opensIndependentGoogleTinkCiphertextWithUnicodePassword() {
        // Python hashlib derived the 32-byte key. A standalone Tink instance produced this ciphertext.
        val fixture = Base64.getDecoder().decode(
            "AAECAwQFBgcICQoLDA0ODyiJysLWA4nsSYfSEiblvpq2KOO9f+8mbW05ZQC7Mip8/IvDG8eJYfSz3805/aGc0/hIyU3VTUSVWDtiajpVQzBBJPQaywwEuDoHKA=="
        )
        assertArrayEquals(text, BackupEncryption.decryptClipboard(fixture, password))
        assertThrows(InvalidEncryptedFile::class.java) { BackupEncryption.decryptClipboard(fixture, password.trim()) }
    }

    @Test fun repeatedUploadsDifferAndAlteredClipboardFilesFailAuthentication() {
        val file = BackupEncryption.encryptClipboard(text, password)
        assertFalse(file.contentEquals(BackupEncryption.encryptClipboard(text, password)))
        assertArrayEquals(text, BackupEncryption.decryptClipboard(file, password))
        for (index in listOf(0, 15, 16, 37, file.lastIndex)) {
            val altered = file.copyOf()
            altered[index] = (altered[index].toInt() xor 1).toByte()
            assertThrows(InvalidEncryptedFile::class.java) { BackupEncryption.decryptClipboard(altered, password) }
        }
        assertThrows(InvalidEncryptedFile::class.java) { BackupEncryption.decryptClipboard(file.copyOf(20), password) }
    }

    @Test fun independentTinkReaderOpensStandardZipAcrossSegments() {
        val file = temp.newFile()
        val model = ByteArray(1024 * 1024 + 19) { (it % 251).toByte() }
        file.outputStream().use { raw ->
            BackupEncryption.writeArchive(raw, password) { zip ->
                zip.putNextEntry(ZipEntry("prompt.txt"))
                zip.write(text)
                zip.closeEntry()
                zip.setLevel(Deflater.NO_COMPRESSION)
                zip.putNextEntry(ZipEntry("model.bin"))
                zip.write(model)
                zip.closeEntry()
            }
        }

        DataInputStream(file.inputStream()).use { raw ->
            val salt = ByteArray(16).also(raw::readFully)
            val spec = PBEKeySpec(password.toCharArray(), salt, 600_000, 256)
            val derived = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
            val google = AesGcmHkdfStreaming(derived, "HmacSha256", 32, 1024 * 1024, 0)
            google.newDecryptingStream(raw, "BiBiKeyboard/WebDAV/device-backup/v1".encodeToByteArray()).use { plain ->
                ZipInputStream(plain).use { zip ->
                    assertEquals("prompt.txt", zip.nextEntry.name)
                    assertArrayEquals(text, zip.readBytes())
                    assertEquals("model.bin", zip.nextEntry.name)
                    assertArrayEquals(model, zip.readBytes())
                    assertNull(zip.nextEntry)
                }
            }
        }
    }

    @Test fun clipboardAndDeviceBackupsCannotBeSubstitutedForEachOther() {
        val file = temp.newFile()
        file.outputStream().use { raw -> BackupEncryption.writeArchive(raw, password) { zip ->
            zip.putNextEntry(ZipEntry("prompt.txt"))
            zip.write(text)
            zip.closeEntry()
        } }
        assertThrows(InvalidEncryptedFile::class.java) { BackupEncryption.decryptClipboard(file.readBytes(), password) }
        file.writeBytes(BackupEncryption.encryptClipboard(text, password))
        assertThrows(InvalidEncryptedFile::class.java) {
            BackupEncryption.readArchive(file, password, {}) { it.nextEntry }
        }
    }
}
