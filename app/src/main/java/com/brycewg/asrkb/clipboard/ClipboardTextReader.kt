// Modified for the independent BiBi Keyboard Privacy edition.
/**
 * 仅在用户手动上传时读取普通文本。
 *
 * 归属模块：clipboard
 */
package com.brycewg.asrkb.clipboard

import android.content.ClipData
import android.content.ClipDescription

internal fun readClipboardText(clip: ClipData): String? {
    if (clip.itemCount <= 0 ||
        clip.description.extras?.getBoolean(ClipDescription.EXTRA_IS_SENSITIVE, false) == true
    ) return null
    // coerceToText() 会主动打开 URI 内容流，可能把图片/文件的二进制数据解码成乱码。
    return clip.getItemAt(0)
        .text
        ?.toString()
        ?.takeIf { it.isNotEmpty() }
}
