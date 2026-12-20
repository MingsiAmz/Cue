package com.mingsiamz.cue.accessibility

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Path
import android.os.Handler
import android.os.Looper
import android.view.accessibility.AccessibilityEvent

class ClickAccessibilityService : AccessibilityService() {

    private var clickHandler: Handler? = null
    private var clickRunnable: Runnable? = null
    private var clickX: Float = 0f
    private var clickY: Float = 0f
    private var clickIntervalMs: Long = 1000
    private var isClicking: Boolean = false
    private val clickReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action != ACTION_DO_CLICK) return
            val x = intent.getFloatExtra(EXTRA_CLICK_X, 0f)
            val y = intent.getFloatExtra(EXTRA_CLICK_Y, 0f)
            performClickAt(x, y)
        }
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        clickHandler = Handler(Looper.getMainLooper())
        // 注册检测触发的点击指令接收器（仅本应用内）
        val filter = IntentFilter(ACTION_DO_CLICK)
        registerReceiver(clickReceiver, filter)
    }

    override fun onUnbind(intent: android.content.Intent?): Boolean {
        stopClicking()
        try {
            unregisterReceiver(clickReceiver)
        } catch (e: Exception) {
            // 已注销或未注册，忽略
        }
        return super.onUnbind(intent)
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        // Accessibility events can be used to trigger clicks based on UI changes
        // Currently not used for auto-clicker functionality
    }

    override fun onInterrupt() {
        stopClicking()
    }

    fun startClicking(x: Float, y: Float, intervalMs: Long) {
        stopClicking()
        clickX = x
        clickY = y
        clickIntervalMs = intervalMs
        isClicking = true

        clickRunnable = object : Runnable {
            override fun run() {
                if (isClicking) {
                    performClickAt(clickX, clickY)
                    clickHandler?.postDelayed(clickRunnable!!, clickIntervalMs)
                }
            }
        }
        clickHandler?.postDelayed(clickRunnable!!, clickIntervalMs)
    }

    fun stopClicking() {
        isClicking = false
        clickRunnable?.let { runnable ->
            clickHandler?.removeCallbacks(runnable)
        }
        clickRunnable = null
    }

    private fun performClickAt(x: Float, y: Float) {
        val path = Path().apply {
            moveTo(x, y)
        }
        val gesture = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(path, 0, 100))
            .build()
        dispatchGesture(gesture, null, null)
    }

    companion object {
        const val ACTION_START_CLICKING = "com.mingsiamz.cue.action.START_CLICKING"
        const val ACTION_STOP_CLICKING = "com.mingsiamz.cue.action.STOP_CLICKING"
        const val ACTION_DO_CLICK = "com.mingsiamz.cue.action.DO_CLICK"
        const val EXTRA_CLICK_X = "click_x"
        const val EXTRA_CLICK_Y = "click_y"
        const val EXTRA_CLICK_INTERVAL = "click_interval"
    }
}
