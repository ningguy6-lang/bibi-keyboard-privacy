package com.brycewg.asrkb.asr

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.brycewg.asrkb.R
import com.brycewg.asrkb.store.Prefs
import com.brycewg.asrkb.store.credentialTestPrefs
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okio.ByteString.Companion.toByteString
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class AsrModelTestTest {
    private lateinit var context: Context
    private lateinit var prefs: Prefs
    private lateinit var server: MockWebServer

    @Before fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        context.getSharedPreferences("asr_prefs", Context.MODE_PRIVATE).edit().clear().commit()
        server = MockWebServer().apply { start() }
        prefs = credentialTestPrefs(context)
        prefs.uploadAudioCompressionEnabled = false
        prefs.setOpenAiAsrProviders(listOf(Prefs.OpenAiAsrProvider(
            "sample", "Mock service", server.url("/v1/audio/transcriptions").toString(),
            "fixture-key", "fixture-model", usePrompt = true, prompt = "private prompt"
        )))
    }

    @After fun tearDown() = server.shutdown()

    @Test fun fileTestUsesSelectedCredentialAndBundledAudioOnly() = runBlocking {
        val snapshot = prefs.forOnlineModelTest(AsrVendor.OpenAI)
        assertFalse(snapshot.oaAsrUsePrompt)
        assertTrue(snapshot.oaAsrPrompt.isEmpty())
        server.enqueue(MockResponse().setHeadersDelay(110, TimeUnit.MILLISECONDS).setBody("""{"text":"one two three"}"""))
        val result = testAsrModel(context, prefs, AsrVendor.OpenAI)
        assertEquals(result.failure, "one two three", result.preview)
        assertTrue(checkNotNull(result.responseHeadersMs) >= 80)
        assertTrue(checkNotNull(result.totalMs) >= checkNotNull(result.requestMs))
        val request = checkNotNull(server.takeRequest(1, TimeUnit.SECONDS))
        assertEquals("Bearer fixture-key", request.getHeader("Authorization"))
        assertEquals("/v1/audio/transcriptions", request.path)
        val body = request.body.snapshot()
        val sample = context.resources.openRawResource(R.raw.model_test_digits).use { it.readBytes() }
        assertTrue(sample.size > 32_000 && sample.any { it != 0.toByte() })
        assertTrue(body.indexOf(sample.toByteString()) >= 0)
        assertTrue(body.utf8().contains("fixture-model"))
        assertFalse(body.utf8().contains("private prompt"))
        assertEquals(1, server.requestCount)
        prefs.oaAsrEndpoint = server.url("/different").toString()
        assertEquals(request.requestUrl.toString(), snapshot.oaAsrEndpoint)
        assertEquals("fixture-key", snapshot.oaAsrApiKey)
    }

    @Test fun errorIncludesStatusAndDurationWithoutEchoingServerBodyOrTryingBackup() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(429).setHeadersDelay(100, TimeUnit.MILLISECONDS)
            .setBody("""{"error":"private response containing fixture-key"}"""))
        val result = testAsrModel(context, prefs, AsrVendor.OpenAI)
        assertTrue(checkNotNull(result.failure).contains("429"))
        assertFalse(result.failure.contains("fixture-key"))
        assertFalse(result.failure.contains("private response"))
        assertTrue(checkNotNull(result.totalMs) >= 80)
        assertNull(result.preview)
        assertEquals(1, server.requestCount)
    }

    @Test fun missingCredentialsDoNotSendSample() = runBlocking {
        prefs.oaAsrEndpoint = Prefs.DEFAULT_OA_ASR_ENDPOINT
        prefs.oaAsrApiKey = ""
        val result = testAsrModel(context, prefs, AsrVendor.OpenAI)
        assertNotNull(result.failure)
        assertNull(result.totalMs)
        assertEquals(0, server.requestCount)
    }

    @Test fun invalidCustomRealtimeAddressFailsBeforeConnection() = runBlocking {
        prefs.oaAsrEndpoint = "?invalid"
        prefs.oaAsrApiKey = "fixture-key"
        prefs.oaAsrStreamingEnabled = true
        val result = testAsrModel(context, prefs, AsrVendor.OpenAI)
        assertEquals(context.getString(R.string.model_test_config), result.failure)
        assertNull(result.totalMs)
        assertEquals(0, server.requestCount)
    }

    @Test fun onlySelectedProviderConfigurationIsVisibleToCloudTest() {
        prefs.dashApiKey = "dash-fixture"
        prefs.dashPrompt = "private vocabulary"
        prefs.appearanceWebDavUsername = "unrelated-user"
        val config = prefs.forOnlineModelTest(AsrVendor.DashScope)
        assertEquals("dash-fixture", config.dashApiKey)
        assertTrue(config.dashPrompt.isEmpty())
        assertTrue(config.appearanceWebDavUsername.isEmpty())
        assertTrue(config.oaAsrApiKey.isEmpty())
        assertEquals("private vocabulary", prefs.dashPrompt)
        assertEquals(0, server.requestCount)
    }

    @Test fun inFlightFileRequestCanBeCanceledPromptlyAndRetried() = runBlocking {
        server.enqueue(MockResponse().setHeadersDelay(5, TimeUnit.SECONDS).setBody("""{"text":"stale"}"""))
        val first = async(Dispatchers.IO) { testAsrModel(context, prefs, AsrVendor.OpenAI) }
        assertNotNull(server.takeRequest(4, TimeUnit.SECONDS))
        withTimeout(2_000) { first.cancelAndJoin() }
        server.enqueue(MockResponse().setBody("""{"text":"new"}"""))
        assertEquals("new", testAsrModel(context, prefs, AsrVendor.OpenAI).preview)
        assertEquals(2, server.requestCount)
    }

    @Test fun streamingTestWaitsForHandshakeAndTimesThePartialAndFinal() = runBlocking {
        prefs.oaAsrStreamingEnabled = true
        val bytes = AtomicInteger()
        val sentPrompt = java.util.concurrent.atomic.AtomicReference<String>()
        server.enqueue(MockResponse().withWebSocketUpgrade(object : WebSocketListener() {
            override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                webSocket.close(1000, null)
            }
            override fun onMessage(webSocket: WebSocket, text: String) {
                val message = JSONObject(text)
                when (message.getString("type")) {
                    "session.update" -> {
                        sentPrompt.set(text)
                        webSocket.send("""{"type":"session.updated"}""")
                    }
                    "input_audio_buffer.append" -> {
                        val size = java.util.Base64.getDecoder().decode(message.getString("audio")).size
                        if (bytes.getAndAdd(size) == 0) {
                            webSocket.send("""{"type":"conversation.item.input_audio_transcription.delta","item_id":"sample","delta":"one"}""")
                        }
                    }
                    "input_audio_buffer.commit" -> {
                        webSocket.send("""{"type":"input_audio_buffer.committed","item_id":"sample"}""")
                        webSocket.send("""{"type":"conversation.item.input_audio_transcription.completed","item_id":"sample","transcript":"one two three"}""")
                    }
                }
            }
        }))
        val result = withTimeout(12_000) { testAsrModel(context, prefs, AsrVendor.OpenAI) }
        assertEquals(result.failure, "one two three", result.preview)
        assertFalse(sentPrompt.get().contains("private prompt"))
        assertTrue(sentPrompt.get().contains("fixture-model"))
        assertEquals(context.resources.openRawResource(R.raw.model_test_digits).use { it.readBytes().size }, bytes.get())
        assertTrue(checkNotNull(result.firstPartialMs) >= checkNotNull(result.readyMs))
        assertTrue(checkNotNull(result.totalMs) >= checkNotNull(result.firstPartialMs))
        assertNotNull(result.afterAudioMs)
        assertNull(result.responseHeadersMs)
        assertEquals(1, server.requestCount)
    }

    @Test fun realtimeHandshakeReportsStatusWithoutEchoingProviderDetails() = runBlocking {
        prefs.oaAsrStreamingEnabled = true
        server.enqueue(MockResponse().setStatus("HTTP/1.1 429 private-fixture-detail"))
        val result = withTimeout(5_000) { testAsrModel(context, prefs, AsrVendor.OpenAI) }
        assertEquals("HTTP 429 · " + context.getString(R.string.model_test_quota), result.failure)
        assertNotNull(result.totalMs)
        assertNull(result.firstPartialMs)
        assertEquals(1, server.requestCount)
    }
}
