package com.mingsiamz.cue

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Intent
import android.os.IBinder

// backgroud service
class CaptureService : Service() {

    companion object {
        private const val CHANNEL_ID = "cue_main"
    }

    // create the back service
    override fun onCreate() {
        super.onCreate()
        // link notification manager and create channel
        val manager = getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL_ID, "Cue", NotificationManager.IMPORTANCE_LOW)
        )
    }

    // the logic at the start service
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // update the back service to front
        startForeground(
            1,
            Notification.Builder(this, CHANNEL_ID)
            .setContentTitle("Cue Running")
            .setSmallIcon(android.R.drawable.ic_menu_view)
            .build()
        )
        return START_STICKY
    }

    override fun onBind(p0: Intent?): IBinder? {
        return null
    }
}
