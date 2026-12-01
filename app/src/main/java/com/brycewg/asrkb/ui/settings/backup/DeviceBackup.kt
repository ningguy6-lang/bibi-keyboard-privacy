package com.brycewg.asrkb.ui.settings.backup

import android.content.Context
import com.brycewg.asrkb.asr.AsrLocalVendorLifecycles
import com.brycewg.asrkb.asr.SherpaPunctuationManager
import com.brycewg.asrkb.asr.invalidateRestoredModelHashes
import com.brycewg.asrkb.clipboard.ClipboardHistoryStore
import com.brycewg.asrkb.clipboard.EntryType
import com.brycewg.asrkb.store.AsrHistoryAudioStore
import com.brycewg.asrkb.store.AsrHistoryStore
import com.brycewg.asrkb.store.Prefs
import com.brycewg.asrkb.store.debug.DebugLogManager
import com.brycewg.asrkb.translation.TRANSLATION_MODEL_DIRECTORY
import com.brycewg.asrkb.translation.withTranslationFiles
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import java.nio.file.FileVisitResult
import java.nio.file.SimpleFileVisitor
import java.nio.file.StandardCopyOption
import java.nio.file.attribute.BasicFileAttributes
import java.util.zip.Deflater
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream
import okio.buffer
import okio.source
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import org.json.JSONObject

/** Standard ZIP entries streamed directly into Tink. The two databases are exported as UTF-8 JSON lines. */
internal class DeviceBackup(private val context: Context, private val prefs: Prefs) {
    companion object {
        internal val modelLock = Any()
        private val transferLock = Any()
        private val modelFolders = setOf("sensevoice", "funasr_nano", "qwen3_asr", "parakeet", "giga_am",
            "firered_asr", "x_asr", "punctuation", "sherpa-onnx-punct-ct-transformer-zh-en-vocab272727-2024-04-12-int8")
        private const val WORK = "device-restore-v1"
        private const val MODEL_WORK = ".bibi-device-restore-v1"
        private const val AUDIO = "asr_history_audio"
        private const val LOG = "diagnostics.jsonl"
        private const val MAX_ROW = 8 * 1024 * 1024
        private const val MAX_SETTINGS = 32 * 1024 * 1024
        private val idPattern = Regex("[A-Za-z0-9_-]{1,128}")
        private val json = Json { encodeDefaults = true }

        fun recover(context: Context) {
            val root = File(context.noBackupFilesDir, WORK)
            if (root.exists()) synchronized(transferLock) {
                DeviceBackup(context, Prefs(context)).recoverPending()
            }
        }
    }

    private val privateDir = context.noBackupFilesDir.canonicalFile
    private val work = File(privateDir, WORK)
    private val history by lazy { AsrHistoryStore(context) }
    private val clips by lazy { ClipboardHistoryStore(context, prefs) }
    private val settings by lazy { prefs.transferSettings() }

    fun write(file: File, password: String, includeKeys: Boolean, checkActive: () -> Unit = {}) = synchronized(transferLock) {
        recoverPending()
        val base = (context.getExternalFilesDir(null) ?: context.filesDir).canonicalFile
        file.outputStream().buffered(BackupEncryption.BUFFER_BYTES).use { raw ->
            BackupEncryption.writeArchive(raw, password) { zip ->
                zip.putNextEntry(ZipEntry("settings.json"))
                val settingsBytes = settings.export(includeKeys).toString().encodeToByteArray()
                try {
                    require(settingsBytes.size in 1..MAX_SETTINGS)
                    zip.write(settingsBytes)
                } finally {
                    settingsBytes.fill(0)
                }
                zip.closeEntry()
                val buffer = ByteArray(BackupEncryption.BUFFER_BYTES)
                fun add(name: String, src: File) {
                    checkActive()
                    require(src.isFile && src.canonicalFile == src.absoluteFile)
                    val length = src.length()
                    val modified = src.lastModified()
                    zip.putNextEntry(ZipEntry(name))
                    src.inputStream().use { input ->
                        copyExactly(input, zip, length, buffer, checkActive)
                        check(input.read() == -1 && src.lastModified() == modified) { "File changed during backup" }
                    }
                    zip.closeEntry()
                }
                synchronized(AsrHistoryAudioStore.fileLock) {
                    val audioIds = mutableListOf<String>()
                    zip.putNextEntry(ZipEntry("history.jsonl"))
                    history.visitForTransfer { row ->
                        checkActive()
                        require(idPattern.matches(row.id))
                        audioIds.add(row.id)
                        zip.writeRow(json.encodeToString(row))
                    }
                    zip.closeEntry()
                    zip.putNextEntry(ZipEntry("clipboard.jsonl"))
                    clips.visitForTransfer { row ->
                        checkActive()
                        zip.writeRow(json.encodeToString(portableClip(row)))
                    }
                    zip.closeEntry()
                    // Large audio and model files are streamed once, with no deflate compression work.
                    zip.setLevel(Deflater.NO_COMPRESSION)
                    val folder = File(privateDir, AUDIO)
                    for (id in audioIds) File(folder, "$id.pcm").takeIf(File::isFile)?.let { add("audio/${it.name}", it) }
                }
                synchronized(DebugLogManager) {
                    DebugLogManager.migrateLegacyLogs(context)
                    File(privateDir, "debug/$LOG").takeIf(File::isFile)?.let { add("debug/$LOG", it) }
                }
                fun addFolder(folder: File, prefix: String) {
                    require(folder.canonicalFile == folder && folder.isDirectory)
                    folder.walkTopDown()
                        .onEnter { !it.name.startsWith('.') && it.canonicalFile == it.absoluteFile }
                        .onFail { _, error -> throw error }
                        .filter { !it.name.startsWith('.') && it.isFile }.forEach { src ->
                            val name = prefix + "/" + src.relativeTo(folder).invariantSeparatorsPath
                            validatePath(name)
                            add(name, src)
                        }
                }
                synchronized(modelLock) {
                    for (name in modelFolders) {
                        val folder = File(base, name)
                        if (folder.exists()) addFolder(folder, "models/$name")
                    }
                }
                runBlocking {
                    withTranslationFiles(restoring = false) {
                        val root = File(privateDir, TRANSLATION_MODEL_DIRECTORY)
                        if (root.exists()) {
                            require(root.canonicalFile == root && root.isDirectory)
                            for (pack in checkNotNull(root.listFiles())) {
                                if (pack.isDirectory && !pack.name.startsWith('.')) addFolder(pack, "translation/${pack.name}")
                            }
                        }
                    }
                }
                buffer.fill(0)
            }
        }
        require(file.length() <= BackupEncryption.MAX_ARCHIVE_BYTES)
    }

    fun restore(file: File, password: String, checkActive: () -> Unit = {}) = synchronized(transferLock) {
        recoverPending()
        val external = context.getExternalFilesDir(null)
        val base = (external ?: context.filesDir).canonicalFile
        val modelWork = File(base, MODEL_WORK)
        check(work.mkdir())
        try {
            File(work, "location").writeText(if (external != null) "external" else "internal")
            check(modelWork.mkdir())
            val models = File(modelWork, "new")
            for (name in modelFolders) mkdir(File(models, name))
            val audio = File(work, "new/$AUDIO").also(::mkdir)
            val logs = File(work, "new/debug").also(::mkdir)
            val translation = File(work, "new/$TRANSLATION_MODEL_DIRECTORY").also(::mkdir)
            checkActive()
            BackupEncryption.readArchive(file, password, checkActive) { zip ->
                zip.requireEntry("settings.json")
                val settingsSource = zip.source().buffer()
                if (settingsSource.request(MAX_SETTINGS + 1L)) throw InvalidEncryptedFile()
                val bytes = settingsSource.readByteArray()
                val prepared = try {
                    settings.prepare(bytes.decodeToString(throwOnInvalidSequence = true))
                } finally {
                    bytes.fill(0)
                }
                File(work, "settings").writeText(prepared.toString())
                zip.requireEntry("history.jsonl")
                val ids = HashSet<String>()
                stageRows(zip, File(work, "history"), 2000) { raw ->
                    checkActive()
                    val row = json.decodeFromString<AsrHistoryStore.AsrHistoryRecord>(raw)
                    require(idPattern.matches(row.id) && ids.add(row.id))
                }
                zip.requireEntry("clipboard.jsonl")
                val clipIds = HashSet<String>()
                var pinned = 0
                stageRows(zip, File(work, "clips"), 400) { raw ->
                    checkActive()
                    val row = json.decodeFromString<ClipboardHistoryStore.Entry>(raw)
                    require(portableClip(row) == row && clipIds.add(row.id))
                    if (row.pinned) pinned++
                }
                require(pinned <= 200 && clipIds.size - pinned <= 200)
                val buffer = ByteArray(BackupEncryption.BUFFER_BYTES)
                // The writer uses compression level zero for all following entries, so their combined
                // plaintext size can never exceed the ciphertext size, even for entries with unknown ZIP sizes.
                var remainingBytes = file.length()
                while (true) {
                    checkActive()
                    val entry = zip.nextEntry ?: break
                    val name = entry.name
                    validatePath(name)
                    val target = when {
                        name.startsWith("models/") -> {
                            val path = name.removePrefix("models/")
                            require('/' in path && path.substringBefore('/') in modelFolders)
                            File(models, path)
                        }
                        name.startsWith("audio/") -> {
                            val leaf = name.removePrefix("audio/")
                            require(leaf.endsWith(".pcm") && leaf.dropLast(4) in ids)
                            File(audio, leaf)
                        }
                        name == "debug/$LOG" -> File(logs, LOG)
                        name.startsWith("translation/") -> {
                            val path = name.removePrefix("translation/")
                            require('/' in path)
                            File(translation, path)
                        }
                        else -> throw InvalidEncryptedFile()
                    }
                    require(target.absoluteFile == target.canonicalFile)
                    if (entry.size > remainingBytes) throw InvalidEncryptedFile()
                    mkdir(checkNotNull(target.parentFile))
                    require(target.createNewFile())
                    target.outputStream().use { output ->
                        while (true) {
                            checkActive()
                            val count = zip.read(buffer)
                            if (count < 0) break
                            remainingBytes -= count
                            if (remainingBytes < 0) throw InvalidEncryptedFile()
                            output.write(buffer, 0, count)
                        }
                    }
                    zip.closeEntry()
                }
                buffer.fill(0)
            }
            checkActive()
            // After this point every input has been authenticated, validated and staged. Recovery replays
            // the same sealed settings, database transactions and same-filesystem directory swaps.
            File(work, "ready").outputStream().use { it.fd.sync() }
            finish(base)
        } finally {
            if (!File(work, "ready").exists()) cleanup(modelWork)
        }
    }

    private fun recoverPending() {
        if (!work.exists()) return
        val external = File(work, "location").takeIf(File::exists)?.readText() == "external"
        val base = (if (external) checkNotNull(context.getExternalFilesDir(null)) else context.filesDir).canonicalFile
        if (File(work, "ready").exists()) finish(base)
        else cleanup(File(base, MODEL_WORK))
    }

    private fun finish(base: File) {
        val modelWork = File(base, MODEL_WORK)
        synchronized(modelLock) {
            if (modelFolders.any { File(base, it).isDirectory }) {
                AsrLocalVendorLifecycles.all().filter { it.isPrepared() }.forEach { it.unload() }
                SherpaPunctuationManager.getInstance().apply {
                    unloadOffline()
                    unloadOnline()
                }
            }
            invalidateRestoredModelHashes(context)
            for (name in modelFolders) swap(modelWork, base, name)
        }
        runBlocking {
            withTranslationFiles(restoring = true) { swap(work, privateDir, TRANSLATION_MODEL_DIRECTORY) }
        }
        synchronized(AsrHistoryAudioStore.fileLock) {
            AsrHistoryAudioStore.prepareForRestoredAudio()
            swap(work, privateDir, AUDIO)
            history.replaceForTransfer { put ->
                readRows(File(work, "history")) { put(json.decodeFromString(it)) }
            }
        }
        clips.replaceForTransfer { put -> readRows(File(work, "clips")) { put(json.decodeFromString(it)) } }
        synchronized(DebugLogManager) {
            DebugLogManager.migrateLegacyLogs(context)
            swap(work, privateDir, "debug")
        }
        settings.applyPrepared(JSONObject(File(work, "settings").readText()))
        check(File(work, "ready").renameTo(File(work, "done")))
        cleanup(modelWork)
    }

    private fun cleanup(modelWork: File) {
        removeTree(modelWork.toPath())
        removeTree(work.toPath())
    }

    private fun removeTree(root: Path) {
        if (!Files.exists(root, LinkOption.NOFOLLOW_LINKS)) return
        // Backed-up folders can contain user-installed model files. Never follow links when removing them.
        Files.walkFileTree(root, object : SimpleFileVisitor<Path>() {
            override fun visitFile(file: Path, attrs: BasicFileAttributes): FileVisitResult {
                Files.delete(file)
                return FileVisitResult.CONTINUE
            }
            override fun postVisitDirectory(dir: Path, error: IOException?): FileVisitResult {
                if (error != null) throw error
                Files.delete(dir)
                return FileVisitResult.CONTINUE
            }
        })
    }

    private fun swap(staging: File, base: File, name: String) {
        require(staging.canonicalFile == staging)
        val staged = File(staging, "new/$name")
        if (!staged.exists()) return // a previous attempt already installed this directory
        require(staged.canonicalFile == staged && staged.isDirectory)
        val target = File(base, name)
        val previous = File(staging, "previous/$name")
        mkdir(checkNotNull(previous.parentFile))
        if (target.exists()) Files.move(target.toPath(), previous.toPath(), StandardCopyOption.ATOMIC_MOVE)
        Files.move(staged.toPath(), target.toPath(), StandardCopyOption.ATOMIC_MOVE)
    }

    private fun mkdir(file: File) { check(file.isDirectory || file.mkdirs()) }

    private fun validatePath(path: String) {
        require(path.length <= 4096 && '\\' !in path && path.none { it.code < 32 })
        val parts = path.split('/')
        require(parts.size <= 32 && parts.all { it.isNotEmpty() && it.length <= 255 && !it.startsWith('.') })
    }

    private fun portableClip(row: ClipboardHistoryStore.Entry): ClipboardHistoryStore.Entry {
        require(row.type == EntryType.TEXT && idPattern.matches(row.id))
        return ClipboardHistoryStore.Entry(id = row.id, text = row.text, ts = row.ts, pinned = row.pinned)
    }

    private fun ZipInputStream.requireEntry(name: String) {
        if (nextEntry?.name != name) throw InvalidEncryptedFile()
    }

    private fun ZipOutputStream.writeRow(value: String) {
        val bytes = value.encodeToByteArray()
        require(bytes.size in 1..MAX_ROW)
        write(bytes)
        write(10)
    }

    private fun stageRows(input: ZipInputStream, file: File, limit: Int, validate: (String) -> Unit) {
        val lines = input.source().buffer()
        file.outputStream().buffered().use { out ->
            var count = 0
            while (!lines.exhausted()) {
                if (++count > limit) throw InvalidEncryptedFile()
                val newline = lines.indexOf(10, 0, MAX_ROW + 1L)
                if (newline <= 0) throw InvalidEncryptedFile()
                val bytes = lines.readByteArray(newline)
                lines.skip(1)
                validate(bytes.decodeToString(throwOnInvalidSequence = true))
                out.write(bytes)
                out.write(10)
            }
        }
    }

    private fun readRows(file: File, visit: (String) -> Unit) =
        file.bufferedReader(Charsets.UTF_8).useLines { rows -> rows.forEach(visit) }

    private fun copyExactly(input: InputStream, output: OutputStream, size: Long, buffer: ByteArray, checkActive: () -> Unit) {
        var remaining = size
        while (remaining > 0) {
            checkActive()
            val count = input.read(buffer, 0, minOf(remaining, buffer.size.toLong()).toInt())
            if (count <= 0) throw InvalidEncryptedFile()
            output.write(buffer, 0, count)
            remaining -= count
        }
    }
}
