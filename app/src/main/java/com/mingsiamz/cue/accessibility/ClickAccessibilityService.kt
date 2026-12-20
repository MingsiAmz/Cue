package com.mingsiamz.cue.accessibility

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Bitmap
import android.graphics.Path
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.view.Display
import android.view.accessibility.AccessibilityEvent
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Injects taps at calibrated screen coordinates and provides one-shot screenshots for
 * calibration when no MediaProjection session is running.
 */
class ClickAccessibilityService : AccessibilityService() {

    private var clickHandler: Handler? = null
    private var clickRunnable: Runnable? = null
    private var clickX: Float = 0f
    private var clickY: Float = 0f
    private var clickIntervalMs: Long = 1000
    private var isClicking: Boolean = false
    private var gestureDisplayId: Int = Display.DEFAULT_DISPLAY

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
        instance = this
        clickHandler = Handler(Looper.getMainLooper())
        try {
            registerReceiver(clickReceiver, IntentFilter(ACTION_DO_CLICK))
        } catch (_: Exception) {
            // The receiver is optional; direct calls via instance are the primary path.
        }
    }

    override fun onUnbind(intent: android.content.Intent?): Boolean {
        stopClicking()
        if (instance === this) instance = null
        try {
            unregisterReceiver(clickReceiver)
        } catch (_: Exception) {
            // 已注销或未注册，忽略
        }
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        stopClicking()
        if (instance === this) instance = null
        super.onDestroy()
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event == null) return
        // On Android 14+ a process can own windows on several displays (for example a
        // desktop-mode phone or an emulator). GestureDescription defaults to the display
        // where this service is bound, so remember the display of the window whose event
        // we just received and use the same display for taps and calibration screenshots.
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return
        val windowId = event.windowId
        if (windowId <= 0) return
        try {
            val windowsByDisplay = windowsOnAllDisplays ?: return
            for (i in 0 until windowsByDisplay.size()) {
                for (window in windowsByDisplay.valueAt(i)) {
                    if (window.id == windowId) {
                        gestureDisplayId = windowsByDisplay.keyAt(i)
                        return
                    }
                }
            }
        } catch (_: Exception) {
            // Fall back to the previous/default display id.
        }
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
                    clickHandler?.postDelayed(this, clickIntervalMs)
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

    /**
     * Performs a tap at absolute screen coordinates. Returns false when the accessibility
     * service is not able to dispatch gestures.
     */
    fun performClickAt(x: Float, y: Float): Boolean {
        if (x <= 0f || y <= 0f) return false
        return try {
            val path = Path().apply { moveTo(x, y) }
            val builder = GestureDescription.Builder()
                .addStroke(GestureDescription.StrokeDescription(path, 0, 100))
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                builder.setDisplayId(gestureDisplayId)
            }
            val gesture = builder.build()
            dispatchGesture(gesture, null, null)
        } catch (_: Exception) {
            false
        }
    }

    /**
     * Takes one screenshot via AccessibilityService (API 30+). The bitmap is copied out
     * of the hardware buffer so callers can recycle it safely. Calls back null on failure.
     */
    fun captureScreenshotOnce(callback: (Bitmap?) -> Unit) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) {
            callback(null)
            return
        }
        val finished = AtomicBoolean(false)
        fun finish(bitmap: Bitmap?) {
            if (finished.compareAndSet(false, true)) callback(bitmap)
        }
        try {
            takeScreenshot(
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) gestureDisplayId else Display.DEFAULT_DISPLAY,
                mainExecutor,
                object : TakeScreenshotCallback {
                    override fun onSuccess(screenshot: ScreenshotResult) {
                        var bitmap: Bitmap? = null
                        try {
                            val buffer = screenshot.hardwareBuffer
                            try {
                                val wrapped = Bitmap.wrapHardwareBuffer(buffer, screenshot.colorSpace)
                                bitmap = wrapped?.copy(Bitmap.Config.ARGB_8888, false)
                                wrapped?.recycle()
                            } finally {
                                buffer.close()
                            }
                        } catch (_: Exception) {
                            bitmap = null
                        }
                        finish(bitmap)
                    }

                    override fun onFailure(errorCode: Int) {
                        finish(null)
                    }
                }
            )
        } catch (_: Exception) {
            finish(null)
        }
    }

    companion object {
        /** Connected service instance, or null when accessibility is disabled. */
        @JvmStatic
        var instance: ClickAccessibilityService? = null
            private set

        const val ACTION_START_CLICKING = "com.mingsiamz.cue.action.START_CLICKING"
        const val ACTION_STOP_CLICKING = "com.mingsiamz.cue.action.STOP_CLICKING"
        const val ACTION_DO_CLICK = "com.mingsiamz.cue.action.DO_CLICK"
        const val EXTRA_CLICK_X = "click_x"
        const val EXTRA_CLICK_Y = "click_y"
        const val EXTRA_CLICK_INTERVAL = "click_interval"
    }
}
