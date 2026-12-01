// Modified for the independent BiBi Keyboard Privacy edition.
package com.brycewg.asrkb.ui.floating

import android.content.Context
import android.content.Intent
import android.provider.Settings
import com.brycewg.asrkb.store.Prefs
import com.brycewg.asrkb.store.debug.DebugLogManager

/** Restores optional foreground UI through ordinary Android services. */
internal object KeepAliveCoordinator {
    fun restoreEnabledServices(context: Context) {
        val prefs = Prefs(context)
        if (prefs.floatingAsrEnabled && Settings.canDrawOverlays(context)) {
            try {
                context.startService(Intent(context, FloatingAsrService::class.java).setAction(FloatingAsrService.ACTION_SHOW))
            } catch (_: RuntimeException) {
                DebugLogManager.logWarning(context, "keepalive", "overlay_restore_failed")
            }
        }
        if (prefs.floatingKeepAliveEnabled) {
            try {
                FloatingKeepAliveService.start(context)
            } catch (_: RuntimeException) {
                DebugLogManager.logWarning(context, "keepalive", "foreground_restore_failed")
            }
        }
    }
}
