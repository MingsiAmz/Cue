package com.mingsiamz.cue

import android.app.Activity
import android.content.Intent
import android.content.Context
import android.media.projection.MediaProjectionManager
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import android.view.accessibility.AccessibilityManager
import android.accessibilityservice.AccessibilityServiceInfo
import android.widget.Button
import android.widget.TextView
import android.widget.Toast
import androidx.core.app.NotificationManagerCompat
import com.mingsiamz.cue.R

class MainActivity : Activity() {

    private lateinit var mediaProjectionManager: MediaProjectionManager
    private var pendingStartService = false

    private companion object {
        const val REQUEST_MEDIA_PROJECTION = 1001
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        mediaProjectionManager = getSystemService(MEDIA_PROJECTION_SERVICE) as MediaProjectionManager

        // 权限状态文本
        val tvOverlay = findViewById<TextView>(R.id.tvOverlayStatus)
        val tvAccessibility = findViewById<TextView>(R.id.tvAccessibilityStatus)
        val tvNotification = findViewById<TextView>(R.id.tvNotificationStatus)
        val tvBattery = findViewById<TextView>(R.id.tvBatteryStatus)

        refreshStatus(tvOverlay, tvAccessibility, tvNotification, tvBattery)

        // 开始捕获：弹 MediaProjection 授权对话框
        findViewById<Button>(R.id.btnStart).setOnClickListener {
            pendingStartService = true
            startActivityForResult(
                mediaProjectionManager.createScreenCaptureIntent(),
                REQUEST_MEDIA_PROJECTION
            )
        }

        // 停止捕获
        findViewById<Button>(R.id.btnStop).setOnClickListener {
            stopService(Intent(this, CaptureService::class.java))
        }

        // 去设置：悬浮窗
        findViewById<Button>(R.id.btnGoOverlaySettings).setOnClickListener {
            startActivity(
                Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION).apply {
                    data = android.net.Uri.parse("package:${packageName}")
                }
            )
        }

        // 去设置：无障碍服务
        findViewById<Button>(R.id.btnGoAccessibilitySettings).setOnClickListener {
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        }

        // 去设置：通知
        findViewById<Button>(R.id.btnGoNotificationSettings).setOnClickListener {
            startActivity(
                Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).apply {
                    putExtra("android.provider.extra.APP_PACKAGE", packageName)
                }
            )
        }

        // 去设置：电池优化白名单
        findViewById<Button>(R.id.btnGoBatterySettings).setOnClickListener {
            startActivity(
                Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS).apply {
                    data = android.net.Uri.parse("package:${packageName}")
                }
            )
        }
    }

    override fun onResume() {
        super.onResume()
        // 回到前台时刷新权限状态（用户可能在设置页开完权限回来了）
        val tvOverlay = findViewById<TextView>(R.id.tvOverlayStatus)
        val tvAccessibility = findViewById<TextView>(R.id.tvAccessibilityStatus)
        val tvNotification = findViewById<TextView>(R.id.tvNotificationStatus)
        val tvBattery = findViewById<TextView>(R.id.tvBatteryStatus)
        refreshStatus(tvOverlay, tvAccessibility, tvNotification, tvBattery)
    }

    private fun refreshStatus(
        tvOverlay: TextView,
        tvAccessibility: TextView,
        tvNotification: TextView,
        tvBattery: TextView
    ) {
        tvOverlay.text = if (Settings.canDrawOverlays(this)) "悬浮窗权限：已开启" else "悬浮窗权限：未开启"
        tvAccessibility.text = if (isAccessibilityServiceEnabled()) "无障碍服务：已开启" else "无障碍服务：未开启"
        tvNotification.text = if (NotificationManagerCompat.from(this).areNotificationsEnabled()) "通知权限：已开启" else "通知权限：未开启"
        val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
        tvBattery.text = if (pm.isIgnoringBatteryOptimizations(packageName)) "电池优化：已白名单" else "电池优化：未白名单"
    }

    private fun isAccessibilityServiceEnabled(): Boolean {
        val am = getSystemService(Context.ACCESSIBILITY_SERVICE) as AccessibilityManager
        val services = am.getEnabledAccessibilityServiceList(
            AccessibilityServiceInfo.FEEDBACK_ALL_MASK
        )
        return services.any { it.id == "${packageName}/.accessibility.ClickAccessibilityService" }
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
                Toast.makeText(this, "已启动屏幕捕获", Toast.LENGTH_SHORT).show()
            } else {
                Toast.makeText(this, "未获得截屏授权", Toast.LENGTH_SHORT).show()
            }
        }
    }
}
