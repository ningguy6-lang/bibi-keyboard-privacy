package com.brycewg.asrkb.ui.settings.asr

import android.content.Context
import java.io.File
import java.security.MessageDigest
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import okhttp3.HttpUrl

/** Release asset sizes and SHA-256 digests are pinned before any ZIP entries are read. */
internal object ModelArchiveCatalog {
    private const val RELEASE_PREFIX = "https://github.com/BryceWG/BiBi-Keyboard/releases/download/models/"

    data class Archive(val size: Long, val sha256: String)

    private val assets = mapOf(
        "sherpa-onnx-fire-red-asr2-ctc-zh_en-int8-2026-02-25.zip" to Archive(
            520017472L,
            "03575edd69c116f0e0fbdf114988248e7bf0d104f256312a7b3948f9c4ed3706"
        ),
        "sherpa-onnx-funasr-mlt-nano-int8-2026-03-21.zip" to Archive(
            757411929L,
            "2e162c110b3fbf74cd68c015b5fe7e094b1161a43bc90ae1ded34792e42eff41"
        ),
        "sherpa-onnx-funasr-nano-int8-2025-12-30.zip" to Archive(
            724794595L,
            "dd26081286b0f39b65c9daafe5166e4d2080e57bba07b99c01e0040a25edd8a0"
        ),
        "sherpa-onnx-nemo-parakeet-tdt-0.6b-v2-int8.zip" to Archive(
            473097123L,
            "6987f2dddedcdb3be56ebc967b75f95765237a1d3dfdd987062a3c5f22b8eb47"
        ),
        "sherpa-onnx-nemo-parakeet-tdt-0.6b-v3-int8.zip" to Archive(
            478125555L,
            "0c71fb7cc436610117361e5e34c7a6eb7294eb01c6e8713351e8c72c6f4a527f"
        ),
        "sherpa-onnx-nemo-transducer-punct-giga-am-v3-russian-2025-12-16.zip" to Archive(
            165941253L,
            "2f580ccb67b265d2b1b76b334ca3a5117ad8f854a5751cab62b79bfa5fb956ed"
        ),
        "sherpa-onnx-punct-ct-transformer-zh-en-vocab272727-2024-04-12-int8.zip" to Archive(
            62029226L,
            "3b5e433908e8a9837ceb6a86d3f8d2454d4ea149531d2c92c90a2b92a87f427d"
        ),
        "sherpa-onnx-qwen3-asr-0.6B-int8-2026-03-25.zip" to Archive(
            844771183L,
            "2700d6d4054a89b71c71345c06e3591e79a8b73dabddcdda8467146617542997"
        ),
        "sherpa-onnx-qwen3-asr-1.7B-int8-2026-08-04.zip" to Archive(
            2065065691L,
            "785d5fbed4c1aeb4d68b9ba6fc43564f4887aef21acb7b5482e23d37dbb3af1a"
        ),
        "sherpa-onnx-sense-voice-zh-en-ja-ko-yue-2024-07-17.zip" to Archive(
            867665971L,
            "477827461defcea4902eeed25f28675276c3c3abb99f89e9017992081191f5ec"
        ),
        "sherpa-onnx-sense-voice-zh-en-ja-ko-yue-int8-2024-07-17.zip" to Archive(
            160309491L,
            "1076e5a7db512f5c40c3103da4e6c9a14bd04be535c65a603fddccafc8e48cdc"
        ),
        "sherpa-onnx-streaming-x-asr-480ms-zh-en.zip" to Archive(
            554376422L,
            "56b5be59a57aa7893b98040690c87238f026cb1c9cd58db98547be9ecd43ee87"
        )
    )

    val maximumArchiveBytes: Long get() = assets.values.maxOf { it.size }

    fun forOfficialUrl(url: String): Archive? = if (url.startsWith(RELEASE_PREFIX)) {
        assets[url.removePrefix(RELEASE_PREFIX)]
    } else {
        null
    }

    fun isAllowedDownloadUrl(url: HttpUrl): Boolean = url.isHttps && url.port == 443 &&
        url.username.isEmpty() && url.password.isEmpty() &&
        (forOfficialUrl(url.toString()) != null || url.host in setOf(
            "release-assets.githubusercontent.com",
            "objects.githubusercontent.com",
            "github-releases.githubusercontent.com"
        ))

    fun recoverInterruptedInstall(context: Context) {
        val roots = listOfNotNull(context.getExternalFilesDir(null), context.filesDir).distinct()
        val modelFolders = listOf("sensevoice", "funasr_nano", "qwen3_asr", "parakeet", "giga_am", "firered_asr", "x_asr")
        for (root in roots) {
            val previousFolders = listOf(File(root, ".punctuation.previous")) + modelFolders.flatMap { folder ->
                File(root, folder).listFiles { file ->
                    file.isDirectory && file.name.startsWith(".") && file.name.endsWith(".previous")
                }.orEmpty().toList()
            }
            for (previous in previousFolders) {
                val target = File(previous.parentFile, previous.name.removePrefix(".").removeSuffix(".previous"))
                if (!target.exists() && previous.isDirectory) previous.renameTo(target)
            }
        }
    }

    suspend fun check(file: File, expected: Archive? = null): Boolean {
        val archive = expected ?: assets.values.singleOrNull { it.size == file.length() } ?: return false
        if (file.length() != archive.size) return false
        val context = currentCoroutineContext()
        val digest = MessageDigest.getInstance("SHA-256")
        val buffer = ByteArray(64 * 1024)
        file.inputStream().use { input ->
            while (true) {
                context.ensureActive()
                val count = input.read(buffer)
                if (count < 0) break
                digest.update(buffer, 0, count)
            }
        }
        return digest.digest().joinToString("") { byte -> "%02x".format(byte.toInt() and 0xff) } == archive.sha256
    }
}
