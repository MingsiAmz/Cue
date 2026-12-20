package com.mingsiamz.cue

import android.content.Intent
import android.os.Bundle
import android.provider.Settings
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.google.android.material.bottomsheet.BottomSheetDialogFragment
import com.google.android.material.card.MaterialCardView
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import android.os.PowerManager
import android.content.Context
import androidx.core.view.isVisible
import android.util.Log
import com.mingsiamz.cue.config.ConfigRepository

class PermissionBottomSheet : BottomSheetDialogFragment() {

    private lateinit var configRepository: ConfigRepository
    private var viewRoot: View? = null

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View? {
        viewRoot = inflater.inflate(R.layout.bottom_sheet_permissions, container, false)
        configRepository = ConfigRepository(requireContext())
        return viewRoot
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        setupPermissionCards()
    }

    override fun onResume() {
        super.onResume()
        refreshAllPermissions()
    }

    private fun setupPermissionCards() {
        viewRoot?.let { root ->
            // Overlay permission
            setupCard(root, R.id.card_overlay, "悬浮窗权限", "用于显示调试覆盖层、模拟点击坐标预览") {
                startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION).apply {
                    data = android.net.Uri.parse("package:${requireContext().packageName}")
                })
            }

            // Accessibility permission
            setupCard(root, R.id.card_accessibility, "无障碍服务", "用于向屏幕坐标注入自动点击，免 Root 实现") {
                startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
            }

            // Notification permission
            setupCard(root, R.id.card_notification, "通知权限", "用于前台服务通知显示") {
                startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).apply {
                    putExtra("android.provider.extra.APP_PACKAGE", requireContext().packageName)
                })
            }

            // Battery optimization permission
            setupCard(root, R.id.card_battery, "省电策略豁免", "防止后台服务被系统杀死") {
                startActivity(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS).apply {
                    data = android.net.Uri.parse("package:${requireContext().packageName}")
                })
            }
        }
    }

    private fun setupCard(root: View, cardId: Int, title: String, desc: String, onSettings: () -> Unit) {
        val card = root.findViewById<MaterialCardView>(cardId)
        card.findViewById<TextView>(R.id.tv_permission_title).text = title
        card.findViewById<TextView>(R.id.tv_permission_desc).text = desc
        card.findViewById<TextView>(R.id.tv_permission_action).setOnClickListener { onSettings() }
        card.setOnClickListener { onSettings() }
    }

    private fun refreshAllPermissions() {
        viewRoot?.let { root ->
            val context = requireContext()
            val overlayEnabled = Settings.canDrawOverlays(context)
            val accessibilityEnabled = isAccessibilityServiceEnabled(context)
            val notificationEnabled = NotificationManagerCompat.from(context).areNotificationsEnabled()
            val pm = context.getSystemService(Context.POWER_SERVICE) as PowerManager
            val batteryEnabled = pm.isIgnoringBatteryOptimizations(context.packageName)

            updateCard(root, R.id.card_overlay, overlayEnabled)
            updateCard(root, R.id.card_accessibility, accessibilityEnabled)
            updateCard(root, R.id.card_notification, notificationEnabled)
            updateCard(root, R.id.card_battery, batteryEnabled)
        }
    }

    private fun updateCard(root: View, cardId: Int, enabled: Boolean) {
        val card = root.findViewById<MaterialCardView>(cardId)
        val statusView = card.findViewById<TextView>(R.id.tv_permission_status)
        val actionView = card.findViewById<TextView>(R.id.tv_permission_action)

        statusView.text = if (enabled) "已开启" else "未开启"
        statusView.setTextColor(if (enabled) 0xFF4CAF50.toInt() else 0xFFEF5350.toInt())
        actionView.isVisible = !enabled
        card.setCardBackgroundColor(if (enabled) 0xFFE8F5E9.toInt() else 0xFFFFEBEE.toInt())
    }

    private fun isAccessibilityServiceEnabled(context: Context): Boolean {
        val am = context.getSystemService(Context.ACCESSIBILITY_SERVICE) as android.view.accessibility.AccessibilityManager
        val services = am.getEnabledAccessibilityServiceList(
            android.accessibilityservice.AccessibilityServiceInfo.FEEDBACK_ALL_MASK
        )
        return services.any { it.id.contains("ClickAccessibilityService") }
    }
}