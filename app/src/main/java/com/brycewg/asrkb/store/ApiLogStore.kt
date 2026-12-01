// Modified for the independent BiBi Keyboard Privacy edition.
/**
 * API 调用摘要日志存储，用于本地排查 ASR/LLM 外部请求问题。
 *
 * 归属模块：store
 */
package com.brycewg.asrkb.store

import com.brycewg.asrkb.store.debug.DebugLogManager
import java.util.UUID

object ApiLogStore {
    private const val MAX_RECORDS = 500
    private val records = ArrayDeque<ApiLogRecord>(MAX_RECORDS)

    data class ApiLogRecord(
        val id: String = UUID.randomUUID().toString(),
        val timestamp: Long = System.currentTimeMillis(),
        val category: String,
        val vendor: String = "",
        val model: String = "",
        val source: String = "",
        val protocol: String = "HTTP",
        val method: String = "",
        val host: String = "",
        val path: String = "",
        val queryKeys: List<String> = emptyList(),
        val requestSummary: String = "",
        val requestStructure: String = "",
        val responseSummary: String = "",
        val httpCode: Int = 0,
        val success: Boolean = false,
        val canceled: Boolean = false,
        val durationMs: Long = 0,
        val errorSummary: String = ""
    )

    @Synchronized
    fun add(record: ApiLogRecord) {
        if (!DebugLogManager.isRecording()) return
        if (records.size == MAX_RECORDS) records.removeFirst()
        records.addLast(record)
    }

    @Synchronized
    fun listAll(): List<ApiLogRecord> = records.reversed()

    @Synchronized
    fun clearAll() = records.clear()
}
