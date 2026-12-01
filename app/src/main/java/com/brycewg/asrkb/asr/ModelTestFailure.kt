package com.brycewg.asrkb.asr

import android.content.Context
import com.brycewg.asrkb.R

private val httpStatus = Regex("""(?i)\bHTTP(?:/\d(?:\.\d)?)?\s+([345]\d\d)\b""")
private val upgradeStatus = Regex("""\b(401|402|403|404|429|5\d\d)\s+[A-Z][a-z]""")

/** Only return app-owned text and HTTP status codes. Providers sometimes echo credentials or URLs. */
internal fun modelTestFailure(context: Context, detail: String?, httpCode: Int? = null): String {
    val raw = detail.orEmpty()
    val code = httpCode?.takeIf { it in 300..599 }
        ?: (httpStatus.find(raw) ?: upgradeStatus.find(raw))?.groupValues?.get(1)?.toIntOrNull()
    val lower = raw.lowercase()
    val message = when {
        code == 401 -> R.string.asr_error_auth_invalid
        code == 403 -> R.string.asr_error_auth_forbidden
        code == 402 || code == 429 -> R.string.model_test_quota
        code == 404 -> R.string.model_test_not_found
        code == 408 || code == 504 -> R.string.model_test_timeout
        code != null && code >= 500 -> R.string.model_test_service_error
        "unauthorized" in lower || "invalid api key" in lower || "invalid_api_key" in lower -> R.string.asr_error_auth_invalid
        "forbidden" in lower -> R.string.asr_error_auth_forbidden
        "quota" in lower || "rate limit" in lower || "too many requests" in lower -> R.string.model_test_quota
        "model_not_found" in lower -> R.string.model_test_not_found
        "timeout" in lower || "timed out" in lower -> R.string.model_test_timeout
        "ssl" in lower || "certificate" in lower || "handshake" in lower -> R.string.asr_error_network_handshake
        "unknownhost" in lower || "network error" in lower -> R.string.asr_error_network_unavailable
        "empty result" in lower -> R.string.model_test_empty
        "invalid url" in lower || "endpoint" in lower || "expected url scheme" in lower -> R.string.model_test_config
        code != null -> R.string.model_test_rejected
        else -> null
    }
    val reason = message?.let { context.getString(it) }
        ?: listOf(R.string.asr_error_auth_invalid, R.string.asr_error_auth_forbidden,
            R.string.asr_error_network_handshake, R.string.asr_error_network_unavailable)
            .firstOrNull { raw == context.getString(it) }?.let { context.getString(it) }
        ?: AsrErrorMessageMapper.map(context, raw)
        ?: context.getString(R.string.model_test_failed)
    return if (code == null) reason else "HTTP $code · $reason"
}
