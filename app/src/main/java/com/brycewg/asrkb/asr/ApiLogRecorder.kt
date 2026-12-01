// Modified for the independent BiBi Keyboard Privacy edition.
/**
 * ASR/LLM 外部 API 调用摘要记录器。
 *
 * 归属模块：asr
 */
package com.brycewg.asrkb.asr

import com.brycewg.asrkb.store.ApiLogStore
import java.io.IOException
import com.brycewg.asrkb.store.debug.DebugLogManager
import java.util.concurrent.TimeUnit
import okhttp3.Interceptor
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.asResponseBody
import okio.Buffer
import okio.ForwardingSource
import okio.buffer

data class ApiLogMeta(
    val category: String,
    val vendor: String = "",
    val model: String = "",
    val source: String = "",
    val requestStructure: String = "",
    val redactPath: Boolean = false,
    val redactErrorBody: Boolean = false
)

class ApiLogInterceptor : Interceptor {
    override fun intercept(chain: Interceptor.Chain): Response {
        val request = chain.request()
        if (!DebugLogManager.isRecording()) return chain.proceed(request)
        if (request.header("Upgrade")?.equals("websocket", ignoreCase = true) == true) {
            return chain.proceed(request)
        }
        if (request.tag(ApiLogMeta::class.java) == null &&
            (request.method == "HEAD" || request.method == "GET")
        ) {
            return chain.proceed(request)
        }
        val meta = request.tag(ApiLogMeta::class.java)
        val probeAsr = meta == null || meta.category.equals("ASR", ignoreCase = true)
        val requestBytes = requestBodyBytes(request)
        if (probeAsr) {
            AsrCallLatencyProbe.log(
                "asr_http_start",
                buildMap { requestBytes?.let { put("bytes", it) } }
            )
        }
        val started = System.nanoTime()
        return try {
            val response = chain.proceed(request)
            if (probeAsr) {
                AsrCallLatencyProbe.log(
                    "asr_http_end",
                    buildMap {
                        requestBytes?.let { put("bytes", it) }
                        put("elapsed_ms", elapsedMs(started))
                    }
                )
            }
            if (response.code == 101) {
                return response
            }
            val probed = if (probeAsr) probeBodyRead(response, started) else response
            ApiLogRecorder.recordHttp(request, probed, elapsedMs(started), null, canceled = false)
            probed
        } catch (t: IOException) {
            if (probeAsr) {
                AsrCallLatencyProbe.log(
                    "asr_http_end",
                    mapOf("elapsed_ms" to elapsedMs(started))
                )
            }
            ApiLogRecorder.recordHttp(
                request,
                null,
                elapsedMs(started),
                t,
                canceled = chain.call().isCanceled()
            )
            throw t
        }
    }

    private fun elapsedMs(started: Long): Long = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started)

    /**
     * 包装 ASR 响应体：在 body 被读到 EOF 时打点。
     *
     * `asr_http_end` 只覆盖到响应头到达，body 是流式读取的；两者的差值即响应体下载与读取成本。
     */
    private fun probeBodyRead(response: Response, started: Long): Response {
        val body = response.body
        val probedSource = object : ForwardingSource(body.source()) {
            private var reported = false

            override fun read(sink: Buffer, byteCount: Long): Long {
                val read = super.read(sink, byteCount)
                if (read == -1L && !reported) {
                    reported = true
                    AsrCallLatencyProbe.log(
                        "t_http_body_read",
                        mapOf("elapsed_ms" to elapsedMs(started))
                    )
                }
                return read
            }
        }
        return response.newBuilder()
            .body(probedSource.buffer().asResponseBody(body.contentType(), body.contentLength()))
            .build()
    }

    private fun requestBodyBytes(request: Request): Long? {
        val body = request.body ?: return null
        val length = try {
            body.contentLength()
        } catch (_: Throwable) {
            return null
        }
        return length.takeIf { it >= 0L }
    }
}

object ApiLogRecorder {
    fun meta(
        category: String,
        vendor: String = "",
        model: String = "",
        source: String = "",
        requestStructure: String = "",
        redactPath: Boolean = false,
        redactErrorBody: Boolean = false
    ) = ApiLogMeta(
        category = category,
        vendor = vendor,
        model = model,
        source = source,
        requestStructure = requestStructure,
        redactPath = redactPath,
        redactErrorBody = redactErrorBody
    )

    fun recordWebSocket(
        request: Request,
        meta: ApiLogMeta,
        success: Boolean,
        durationMs: Long,
        code: Int = 0,
        error: String = ""
    ) {
        if (!DebugLogManager.isRecording()) return
        val url = request.url
        ApiLogStore.add(
            ApiLogStore.ApiLogRecord(
                category = meta.category,
                vendor = meta.vendor,
                model = meta.model,
                source = meta.source,
                protocol = "WebSocket",
                method = "GET",
                host = url.host,
                requestStructure = meta.requestStructure,
                responseSummary = if (code == 0) "" else "closeCode=$code",
                httpCode = code,
                success = success,
                durationMs = durationMs,
                errorSummary = if (error.isBlank()) "" else "WebSocket error"
            )
        )
    }

    internal fun recordHttp(
        request: Request,
        response: Response?,
        durationMs: Long,
        throwable: Throwable?,
        canceled: Boolean = false
    ) {
        if (!DebugLogManager.isRecording()) return
        val meta = request.tag(ApiLogMeta::class.java) ?: ApiLogMeta(category = "ASR")
        val url = request.url
        ApiLogStore.add(
            ApiLogStore.ApiLogRecord(
                category = meta.category,
                vendor = meta.vendor,
                model = meta.model,
                source = meta.source,
                protocol = "HTTP",
                method = request.method,
                host = url.host,
                requestSummary = buildRequestSummary(request),
                requestStructure = meta.requestStructure,
                responseSummary = buildResponseSummary(response),
                httpCode = response?.code ?: 0,
                success = response?.isSuccessful == true &&
                    throwable == null &&
                    !canceled,
                canceled = canceled,
                durationMs = durationMs,
                errorSummary = when {
                    canceled -> "Canceled by user"
                    throwable != null -> throwable.javaClass.simpleName
                    response != null && !response.isSuccessful -> "HTTP ${response.code}"
                    else -> ""
                }
            )
        )
    }

    private fun buildRequestSummary(request: Request): String {
        val body = request.body ?: return ""
        val length = try { body.contentLength() } catch (_: IOException) { -1L }
        return if (length >= 0L) "bytes=$length" else ""
    }

    private fun buildResponseSummary(response: Response?): String {
        if (response == null) return ""
        val length = try {
            response.body.contentLength()
        } catch (_: Throwable) {
            -1L
        }
        val sizePart = if (length >= 0) "bytes=$length" else "bytes=unknown"
        return sizePart
    }
}
