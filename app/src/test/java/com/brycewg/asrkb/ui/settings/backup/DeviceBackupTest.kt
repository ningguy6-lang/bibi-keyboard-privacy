package com.brycewg.asrkb.ui.settings.backup

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.brycewg.asrkb.asr.AsrVendor
import com.brycewg.asrkb.clipboard.ClipboardHistoryStore
import com.brycewg.asrkb.store.*
import java.util.zip.ZipEntry
import java.io.RandomAccessFile
import java.io.File
import javax.crypto.KeyGenerator
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class DeviceBackupTest {
    private lateinit var ctx: Context
    private lateinit var source: Prefs
    private val password = "fixture 密码"
    private val llm = Prefs.LlmProvider("chat", "Custom", "https://chat.example/v1", "chat-private", "m", 0.4f)
    private val speech = Prefs.OpenAiAsrProvider("asr", "Speech", "https://speech.example/asr", "speech-private", "s", usePrompt = true, prompt = "voice prompt")

    private fun newKeyPrefs(): Prefs {
        val key = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
        return Prefs(ctx) { key }
    }

    @Before fun setup() {
        ctx = ApplicationProvider.getApplicationContext()
        ctx.getSharedPreferences("asr_prefs", Context.MODE_PRIVATE).edit().clear().commit()
        source = newKeyPrefs()
        source.setOpenAiAsrProviders(listOf(speech))
        source.setLlmProviders(listOf(llm))
        source.sfApiKey = "standalone-private"
        source.mimoAsrApiKeysJson = """{"custom":"slot-private"}"""
        source.asrVendor = AsrVendor.OpenAI
        source.setPromptPresets(listOf(PromptPreset("user-tone", "通顺", "保留专有名词，只修正口误。")))
        source.customKeyboardLayoutsJson = """{"layout":{"keys":["mic","enter"]}}"""
        source.speechPresetsJson = """[{"id":"custom","name":"test","content":"自己的常用语"}]"""
        source.appearanceWebDavUrl = "https://original-dav.example/"
        source.appearanceWebDavUsername = "private-login"
    }

    @Test fun restoresPortableDataAndRewrapsKeysOnAnotherDevice() {
        val record = AsrHistoryStore.AsrHistoryRecord("record-1", 12, "识别结果", "原文", "openai", 2,
            source = "ime", aiProcessed = true, charCount = 4)
        val history = AsrHistoryStore(ctx)
        history.add(record)
        val clip = ClipboardHistoryStore(ctx, source)
        clip.addFromClipboard("pin me")
        clip.togglePin(clip.getAll().first().id)
        clip.addFromClipboard("regular")
        val entries = clip.getAll()
        val audio = AsrHistoryAudioStore(ctx)
        assertTrue(audio.save(record.id, byteArrayOf(8, 6, 1)))
        val model = File(ctx.getExternalFilesDir(null), "sensevoice/small-int8/test.onnx")
        model.parentFile!!.mkdirs()
        val bytes = ByteArray(1024 * 1024 + 135) { (it % 247).toByte() }
        model.writeBytes(bytes)
        val translation = File(ctx.noBackupFilesDir, "translation-models/fr-en-1.0-00000000000000000000")
        translation.mkdirs()
        File(translation, "foxlet.manifest.tsv").writeText("fixture manifest")
        val vocabulary = File(translation, "vocab.spm").apply { writeBytes(byteArrayOf(12, 7)) }
        val partial = File(translation.parentFile, ".partial/vocab.spm")
        partial.parentFile!!.mkdirs()
        partial.writeText("incomplete download")
        val file = File(ctx.cacheDir, "complete.enc")
        DeviceBackup(ctx, source).write(file, password, true)

        history.clearAll(); clip.clearAll(); audio.clearAll()
        model.writeBytes(byteArrayOf(9))
        vocabulary.delete()
        File(model.parentFile, "stale").writeText("stale")
        ctx.getSharedPreferences("asr_prefs", 0).edit().clear().commit()
        val dst = newKeyPrefs()
        dst.appearanceWebDavUrl = "https://target-dav.example/"
        DeviceBackup(ctx, dst).restore(file, password)

        assertEquals("standalone-private", dst.sfApiKey)
        assertEquals(llm, dst.getLlmProviders().single())
        assertEquals(speech, dst.getOpenAiAsrProviders().single())
        assertEquals("""{"custom":"slot-private"}""", dst.mimoAsrApiKeysJson)
        assertTrue(dst.speechPresetsJson.contains("自己的常用语"))
        assertEquals("user-tone", dst.activePromptId)
        assertEquals("保留专有名词，只修正口误。", dst.getPromptPresets().first { it.id == "user-tone" }.content)
        assertTrue(dst.customKeyboardLayoutsJson.contains("mic"))
        assertEquals(AsrVendor.OpenAI, dst.asrVendor)
        assertEquals("https://target-dav.example/", dst.appearanceWebDavUrl)
        val raw = ctx.getSharedPreferences("asr_prefs",0).all
        assertFalse(raw.toString().contains("standalone-private"))
        assertFalse(raw.toString().contains("chat-private"))
        assertEquals(listOf(record), history.listAll())
        assertEquals(entries, clip.getAll())
        assertArrayEquals(byteArrayOf(8, 6, 1), audio.readAudio(record.id))
        assertArrayEquals(bytes, model.readBytes())
        assertEquals("fixture manifest", File(translation, "foxlet.manifest.tsv").readText())
        assertArrayEquals(byteArrayOf(12, 7), vocabulary.readBytes())
        assertFalse(partial.exists())
        assertFalse(File(model.parentFile, "stale").exists())
    }

    @Test fun excludedKeysNeverEnterPlainArchiveAndCannotFollowChangedEndpoints() {
        source.setLlmProviders(listOf(llm.copy(endpoint="https://user:in-url@chat.example/v1?api_key=in-query",
            reasoningParamsOnJson="""{"headers":{"Authorization":"nested-secret"},"temperature":1}""")))
        val exported = source.transferSettings().export(false).toString()
        for (s in listOf("in-url","in-query","nested-secret","speech-private","chat-private",
                "standalone-private","slot-private","private-login","original-dav")) assertFalse(s, exported.contains(s))
        assertTrue(exported.contains("voice prompt"))
        val storage = ctx.getSharedPreferences("asr_prefs", 0)
        storage.edit().clear().commit()
        val dst = newKeyPrefs()
        dst.setOpenAiAsrProviders(listOf(speech.copy(endpoint="https://elsewhere.example",apiKey="never-rebind")))
        dst.setLlmProviders(listOf(llm.copy(apiKey="matching-key")))
        val prepared = dst.transferSettings().prepare(exported)
        assertFalse(prepared.toString().contains("matching-key"))
        dst.transferSettings().applyPrepared(prepared)
        assertEquals("",dst.oaAsrApiKey)
        assertEquals("matching-key",dst.getLlmProviders().single().apiKey)
        assertEquals("",dst.sfApiKey)
    }

    @Test fun aFreshDeviceRestoresProfilesAndPromptsFromAKeylessFile() {
        val archive = File(ctx.cacheDir, "keyless.enc")
        DeviceBackup(ctx, source).write(archive, password, false)
        ctx.getSharedPreferences("asr_prefs", Context.MODE_PRIVATE).edit().clear().commit()
        val destination = newKeyPrefs()
        DeviceBackup(ctx, destination).restore(archive, password)

        assertEquals(llm.copy(apiKey = ""), destination.getLlmProviders().single())
        assertEquals(speech.copy(apiKey = ""), destination.getOpenAiAsrProviders().single())
        assertEquals("", destination.sfApiKey)
        assertFalse(destination.mimoAsrApiKeysJson.contains("slot-private"))
        assertEquals("user-tone", destination.activePromptId)
    }

    @Test fun anInterruptedRestoreResumesAfterOneDirectoryWasAlreadyInstalled() {
        val staged = File(ctx.noBackupFilesDir, "device-restore-v1").apply { mkdirs() }
        val base = ctx.getExternalFilesDir(null)!!
        val models = File(base, ".bibi-device-restore-v1")
        File(staged, "location").writeText("external")
        val settings = source.transferSettings()
        File(staged, "settings").writeText(settings.prepare(settings.export(true).toString()).toString())
        for (name in listOf("history", "clips")) {
            File(staged, name).createNewFile()
        }
        File(staged, "new/asr_history_audio").mkdirs()
        File(staged, "new/debug").mkdirs()
        fun model(root: File, path: String, text: String) {
            val file = File(root, path)
            file.parentFile!!.mkdirs()
            file.writeText(text)
        }
        model(models, "previous/sensevoice/old.onnx", "old")
        model(base, "sensevoice/model.onnx", "already installed")
        model(models, "new/parakeet/model.onnx", "waiting")
        model(base, "parakeet/old.onnx", "old")
        source.sfApiKey = "changed since snapshot"
        File(staged, "ready").createNewFile()

        DeviceBackup.recover(ctx)
        DeviceBackup.recover(ctx)

        assertEquals("already installed", File(base, "sensevoice/model.onnx").readText())
        assertEquals("waiting", File(base, "parakeet/model.onnx").readText())
        assertFalse(File(base, "parakeet/old.onnx").exists())
        assertEquals("standalone-private", source.sfApiKey)
        assertFalse(staged.exists())
        assertFalse(models.exists())
    }

    @Test fun aDamagedFinalSegmentDiscardsAlreadyStagedFiles() {
        val model = File(ctx.getExternalFilesDir(null), "sensevoice/small-int8/model.onnx")
        model.parentFile!!.mkdirs()
        model.writeBytes(ByteArray(2 * 1024 * 1024 + 164) { (it % 239).toByte() })
        val archive = File(ctx.cacheDir, "damaged-tail.enc")
        val backup = DeviceBackup(ctx, source)
        backup.write(archive, password, true)
        assertTrue(archive.length() > 2 * 1024 * 1024)
        model.writeText("keep this model")
        source.sfApiKey = "keep this key"
        RandomAccessFile(archive, "rw").use {
            it.seek(it.length() - 1)
            val last = it.readUnsignedByte()
            it.seek(it.length() - 1)
            it.write(last xor 1)
        }
        assertThrows(InvalidEncryptedFile::class.java) { backup.restore(archive, password) }
        assertEquals("keep this model", model.readText())
        assertEquals("keep this key", source.sfApiKey)
        assertFalse(File(ctx.noBackupFilesDir, "device-restore-v1").exists())
    }

    @Test fun wrongPasswordCorruptionAndUnsafeArchiveLeaveLocalDataInPlace() {
        val f=File(ctx.cacheDir,"invalid.enc")
        val transfer=DeviceBackup(ctx, source)
        transfer.write(f,password,false)
        val model=File(ctx.getExternalFilesDir(null),"qwen3_asr/keep.model")
        model.parentFile!!.mkdirs()
        model.writeText("existing")
        assertThrows(InvalidEncryptedFile::class.java){transfer.restore(f,"wrong")}
        val changed=f.readBytes().apply { this[lastIndex]=(last().toInt() xor 1).toByte() }
        f.writeBytes(changed)
        assertThrows(InvalidEncryptedFile::class.java){transfer.restore(f,password)}
        f.outputStream().use { stream ->
            BackupEncryption.writeArchive(stream, password) { zip ->
                zip.putNextEntry(ZipEntry("settings.json"))
                zip.write(source.transferSettings().export(false).toString().encodeToByteArray())
                zip.closeEntry()
                for (name in listOf("history.jsonl", "clipboard.jsonl", "models/qwen3_asr/../outside")) {
                    zip.putNextEntry(ZipEntry(name))
                    zip.closeEntry()
                }
            }
        }
        assertThrows(IllegalArgumentException::class.java){transfer.restore(f,password)}
        assertEquals("existing",model.readText())
        assertEquals("standalone-private",source.sfApiKey)
        assertFalse(File(ctx.noBackupFilesDir,"device-restore-v1").exists())
    }
}
