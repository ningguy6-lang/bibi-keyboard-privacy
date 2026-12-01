// Modified for the independent BiBi Keyboard Privacy edition.
/**
 * 流式预览/固化诊断：只描述文本形状与编辑器区间，不记录正文。
 *
 * 归属模块：store/debug
 */
package com.brycewg.asrkb.store.debug

internal object StreamingPreviewDiag {
    private const val OVERLAP_SCAN_MAX = 512

    fun relation(prev: String?, next: String): String {
        if (prev.isNullOrEmpty()) return if (next.isEmpty()) "equal" else "rewrite"
        if (prev == next) return "equal"
        val prevLen = prev.length
        val nextLen = next.length
        if (nextLen == prevLen * 2 && next.startsWith(prev) && next.endsWith(prev)) {
            return "exact_dup"
        }
        if (next.startsWith(prev) && nextLen > prevLen) return "prefix_grow"
        if (prev.startsWith(next) && nextLen < prevLen) return "prefix_shrink"
        if (next.endsWith(prev) && nextLen > prevLen) return "appended_prev"
        if (overlapLen(prev, next) > 0) return "overlap"
        return "rewrite"
    }

    fun relation(prev: StringBuilder, next: String): String {
        if (prev.isEmpty()) return if (next.isEmpty()) "equal" else "rewrite"
        if (prev.length <= OVERLAP_SCAN_MAX) return relation(prev.toString(), next)
        val samePrefix = matchesPrefixBounded(prev, next)
        if (prev.length == next.length && samePrefix) return "equal"
        if (next.length > prev.length && samePrefix) return "prefix_grow"
        if (next.length > prev.length && matchesSuffixBounded(prev, next)) return "appended_prev"
        if (matchesSuffixToPrefixBounded(prev, next)) return "overlap"
        return "rewrite"
    }

    fun overlapLen(prev: String?, next: String): Int {
        if (prev.isNullOrEmpty() || next.isEmpty()) return 0
        val max = minOf(prev.length, next.length, OVERLAP_SCAN_MAX)
        for (len in max downTo 1) {
            if (prev.regionMatches(prev.length - len, next, 0, len)) return len
        }
        return 0
    }

    fun shape(prev: String?, next: String): Map<String, Any?> = mapOf(
        "prevLen" to (prev?.length ?: 0),
        "nextLen" to next.length,
        "rel" to relation(prev, next),
        "overlap" to overlapLen(prev, next)
    )

    fun logVerbose(
        category: String,
        event: String,
        prev: String?,
        next: String,
        extra: Map<String, Any?> = emptyMap()
    ) {
        if (!DebugLogManager.isRecording()) return
        try {
            DebugLogManager.log(category, event, extra + shape(prev, next))
        } catch (_: Throwable) { }
        maybeWarnDup(category, event, prev, next, extra)
    }

    fun maybeWarnDup(
        category: String,
        at: String,
        prev: String?,
        next: String,
        extra: Map<String, Any?> = emptyMap()
    ) {
        if (!DebugLogManager.isRecording()) return
        val rel = relation(prev, next)
        if (rel != "exact_dup" && rel != "appended_prev") return
        try {
            DebugLogManager.logWarning(
                category = category,
                event = "dup_suspect",
                data = extra + shape(prev, next) + mapOf("at" to at, "rel" to rel)
            )
        } catch (_: Throwable) { }
    }

    fun looksCumulativeDelta(builder: String, delta: String): Boolean {
        if (builder.isEmpty() || delta.isEmpty()) return false
        if (delta.length > builder.length && delta.startsWith(builder)) return true
        if (delta == builder && builder.length >= 8) return true
        val builderLen = builder.length
        val deltaLen = delta.length
        val closeLen = kotlin.math.abs(deltaLen - builderLen) * 5 <= builderLen.coerceAtLeast(1)
        return closeLen && builderLen >= 8 && builder.endsWith(delta)
    }

    fun looksCumulativeDelta(builder: StringBuilder, delta: String): Boolean {
        if (builder.isEmpty() || delta.isEmpty()) return false
        val builderLen = builder.length
        val deltaLen = delta.length
        if (deltaLen > builderLen && matchesPrefixBounded(builder, delta)) return true
        if (deltaLen == builderLen && builderLen >= 8 && matchesPrefixBounded(builder, delta)) return true
        val closeLen = kotlin.math.abs(deltaLen - builderLen) * 5 <= builderLen.coerceAtLeast(1)
        return closeLen && builderLen >= 8 && matchesSuffixBounded(builder, delta)
    }

    private fun matchesPrefixBounded(left: CharSequence, right: CharSequence): Boolean {
        if (right.length < left.length) return false
        val edgeLength = minOf(left.length, OVERLAP_SCAN_MAX / 2)
        return regionMatches(left, 0, right, 0, edgeLength) &&
            regionMatches(
                left,
                left.length - edgeLength,
                right,
                left.length - edgeLength,
                edgeLength
            )
    }

    private fun matchesSuffixBounded(left: CharSequence, right: CharSequence): Boolean {
        val length = minOf(left.length, right.length, OVERLAP_SCAN_MAX)
        return length > 0 &&
            regionMatches(
                left,
                left.length - length,
                right,
                right.length - length,
                length
            )
    }

    private fun matchesSuffixToPrefixBounded(left: CharSequence, right: CharSequence): Boolean {
        val length = minOf(left.length, right.length, OVERLAP_SCAN_MAX)
        return length > 0 && regionMatches(left, left.length - length, right, 0, length)
    }

    private fun regionMatches(
        left: CharSequence,
        leftStart: Int,
        right: CharSequence,
        rightStart: Int,
        length: Int
    ): Boolean {
        for (index in 0 until length) {
            if (left[leftStart + index] != right[rightStart + index]) return false
        }
        return true
    }
}
