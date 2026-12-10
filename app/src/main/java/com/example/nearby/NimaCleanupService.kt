package com.example.nearby

import android.app.Service
import android.content.Intent
import android.os.IBinder
import com.example.local.NimaLocalDatabase
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * Lightweight task-removal listener that stops all Wi-Fi Direct / NSD sockets and resets
 * local discoverability to OFF the instant the user clears NIM from Recent Apps.
 */
class NimaCleanupService : Service() {
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        return START_NOT_STICKY
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        ShortRangeTransportManager.stopActiveInstances()
        serviceScope.launch {
            try {
                val dao = NimaLocalDatabase.getInstance(applicationContext).dao()
                dao.clearAllDiscoverable()
                dao.deleteAllPeers()
            } catch (_: Exception) {
            } finally {
                stopSelf()
            }
        }
        super.onTaskRemoved(rootIntent)
    }
}
