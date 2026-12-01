package com.brycewg.asrkb.ui.settings.backup

import java.util.zip.ZipEntry
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class EncryptedExportTest {
    @get:Rule val folder = TemporaryFolder()
    private val password = " 跨设备 password 🔑 "
    private val bytes = "sensitive fixture for an export".encodeToByteArray()

    @Test fun eachExportOpensOnlyAsItsOwnTypeWithItsExactPassword() {
        val file = folder.newFile()
        for (kind in EncryptedExport.entries) {
            file.outputStream().use { output -> kind.write(output, password) { it.write(bytes) } }
            assertFalse(file.readText().contains(bytes.decodeToString()))
            assertArrayEquals(bytes, kind.read(file, password))
            val other = EncryptedExport.entries.first { it != kind }
            assertThrows(InvalidEncryptedFile::class.java) { other.read(file, password) }
        }
        val kind = EncryptedExport.Diagnostics
        file.outputStream().use { output -> kind.write(output, password) { it.write(bytes) } }
        assertThrows(InvalidEncryptedFile::class.java) { kind.read(file, password.trim()) }
        assertThrows(InvalidEncryptedFile::class.java) { BackupEncryption.readArchive(file, password, {}) { it.nextEntry } }

        val original = file.readBytes()
        file.writeBytes(original.copyOf(original.size - 1))
        assertThrows(InvalidEncryptedFile::class.java) { kind.read(file, password) }
        original[original.lastIndex] = (original.last().toInt() xor 1).toByte()
        file.writeBytes(original)
        assertThrows(InvalidEncryptedFile::class.java) { kind.read(file, password) }
    }

    @Test fun rejectsOversizedContentExtraMembersAndUnencryptedInput() {
        val kind = EncryptedExport.Appearance
        val file = folder.newFile()
        val oversized = ByteArray(kind.maxBytes + 1)
        assertThrows(IllegalArgumentException::class.java) {
            file.outputStream().use { output -> kind.write(output, password) { it.write(oversized) } }
        }
        fun makeArchive(vararg entries: Pair<String, ByteArray>) {
            file.outputStream().use { output ->
                BackupEncryption.writeArchive(output, password, ArchivePurpose.Export) { zip ->
                    for ((name, data) in entries) {
                        zip.putNextEntry(ZipEntry(name))
                        zip.write(data)
                        zip.closeEntry()
                    }
                }
            }
        }
        makeArchive(kind.member to oversized)
        assertThrows(InvalidEncryptedFile::class.java) { kind.read(file, password) }
        makeArchive(kind.member to bytes, "another-entry.json" to bytes)
        assertThrows(InvalidEncryptedFile::class.java) { kind.read(file, password) }
        file.writeBytes(bytes)
        assertThrows(InvalidEncryptedFile::class.java) { kind.read(file, password) }
    }
}
