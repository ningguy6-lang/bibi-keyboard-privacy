// Modified for the independent BiBi Keyboard Privacy edition.
package com.brycewg.asrkb.ui

import android.content.Context
import com.brycewg.asrkb.R

internal data class DownloadSourceOption(
    val label: String,
    val url: String,
    val fallbackUrls: List<String> = listOf(url)
)

internal object DownloadSourceConfig {
    fun buildOptions(
        context: Context,
        officialUrl: String,
        officialLabelRes: Int = R.string.download_source_github_official
    ): List<DownloadSourceOption> = buildOptions(context, listOf(officialUrl), officialLabelRes)

    fun buildOptions(
        context: Context,
        officialUrls: List<String>,
        officialLabelRes: Int = R.string.download_source_github_official
    ): List<DownloadSourceOption> = listOf(
        DownloadSourceOption(context.getString(officialLabelRes), officialUrls.first(), officialUrls)
    )
}
