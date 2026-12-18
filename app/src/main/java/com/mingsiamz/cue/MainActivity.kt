package com.mingsiamz.cue

import android.app.Activity
import android.content.Intent
import android.content.Context
import android.media.projection.MediaProjectionManager
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import android.view.accessibility.AccessibilityManager
import android.widget.Button
import android.widget.TextView
import android.widget.Toast
import androidx.core.app.NotificationManagerCompat

class MainActivity : Activity() {
    private lateinit var mediaProjectionManager : MediaProjectionManager
    private var pendingStartService = false

    private companion object {
        const val REQUEST_MEDIA_PROJECTION = 1001
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        mediaProjectionManager = getSystemService(MEDIA_PROJECTION_SERVICE) as MediaProjectionManager

        val tvOverlay = findViewById<TextView>(R.id.tvOverlayStatus)
        val tvAccessibility = findViewById<TextView>(R.id.tvAccessibilityStatus)
        val tvNotification = findViewById<TextView>(R.id.tvNotificationStatus)
        val tvBattery = findViewById<TextView>(R.id.tvBatteryStatus)

        refreshStatus(tvOverlay, tvAccessibility, tvNotification, tvBattery)

        // start capture
        findViewById<Button>(R.id.btnStart).setOnClickListener { 
            pendingStartService = true
            startActivityForResult(
                mediaProjectionManager.createScreenCaptureIntent(),
                REQUEST_MEDIA_PROJECTION
            )
        }

        //stop capture
        findViewById<Button>(R.id.btnStop).setOnClickListener { 
            stopService(Intent(this, CaptureService::class.java))
        }

        findViewById<Button>(R.id.btnGoOverlaySettings).setOnClickListener { 
            startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION).apply { 
                data = android.net.Uri.parse("package:${packageName}")
            })
        }

        findViewById<Button>(R.id.btnGoAccessibilitySettings).setOnClickListener {
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        }

        findViewById<Button>(R.id.btnGoNotificationSettings).setOnClickListener { 
            startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).apply { 
                putExtra("android.provider.extra.APP_PACKAGE", packageName)
            })
        }

        findViewById<Button>(R.id.btnGoBatterySettings).setOnClickListener { 
            startActivity(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS).apply{
                data = android.net.Uri.parse("package:${packageName}")
            })
        }
    }

    override fun onResume() {
        super.onResume()
        val tvOverlay = findViewById<TextView>(R.id.tvOverlayStatus)
        val tvAccessibility = findViewById<TextView>(R.id.tvAccessibilityStatus)
        val tvNotification = findViewById<TextView>(R.id.tvNotificationStatus)
        val tvBattery = findViewById<TextView>(R.id.tvBatteryStatus)
        refreshStatus(tvOverlay, tvAccessibility, tvNotification, tvBattery)
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == REQUEST_MEDIA_PROJECTION && pendingStartService) {
            pendingStartService = false
            if (resultCode == Activity.RESULT_OK && data != null) {
                val serviceIntent = Intent(this, CaptureService::class.java).apply {
                    putExtra(CaptureService.EXTRA_RESULT_CODE, resultCode)
                    putExtra(CaptureService.EXTRA_RESULT_DATA, data)
                }
                startForegroundService(serviceIntent)
                Toast.makeText(this, "Start CaptureService", Toast.LENGTH_SHORT).show()
            } else {
                Toast.makeText(this, "Not Start CaptureService", Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun refreshStatus(tvOverlay: TextView, tvAccessibility: TextView, tvNotification: TextView, tvBattery: TextView) {
        tvOverlay.text = if (Settings.canDrawOverlays(this)) "悬浮窗权限：已开启" else "悬浮窗权限：未开启"
        tvAccessibility.text = if (isAccessibilityServiceEnabled()) "无障碍服务：已开启" else "无障碍服务：未开启"
        tvNotification.text = if (NotificationManagerCompat.from(this).areNotificationsEnabled()) "通知权限：已开启" else "通知权限：未开启"
        val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
        tvBattery.text = if (pm.isIgnoringBatteryOptimizations(packageName)) "电池优化：已白名单" else "电池优化：未白名单"
    }

    private fun isAccessibilityServiceEnabled() : Boolean {
        val aceManager = getSystemService(Context.ACCESSIBILITY_SERVICE) as AccessibilityManager
        val services = aceManager.getEnabledAccessibilityServiceList(
            android.view.accessibility.AccessibilityNodeInfo.MAX_NUMBER_OF_PREFETCHED_NODES
        )
        return services.any {it.id == "${packageName}/.accessibility.ClickAccessibilityService"}
    }
}
