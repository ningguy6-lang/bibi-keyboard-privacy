package com.brycewg.asrkb.asr

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.brycewg.asrkb.store.credentialTestPrefs
import java.time.Duration
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.shadows.ShadowSystemClock

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
class VolcStandardFilePollingTest {
    @Test fun submittedDurationSelectsTheFirstWaitAndBackoffSequence() {
        fun earlyWaits(durationMs: Long): List<Long> {
            val schedule = VolcFilePollingSchedule.forDurationMs(durationMs)
            return (0..6).map { schedule.waitBeforeQueryMs(it, 2_000L) }
        }
        for (ms in listOf(1L, 3_000L, 10_000L)) {
            assertEquals(listOf(200L, 50L, 100L, 200L, 350L, 500L, 500L), earlyWaits(ms))
        }
        for (ms in listOf(10_001L, 30_000L)) {
            assertEquals(listOf(350L, 100L, 200L, 350L, 500L, 500L, 500L), earlyWaits(ms))
        }
        for (ms in listOf(30_001L, 90_000L)) {
            assertEquals(listOf(600L, 400L, 500L, 500L, 500L, 500L, 500L), earlyWaits(ms))
        }
        assertEquals(List(7) { 1_000L }, earlyWaits(90_001L))
    }

    @Test fun switchesToSlowPollingAtFiveOrFifteenSeconds() {
        for (ms in listOf(10_000L, 30_000L, 90_000L)) {
            val schedule = VolcFilePollingSchedule.forDurationMs(ms)
            assertEquals(500L, schedule.waitBeforeQueryMs(10, 4_999L))
            assertEquals(1_000L, schedule.waitBeforeQueryMs(1, 5_000L))
        }
        val longFile = VolcFilePollingSchedule.forDurationMs(90_001L)
        assertEquals(1_000L, longFile.waitBeforeQueryMs(10, 14_999L))
        assertEquals(1_500L, longFile.waitBeforeQueryMs(1, 15_000L))
    }

    @Test fun successiveUploadsSelectTheirOwnDurationTier() = runTest {
        val events = mutableListOf<String>()
        val firstWaits = mutableListOf<Long>()
        var submittedAt = 0L
        val engine = fileEngine(events) { request ->
            if (request.url.encodedPath.endsWith("/submit")) {
                submittedAt = currentTime
            } else {
                firstWaits += currentTime - submittedAt
            }
            "20000000"
        }
        for (durationMs in listOf(90_001, 5_000, 30_001, 10_001)) {
            engine.recognizeFromPcm(ByteArray(durationMs * 32)) // 16 kHz mono, PCM16
        }
        assertEquals(listOf(1_000L, 200L, 600L, 350L), firstWaits)
        assertEquals(List(4) { "final:sample" }, events)
    }

    @Test fun shortRecordingQueriesAfterEachPreviousResponse() = runTest {
        val events = mutableListOf<String>()
        val queryStarts = mutableListOf<Long>()
        val requestIds = mutableListOf<String?>()
        var uploads = 0
        val engine = fileEngine(events) { request ->
            requestIds += request.header("X-Api-Request-Id")
            if (request.url.encodedPath.endsWith("/submit")) {
                uploads++
                "20000000"
            } else {
                assertTrue(request.url.encodedPath.endsWith("/query"))
                assertEquals("{}", Buffer().also { request.body!!.writeTo(it) }.readUtf8())
                queryStarts += currentTime
                passNetworkTime(70)
                when (queryStarts.size) {
                    1, 3 -> "20000001"
                    2 -> "20000002"
                    else -> "20000000"
                }
            }
        }
        engine.recognizeFromPcm(shortPcm)
        assertEquals(listOf(200L, 320L, 490L, 760L), queryStarts)
        assertEquals(1, uploads)
        assertEquals(1, requestIds.distinct().size)
        assertTrue(!requestIds.first().isNullOrBlank())
        assertEquals(listOf("final:sample"), events)
    }

    @Test fun countsSlowQueryRoundTripsButExcludesTheUploadFromBackoffAge() = runTest {
        val queryStarts = mutableListOf<Long>()
        val engine = fileEngine(mutableListOf()) { request ->
            if (request.url.encodedPath.endsWith("/submit")) {
                passNetworkTime(7_000)
                "20000000"
            } else {
                queryStarts += currentTime
                when (queryStarts.size) {
                    1 -> {
                        passNetworkTime(70)
                        "20000001"
                    }
                    2 -> {
                        passNetworkTime(5_100)
                        "20000002"
                    }
                    else -> "20000000"
                }
            }
        }
        engine.recognizeFromPcm(shortPcm)
        assertEquals(listOf(7_200L, 7_320L, 13_420L), queryStarts)
    }

    @Test fun cancellationDuringFirstWaitOrBetweenQueriesStopsPolling() = runTest {
        for ((cancelAtMs, expectedQueries) in listOf(199L to 0, 225L to 1)) {
            val events = mutableListOf<String>()
            var uploads = 0
            var queries = 0
            val engine = fileEngine(events) { request ->
                if (request.url.encodedPath.endsWith("/submit")) {
                    uploads++
                    "20000000"
                } else {
                    queries++
                    "20000002"
                }
            }
            val job = launch { engine.recognizeFromPcm(shortPcm) }
            runCurrent()
            advanceTimeBy(cancelAtMs)
            job.cancelAndJoin()
            assertEquals(1, uploads)
            assertEquals(expectedQueries, queries)
            assertTrue(events.isEmpty())
        }
    }

    // HTTP is synchronous. Advance both the coroutine's test clock and Android's elapsed clock.
    private fun TestScope.passNetworkTime(ms: Long) {
        advanceTimeBy(ms)
        ShadowSystemClock.advanceBy(Duration.ofMillis(ms))
    }

    private val shortPcm = ByteArray(5 * 16_000 * 2)

    private fun TestScope.fileEngine(
        events: MutableList<String>,
        reply: (Request) -> String
    ): VolcStandardFileAsrEngine {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val prefs = credentialTestPrefs(context).apply {
            uploadAudioCompressionEnabled = false
            volcAsrModel = "doubao_file_v2"
        }
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1)
                .code(200).message("OK").header("X-Api-Status-Code", reply(request))
                .body("""{"result":{"text":"sample"}}""".toResponseBody()).build()
        }.build()
        val listener = object : StreamingAsrEngine.Listener {
            override fun onFinal(text: String) { events += "final:$text" }
            override fun onError(message: String) { events += "error:$message" }
        }
        return VolcStandardFileAsrEngine(context, this, prefs, listener, httpClient = client)
    }
}
