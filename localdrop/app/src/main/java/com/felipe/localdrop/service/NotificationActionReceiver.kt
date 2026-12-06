package com.felipe.localdrop.service

import android.app.NotificationManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.felipe.localdrop.storage.ReceivedFilesRepository

class NotificationActionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == ACTION_DELETE_FILE) {
            val path = intent.getStringExtra(TransferForegroundService.EXTRA_FILE_PATH) ?: return
            val notifId = intent.getIntExtra(TransferForegroundService.EXTRA_NOTIFICATION_ID, 0)
            ReceivedFilesRepository(context).deleteFile(path)
            TransferEventBus.emitFilesChanged()
            if (notifId != 0) {
                val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
                nm.cancel(notifId)
            }
        }
    }

    companion object {
        const val ACTION_DELETE_FILE = "com.felipe.localdrop.action.DELETE_RECEIVED_FILE"
    }
}
