// Modified for the independent BiBi Keyboard Privacy edition.
package com.brycewg.asrkb

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.brycewg.asrkb.ui.floating.KeepAliveCoordinator
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        if (intent?.action != Intent.ACTION_BOOT_COMPLETED) return
        val pendingResult = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                KeepAliveCoordinator.restoreEnabledServices(context.applicationContext)
            } finally {
                pendingResult.finish()
            }
        }
    }
}
