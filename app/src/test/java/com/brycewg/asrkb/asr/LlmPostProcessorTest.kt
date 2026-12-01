// Modified for the independent BiBi Keyboard Privacy edition.
package com.brycewg.asrkb.asr

import android.content.Context
import android.text.Selection
import android.view.View
import android.view.inputmethod.BaseInputConnection
import androidx.test.core.app.ApplicationProvider
import com.brycewg.asrkb.R
import com.brycewg.asrkb.ime.AsrCommitRecorder
import com.brycewg.asrkb.ime.AsrSessionManager
import com.brycewg.asrkb.ime.DictationTextSession
import com.brycewg.asrkb.ime.DictationUseCase
import com.brycewg.asrkb.ime.InputConnectionHelper
import com.brycewg.asrkb.ime.KeyboardState
import com.brycewg.asrkb.ime.PostprocessPipeline
import com.brycewg.asrkb.ime.ProcessingTimeoutController
import com.brycewg.asrkb.ime.RecordingPolishPolicy
import com.brycewg.asrkb.store.credentialTestPrefs
import com.brycewg.asrkb.store.Prefs
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import mockwebserver3.MockResponse as ModernMockResponse
import mockwebserver3.MockResponseBody
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okio.BufferedSink
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class LlmPostProcessorTest {
    private lateinit var context: Context
    private lateinit var server: MockWebServer
    private lateinit var client: OkHttpClient
    private lateinit var prefs: Prefs
    private lateinit var processor: LlmPostProcessor

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        context.getSharedPreferences("asr_prefs", Context.MODE_PRIVATE).edit().clear().commit()
        server = MockWebServer()
        server.start()
        client = OkHttpClient.Builder()
            .retryOnConnectionFailure(false)
            .build()
        prefs = credentialTestPrefs(context).apply {
            llmVendor = LlmVendor.CUSTOM
            activeLlmId = ""
            llmEndpoint = server.url("/v1").toString().trimEnd('/')
            llmApiKey = "test-key"
            llmModel = "test-model"
        }
        processor = LlmPostProcessor(client)
    }

    @After
    fun tearDown() {
        processor.cancelActiveRequest()
        client.dispatcher.executorService.shutdownNow()
        client.connectionPool.evictAll()
        server.shutdown()
        context.getSharedPreferences("asr_prefs", Context.MODE_PRIVATE).edit().clear().commit()
    }

    @Test
    fun uncachedModelSendsOneRequestContainingTheCurrentTranscript() = runBlocking {
        server.enqueue(sseResponse(sseEvent("Polished sample") + doneEvent()))

        val result = processor.processWithStatus("Dictated sample", prefs)

        assertTrue(result.ok)
        assertEquals(1, server.requestCount)
        val body = checkNotNull(server.takeRequest(1, TimeUnit.SECONDS)).body.readUtf8()
        assertTrue(body.contains("Dictated sample"))
    }

    @Test
    fun keyboardPolishAndExplicitPresetSendOnlyTheTranscriptAndChosenPrompt() = runBlocking {
        prefs.postprocSkipUnderChars = 0
        prefs.postprocTypewriterEnabled = false
        val manager = AsrSessionManager(context, this, prefs)
        val input = InputConnectionHelper()
        val session = DictationTextSession(input)
        val tag = "FieldPrivacyTest"
        val timeout = ProcessingTimeoutController(this, prefs, tag, currentStateProvider = { KeyboardState.Idle },
            opSeqProvider = { 1L }, audioMsProvider = { 0L }, backupEngineProvider = { null },
            pendingRetryOwnerProvider = { null }, onTimeout = {})
        val dictation = DictationUseCase(
            context, prefs, manager, input, session, timeout, PostprocessPipeline(context, this, prefs, processor, tag),
            AsrCommitRecorder(context, prefs, manager, tag), uiListenerProvider = { null }, getCurrentEditorInfo = { null },
            isCancelled = { false }, consumeAutoEnterOnce = { false }, updateSessionContext = {},
            transitionToState = {}, updateAiProcessingPrompt = { _, _ -> }, transitionToIdle = {},
            transitionToIdleWithTiming = {}, scheduleProcessingTimeout = {}, onPostprocessUndoAvailable = {}, onContinueSession = {}
        )
        val before = "private-prefix-71 "
        val selected = "private-selection-52"
        val after = " private-suffix-84"
        val transcript = "Spoken words only"
        val explicit = RecordingPolishPolicy.UsePrompt("My preset", "Fix the punctuation")
        for (policy in listOf(RecordingPolishPolicy.FollowSettings, explicit)) {
            prefs.postProcessEnabled = policy == RecordingPolishPolicy.FollowSettings
            val editor = BaseInputConnection(View(context), true)
            val field = requireNotNull(editor.editable)
            field.append(before + selected + after)
            // Exercise both a caret among old text and a selection that typing will replace.
            val end = before.length + if (policy == explicit) selected.length else 0
            Selection.setSelection(field, before.length, end)
            session.begin(1, editor, before.length, end)
            server.enqueue(sseResponse(sseEvent("Polished") + doneEvent()))
            dictation.handleFinal(editor, transcript, KeyboardState.Listening(), 1, polishPolicy = policy)

            val request = checkNotNull(server.takeRequest(1, TimeUnit.SECONDS))
            val body = request.body.readUtf8()
            val messages = JSONObject(body).getJSONArray("messages")
            assertEquals(2, messages.length())
            assertEquals("system", messages.getJSONObject(0).getString("role"))
            assertEquals(if (policy == explicit) explicit.content else prefs.activePromptContent,
                messages.getJSONObject(0).getString("content"))
            assertEquals("user", messages.getJSONObject(1).getString("role"))
            assertEquals(context.getString(R.string.llm_prompt_user_input_prefix) + transcript,
                messages.getJSONObject(1).getString("content"))
            for (marker in listOf(before.trim(), selected, after.trim())) assertFalse(body.contains(marker))
            assertEquals(before + "Polished" + (if (policy == explicit) "" else selected) + after, field.toString())
        }
        val silentEditor = BaseInputConnection(View(context), true)
        val original = before + selected + after
        val field = requireNotNull(silentEditor.editable).apply { append(original) }
        Selection.setSelection(field, before.length, before.length + selected.length)
        session.begin(2, silentEditor, before.length, before.length + selected.length)
        dictation.handleFinal(silentEditor, "", KeyboardState.Listening(), 2, polishPolicy = explicit)
        assertEquals(original, field.toString())
        assertEquals(2, server.requestCount)
    }

    @Test
    fun delayedHeaders_areNotCountedAsConnectionSetup() = runBlocking {
        rememberRequestMode(Prefs.LlmRequestMode.STREAMING)
        server.enqueue(
            sseResponse(sseEvent("hi") + doneEvent())
                .setHeadersDelay(180, TimeUnit.MILLISECONDS)
        )

        val result = processor.testConnectivity(prefs)

        assertTrue(result.ok)
        assertFalse(result.connectionReused)
        assertTrue(
            "header delay should exceed connection setup: $result",
            result.responseHeadersMs - result.connectionMs >= 100L
        )
    }

    @Test
    fun completedSse_reusesPooledConnectionOnNextRequest() = runBlocking {
        rememberRequestMode(Prefs.LlmRequestMode.STREAMING)
        server.enqueue(sseResponse(sseEvent("first") + doneEvent()))
        server.enqueue(sseResponse(sseEvent("second") + doneEvent()))

        val first = processor.testConnectivity(prefs)
        awaitIdleConnection()
        val second = processor.testConnectivity(prefs)

        assertTrue(first.ok)
        assertFalse(first.connectionReused)
        assertTrue(second.ok)
        assertTrue(second.connectionReused)
    }

    @Test
    fun sseTiming_usesHeadersFirstVisibleAndProtocolCompletion() = runBlocking {
        rememberRequestMode(Prefs.LlmRequestMode.STREAMING)
        val firstEvent = sseEvent("hello")
        server.enqueue(
            sseResponse(firstEvent + sseEvent(" world") + doneEvent())
                .setBodyDelay(100, TimeUnit.MILLISECONDS)
                .throttleBody(firstEvent.toByteArray().size.toLong(), 120, TimeUnit.MILLISECONDS)
        )

        val result = processor.testConnectivity(prefs)

        assertTrue(result.ok)
        assertEquals(LlmPostProcessor.LlmResponseMode.SSE, result.responseMode)
        assertTrue("first visible timing was ${result.firstVisibleMs}ms", result.firstVisibleMs >= 70L)
        assertTrue("output timing was ${result.outputMs}ms", result.outputMs >= 80L)
        assertEquals(0L, result.responseBodyMs)
    }

    @Test
    fun doneEvent_returnsBeforeSlowTrailingBodyIsDrained() = runBlocking {
        val protocolBody = sseEvent("hi") + doneEvent()
        val trailingBody = "x".repeat(4_096)
        val protocolWritten = CountDownLatch(1)
        val releaseTrailingBody = CountDownLatch(1)
        val slowServer = mockwebserver3.MockWebServer()
        slowServer.start()
        try {
            slowServer.enqueue(
                ModernMockResponse.Builder()
                    .setHeader("Content-Type", "text/event-stream")
                    .body(object : MockResponseBody {
                        override val contentLength: Long =
                            (protocolBody + trailingBody).toByteArray().size.toLong()

                        override fun writeTo(sink: BufferedSink) {
                            sink.writeUtf8(protocolBody)
                            sink.flush()
                            protocolWritten.countDown()
                            check(releaseTrailingBody.await(10, TimeUnit.SECONDS))
                            sink.writeUtf8(trailingBody)
                        }
                    })
                    .build()
            )
            prefs.llmEndpoint = slowServer.url("/v1").toString().trimEnd('/')
            rememberRequestMode(Prefs.LlmRequestMode.STREAMING)

            val resultDeferred = async(Dispatchers.IO) { processor.testConnectivity(prefs) }
            val didWriteProtocol = withContext(Dispatchers.IO) {
                protocolWritten.await(5, TimeUnit.SECONDS)
            }
            assertTrue("server did not write the protocol body", didWriteProtocol)
            val result = withTimeout(5_000L) { resultDeferred.await() }

            assertTrue(result.ok)
            assertEquals(1L, releaseTrailingBody.count)
        } finally {
            releaseTrailingBody.countDown()
            slowServer.close()
        }
    }

    @Test
    fun nonSseResponse_usesBodyTimingWithoutSseSegments() = runBlocking {
        rememberRequestMode(Prefs.LlmRequestMode.NON_STREAMING)
        server.enqueue(
            jsonResponse("hi")
                .setBodyDelay(120, TimeUnit.MILLISECONDS)
        )

        val result = processor.testConnectivity(prefs)

        assertTrue(result.ok)
        assertEquals(LlmPostProcessor.LlmResponseMode.NON_SSE, result.responseMode)
        assertTrue("body timing was ${result.responseBodyMs}ms", result.responseBodyMs >= 80L)
        assertEquals(0L, result.firstVisibleMs)
        assertEquals(0L, result.outputMs)
    }

    @Test
    fun streamingFailureAndNonStreamingSuccess_accumulateLogicalTotal() = runBlocking {
        rememberRequestMode(Prefs.LlmRequestMode.STREAMING)
        server.enqueue(
            MockResponse()
                .setResponseCode(400)
                .setHeadersDelay(100, TimeUnit.MILLISECONDS)
                .setBody("stream unsupported")
        )
        server.enqueue(
            jsonResponse("fallback")
                .setBodyDelay(100, TimeUnit.MILLISECONDS)
        )

        val result = processor.testConnectivity(prefs)

        assertTrue(result.ok)
        assertTrue(result.fallbackUsed)
        assertEquals(LlmPostProcessor.LlmResponseMode.NON_SSE, result.responseMode)
        assertTrue(result.connectionReused)
        assertTrue(
            "first attempt missing from total: $result",
            result.totalMs - result.responseBodyMs >= 80L
        )
        val streamingRequest = server.takeRequest(1, TimeUnit.SECONDS)
        val fallbackRequest = server.takeRequest(1, TimeUnit.SECONDS)
        assertNotNull(streamingRequest)
        assertNotNull(fallbackRequest)
        assertTrue(JSONObject(streamingRequest!!.body.readUtf8()).getBoolean("stream"))
        assertFalse(JSONObject(fallbackRequest!!.body.readUtf8()).getBoolean("stream"))
    }

    @Test
    fun streamingAndFallbackFailure_reportElapsedTimeWithoutSuccessMode() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(400).setHeadersDelay(100, TimeUnit.MILLISECONDS).setBody("stream unsupported"))
        server.enqueue(MockResponse().setResponseCode(500).setBody("server failed"))

        val result = processor.testConnectivity(prefs)

        assertFalse(result.ok)
        assertEquals(500, result.httpCode)
        assertEquals(null, result.responseMode)
        assertTrue(result.totalMs >= 80L)
    }

    @Test
    fun modelTestUsesOnlyFixedTextAndDoesNotRetryMissingModel() = runBlocking {
        val profile = checkNotNull(prefs.getActiveLlmProvider()).copy(
            useCustomReasoningParams = true,
            reasoningParamsOffJson = """{"private_note":"personal text"}""",
            reasoningParamsOnJson = """{"private_note":"personal text"}"""
        )
        prefs.setLlmProviders(listOf(profile))
        server.enqueue(MockResponse().setResponseCode(404).setBody("model_not_found"))
        val result = processor.testConnectivity(prefs)
        assertEquals(404, result.httpCode)
        val body = JSONObject(checkNotNull(server.takeRequest(1, TimeUnit.SECONDS)).body.readUtf8())
        assertFalse(body.has("private_note"))
        val messages = body.getJSONArray("messages")
        assertEquals(1, messages.length())
        assertEquals("Reply with the word Ready.", messages.getJSONObject(0).getString("content"))
        assertEquals(1, server.requestCount)
    }

    @Test
    fun cancellation_closesImmediatelyWithoutDrainWait() = runBlocking {
        val firstEvent = sseEvent("partial")
        server.enqueue(
            sseResponse(firstEvent + "x".repeat(4_096))
                .setBodyDelay(5, TimeUnit.SECONDS)
        )
        val resultDeferred = async(Dispatchers.IO) { processor.testConnectivity(prefs) }
        val request = withContext(Dispatchers.IO) {
            server.takeRequest(2, TimeUnit.SECONDS)
        }
        assertNotNull(request)
        delay(80L)

        val cancelStartedAt = System.nanoTime()
        processor.cancelActiveRequest()
        val result = withTimeout(1_000L) { resultDeferred.await() }
        val elapsedMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - cancelStartedAt)

        assertFalse(result.ok)
        assertTrue("cancel waited for drain: ${elapsedMs}ms", elapsedMs < 700L)
    }

    private fun rememberRequestMode(mode: Prefs.LlmRequestMode) {
        val endpoint = prefs.llmEndpoint.trim().trimEnd('/')
        prefs.setLlmRequestMode("custom:default|$endpoint", mode)
    }

    private fun awaitIdleConnection() {
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(1L)
        while (client.connectionPool.idleConnectionCount() == 0 && System.nanoTime() < deadline) {
            Thread.sleep(10L)
        }
        assertTrue(client.connectionPool.idleConnectionCount() > 0)
    }

    private fun sseResponse(body: String): MockResponse = MockResponse()
        .setHeader("Content-Type", "text/event-stream")
        .setBody(body)

    private fun jsonResponse(text: String): MockResponse = MockResponse()
        .setHeader("Content-Type", "application/json")
        .setBody(
            JSONObject()
                .put(
                    "choices",
                    org.json.JSONArray().put(
                        JSONObject().put(
                            "message",
                            JSONObject().put("content", text)
                        )
                    )
                )
                .toString()
        )

    private fun sseEvent(text: String): String = "data: ${
        JSONObject()
            .put(
                "choices",
                org.json.JSONArray().put(
                    JSONObject()
                        .put("delta", JSONObject().put("content", text))
                        .put("finish_reason", JSONObject.NULL)
                )
            )
    }\n\n"

    private fun doneEvent(): String = "data: [DONE]\n\n"
}
