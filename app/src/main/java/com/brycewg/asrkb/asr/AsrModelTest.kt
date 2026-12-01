package com.brycewg.asrkb.asr

import android.content.Context
import com.brycewg.asrkb.R
import com.brycewg.asrkb.store.DashScopePrefsCompat
import com.brycewg.asrkb.store.Prefs
import java.io.IOException
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.Call
import okhttp3.Dispatcher
import okhttp3.EventListener
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Response

private const val TEST_TIMEOUT_MS = 75_000L
private const val SAMPLE_RATE = 16_000
private const val PCM_BYTES_PER_MS = SAMPLE_RATE * 2 / 1000
private const val FRAME_BYTES = 100 * PCM_BYTES_PER_MS

internal data class AsrModelTestResult(
    val preview: String? = null,
    val failure: String? = null,
    val totalMs: Long? = null,
    val readyMs: Long? = null,
    val responseHeadersMs: Long? = null,
    val firstPartialMs: Long? = null,
    val requestMs: Long? = null,
    val afterAudioMs: Long? = null
)

/** Submit only the bundled, offline-synthesized Mandarin digits 一、二、三 to the selected engine. */
internal suspend fun testAsrModel(
    context: Context,
    prefs: Prefs,
    vendor: AsrVendor
): AsrModelTestResult = withContext(Dispatchers.IO) {
    val local = isLocalAsrVendor(vendor)
    val config = if (local) prefs else prefs.forOnlineModelTest(vendor)
    if (!isAsrVendorConfigured(context, config, vendor) || !config.hasValidSampleEndpoint(vendor)) {
        val reason = if (local) R.string.model_test_local_missing else R.string.model_test_config
        return@withContext AsrModelTestResult(failure = context.getString(reason))
    }
    val pcm = context.resources.openRawResource(R.raw.model_test_digits).use { it.readBytes() }
    val mode = AsrEngineInvocationMode.RecordingTest
    val source = AsrEngineConstructionSource.App
    val preferences = config.asrEngineModePreferencesSnapshot()
    val factory = AsrPushPcmEngineFactory()
    val plan = factory.resolvePlan(vendor, mode, preferences, source)
    val sample = ModelTestSample(context)
    try {
        withTimeoutOrNull(TEST_TIMEOUT_MS) {
            val fileKey = plan.wrappedFileRecognizerKey
            if (fileKey != null) {
                sample.recognizeFile(config, fileKey, pcm)
            } else {
                sample.recognizeStream(pcm) {
                    factory.create(context, this, config, sample, vendor, mode, preferences, source)
                }
            }
        } ?: sample.result(failure = context.getString(R.string.model_test_timeout))
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        sample.result(failure = modelTestFailure(context, e.message))
    }
}

private fun Prefs.hasValidSampleEndpoint(vendor: AsrVendor): Boolean {
    val endpoint = when (vendor) {
        AsrVendor.OpenAI -> oaAsrEndpoint
        AsrVendor.OpenRouter -> openRouterAsrEndpoint
        AsrVendor.Gemini -> if (geminiAsrMode == GeminiAsrMode.Transcribe) gemTranscribeEndpoint else gemEndpoint
        AsrVendor.MiMo -> getEffectiveMimoAsrEndpoint()
        AsrVendor.StepAudio -> getEffectiveStepAudioAsrEndpoint()
        AsrVendor.DashScope -> dashCustomEndpoint.takeIf { dashRegion == DashScopePrefsCompat.DASH_REGION_CUSTOM }
        else -> null
    }
    return endpoint == null || endpoint.toHttpUrlOrNull() != null
}

private class ModelTestSample(private val context: Context) : EventListener(), StreamingAsrEngine.Listener {
    private val started = System.nanoTime()
    private val terminal = CompletableDeferred<AsrModelTestResult>()
    private val firstPartial = AtomicLong(-1)
    private val endOfAudio = AtomicLong(-1)
    private val readyAt = AtomicLong(-1)
    private val requestStart = AtomicLong(-1)
    private val headersAt = AtomicLong(-1)

    private fun elapsedMs() = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started)

    fun result(preview: String? = null, failure: String? = null): AsrModelTestResult {
        val total = elapsedMs()
        return AsrModelTestResult(
            preview = preview, failure = failure, totalMs = total,
            readyMs = readyAt.get().takeIf { it >= 0 },
            responseHeadersMs = headersAt.get().takeIf { it >= 0 },
            firstPartialMs = firstPartial.get().takeIf { it >= 0 },
            requestMs = requestStart.get().takeIf { it >= 0 }?.let { total - it },
            afterAudioMs = endOfAudio.get().takeIf { it >= 0 }?.let { total - it }
        )
    }

    override fun callStart(call: Call) {
        requestStart.compareAndSet(-1, elapsedMs())
    }

    override fun responseHeadersEnd(call: Call, response: Response) {
        headersAt.compareAndSet(-1, elapsedMs() - requestStart.get())
    }

    override fun onPartial(text: String) {
        if (text.isNotBlank()) firstPartial.compareAndSet(-1, elapsedMs())
    }

    override fun onError(message: String) = onError(message, null)

    override fun onError(message: String, httpCode: Int?) {
        terminal.complete(result(failure = modelTestFailure(context, message, httpCode)))
    }

    override fun onFinal(text: String) {
        val preview = text.trim().take(120)
        val outcome = if (preview.isEmpty()) {
            result(failure = context.getString(R.string.model_test_empty))
        } else {
            result(preview = preview)
        }
        terminal.complete(outcome)
    }

    suspend fun recognizeFile(prefs: Prefs, key: AsrFileRecognizerKey, pcm: ByteArray): AsrModelTestResult = coroutineScope {
        val session = coroutineContext
        // Each test owns its active calls. Canceling it must leave concurrent dictation alone.
        val client = if (key.family == AsrFileRecognizerFamily.LocalFile) null else AsrHttpClientProvider.newBuilder()
            .dispatcher(Dispatcher())
            .retryOnConnectionFailure(false)
            .callTimeout(TEST_TIMEOUT_MS, TimeUnit.MILLISECONDS)
            .eventListener(this@ModelTestSample)
            .addInterceptor { chain ->
                if (!session.isActive) throw IOException("Test canceled")
                chain.proceed(chain.request())
            }
            .build()
        val worker = launch {
            val request = AsrFileRecognizerRequest(context, this, prefs, this@ModelTestSample, httpClient = client)
            RealAsrFileRecognizerConstructorTable.create(key, request).recognizeFromPcm(pcm)
            if (!terminal.isCompleted) onFinal("")
        }
        try {
            terminal.await()
        } finally {
            worker.cancel()
            client?.dispatcher?.cancelAll()
        }
    }

    suspend fun recognizeStream(
        pcm: ByteArray,
        create: CoroutineScope.() -> StreamingAsrEngine
    ): AsrModelTestResult = coroutineScope {
        val engine = create()
        val consumer = engine as ExternalPcmConsumer
        try {
            engine.start()
            if (consumer is NetworkPcmSession) {
                while (!consumer.readyForAudio && !terminal.isCompleted) delay(20)
                if (consumer.readyForAudio) readyAt.set(elapsedMs())
            } else if (!terminal.isCompleted && !consumer.awaitReady()) {
                onError("timeout")
            }
            // Pace frames like a microphone recording, so VAD and first-text times are meaningful.
            var offset = 0
            while (offset < pcm.size && !terminal.isCompleted) {
                val end = minOf(offset + FRAME_BYTES, pcm.size)
                delay((end - offset).toLong() / PCM_BYTES_PER_MS)
                if (terminal.isCompleted) break
                consumer.appendPcm(pcm.copyOfRange(offset, end), SAMPLE_RATE, 1)
                offset = end
            }
            if (!terminal.isCompleted) {
                endOfAudio.set(elapsedMs())
                engine.stop()
            }
            terminal.await()
        } finally {
            when (engine) {
                is NetworkPcmSession -> engine.abortSession()
                is CancelableAsrEngine -> engine.cancel()
                else -> engine.stop()
            }
            coroutineContext.cancelChildren()
        }
    }
}
