package net.jejer.hipda.ui.designsystem

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context

/** 仅写入显式提供的纯文本。服务不可用或系统拒绝写入时，由调用方决定如何提示。 */
internal fun copyPlainTextToClipboard(context: Context, label: String, text: String): Boolean {
    if (text.isEmpty()) return false
    return try {
        val clipboard = context.getSystemService(ClipboardManager::class.java) ?: return false
        clipboard.setPrimaryClip(ClipData.newPlainText(label, text))
        true
    } catch (_: RuntimeException) {
        false
    }
}
