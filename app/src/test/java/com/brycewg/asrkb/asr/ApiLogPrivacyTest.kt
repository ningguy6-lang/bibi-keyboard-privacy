package com.brycewg.asrkb.asr

import android.app.Application
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.brycewg.asrkb.store.ApiLogStore
import com.brycewg.asrkb.store.debug.DebugLogManager
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okio.BufferedSink
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class ApiLogPrivacyTest {
    @Test fun summariesRequireExplicitRecordingAndDoNotReadRequestOrResponseContent() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        DebugLogManager.resetForTest(context)
        ApiLogStore.clearAll()
        val client = OkHttpClient.Builder().addInterceptor(ApiLogInterceptor()).build()
        val server = MockWebServer()
        server.start()
        var writes = 0
        val body = object : RequestBody() {
            override fun contentType() = "application/json".toMediaType()
            override fun writeTo(sink: BufferedSink) {
                writes++
                sink.writeUtf8("""{"private-fixture":"audio"}""")
            }
        }
        val request = Request.Builder().url(server.url("/private-fixture?private-fixture=x"))
            .header("Authorization", "Bearer private-fixture").post(body).build()
        try {
            fun execute() {
                server.enqueue(MockResponse().setHeader("Content-Type", "application/json").setBody("""{"error":"private-fixture"}"""))
                client.newCall(request).execute().use { assertTrue(it.body.string().contains("private-fixture")) }
            }
            execute()
            assertTrue(ApiLogStore.listAll().isEmpty())
            DebugLogManager.start(context)
            execute()
            val record = ApiLogStore.listAll().single()
            assertEquals(200, record.httpCode)
            assertFalse(record.toString().contains("private-fixture"))
            DebugLogManager.stop()
            execute()
            assertEquals(3, writes)
            assertEquals(1, ApiLogStore.listAll().size)
            assertFalse(context.getSharedPreferences("asr_prefs", Context.MODE_PRIVATE).contains("api_log"))
        } finally {
            DebugLogManager.stop()
            server.shutdown()
            client.connectionPool.evictAll()
            client.dispatcher.executorService.shutdownNow()
        }
    }
}
