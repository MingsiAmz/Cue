package com.mingsiamz.cue

import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import android.os.Build

class CueApp : Application() {
    override fun onCreate() {
        super.onCreate()
        CueRuntime.init(this)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val manager = getSystemService(NotificationManager::class.java)
            manager.createNotificationChannel(
                NotificationChannel(
                    CaptureService.CHANNEL_CAPTURE,
                    "屏幕捕获",
                    NotificationManager.IMPORTANCE_LOW
                ).apply {
                    description = "整屏捕获运行中"
                    setShowBadge(false)
                }
            )
            manager.createNotificationChannel(
                NotificationChannel(
                    FloatingBallService.CHANNEL_FLOATING_BALL,
                    "悬浮球",
                    NotificationManager.IMPORTANCE_MIN
                ).apply {
                    description = "悬浮球前台服务"
                    setShowBadge(false)
                }
            )
        }
    }
}
