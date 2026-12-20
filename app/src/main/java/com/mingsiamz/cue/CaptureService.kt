package com.mingsiamz.cue

import android.app.Activity
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.graphics.ImageFormat
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.Image
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.SystemClock
import android.util.DisplayMetrics
import android.util.Log
import android.view.WindowManager
import com.mingsiamz.cue.session.CaptureState

/**
 * Foreground MediaProjection adapter. All policy lives in CueSession; this service only
 * owns the projection, scans frames through Detector and injects clicks at the calibrated
 * target through ClickAccessibilityService. It never decides which profile is active.
 */
class CaptureService : Service() {

    private var mediaProjection: MediaProjection? = null
    private var imageReader: ImageReader? = null
    private var virtualDisplay: VirtualDisplay? = null
    private val detector = Detector()
    private val mainHandler = Handler(Looper.getMainLooper())

    private var singleFrameMode = false
    private var frameDelivered = false
    private var mismatchHandled = false
    private var destroying = false
    private var pendingCalibrationFrame = false
    private var calibrationTimeout: Runnable? = null
    private var lastNoAccessibilityToastAt = 0L
    private var screenWidth = 0
    private var screenHeight = 0
    private var densityDpi = 0

    companion object {
        private const val TAG = "CaptureService"
        const val CHANNEL_CAPTURE = "cue_capture"
        private const val NOTIFICATION_ID = 1

        const val EXTRA_RESULT_CODE = "result_code"
        const val EXTRA_RESULT_DATA = "result_data"
        const val EXTRA_SINGLE_FRAME = "single_frame"

        const val ACTION_STOP_CAPTURE = "com.mingsiamz.cue.action.STOP_CAPTURE"
        const val ACTION_REQUEST_CALIBRATION_FRAME = "com.mingsiamz.cue.action.REQUEST_CALIBRATION_FRAME"
    }

    override fun onCreate() {
        super.onCreate()
        ensureChannel()
    }

    private fun ensureChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val manager = getSystemService(NotificationManager::class.java)
            if (manager.getNotificationChannel(CHANNEL_CAPTURE) == null) {
                manager.createNotificationChannel(
                    NotificationChannel(CHANNEL_CAPTURE, "屏幕捕获", NotificationManager.IMPORTANCE_LOW).apply {
                        description = "整屏捕获运行中"
                        setShowBadge(false)
                    }
                )
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP_CAPTURE -> {
                CueRuntime.stopCapture()
                stopSelf()
                return START_NOT_STICKY
            }
            ACTION_REQUEST_CALIBRATION_FRAME -> {
                beginCalibrationFrameRequest()
                return START_NOT_STICKY
            }
        }

        singleFrameMode = intent?.getBooleanExtra(EXTRA_SINGLE_FRAME, false) ?: false
        if (intent == null) {
            stopSelf()
            return START_NOT_STICKY
        }

        startForegroundCompat(buildNotification())

        val resultCode = intent.getIntExtra(EXTRA_RESULT_CODE, Activity.RESULT_CANCELED)
        val resultData: Intent? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            intent.getParcelableExtra(EXTRA_RESULT_DATA, Intent::class.java)
        } else {
            @Suppress("DEPRECATION")
            intent.getParcelableExtra(EXTRA_RESULT_DATA)
        }
        if (resultCode != Activity.RESULT_OK || resultData == null) {
            Log.e(TAG, "Invalid MediaProjection token: resultCode=$resultCode")
            failStart("屏幕捕获授权无效，请重试")
            return START_NOT_STICKY
        }

        val manager = getSystemService(MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        val projection = try {
            manager.getMediaProjection(resultCode, resultData)
        } catch (e: Exception) {
            Log.e(TAG, "getMediaProjection failed", e)
            null
        }
        if (projection == null) {
            failStart("无法启动屏幕捕获，请重试")
            return START_NOT_STICKY
        }
        mediaProjection = projection

        // Android 14+ requires a callback registered before a virtual display is created.
        projection.registerCallback(object : MediaProjection.Callback() {
            override fun onStop() {
                if (!destroying) {
                    mainHandler.post { stopSelf() }
                }
            }
        }, mainHandler)

        val windowManager = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val bounds = windowManager.currentWindowMetrics.bounds
            screenWidth = bounds.width()
            screenHeight = bounds.height()
        } else {
            val metrics = DisplayMetrics()
            @Suppress("DEPRECATION")
            windowManager.defaultDisplay.getRealMetrics(metrics)
            screenWidth = metrics.widthPixels
            screenHeight = metrics.heightPixels
        }
        densityDpi = resources.displayMetrics.densityDpi.takeIf { it > 0 } ?: DisplayMetrics.DENSITY_DEFAULT

        val reader = createImageReader()
        if (reader == null) {
            failStart("无法创建屏幕捕获缓冲区，请重试")
            return START_NOT_STICKY
        }
        imageReader = reader
        reader.setOnImageAvailableListener({ r -> onImageAvailable(r) }, mainHandler)

        val display = try {
            projection.createVirtualDisplay(
                "CueCapture",
                screenWidth,
                screenHeight,
                densityDpi,
                DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
                reader.surface,
                null,
                null
            )
        } catch (e: Exception) {
            Log.e(TAG, "createVirtualDisplay failed", e)
            null
        }
        if (display == null) {
            failStart("无法创建整屏捕获，请重试")
            return START_NOT_STICKY
        }
        virtualDisplay = display
        return START_NOT_STICKY
    }

    private fun createImageReader(): ImageReader? {
        if (screenWidth <= 0 || screenHeight <= 0) return null
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            try {
                return ImageReader.newInstance(screenWidth, screenHeight, ImageFormat.FLEX_RGBA_8888, 2)
            } catch (e: Exception) {
                Log.w(TAG, "FLEX_RGBA_8888 unavailable, falling back", e)
            }
        }
        return try {
            ImageReader.newInstance(screenWidth, screenHeight, PixelFormat.RGBA_8888, 2)
        } catch (e: Exception) {
            Log.e(TAG, "Cannot create ImageReader", e)
            null
        }
    }

    private fun startForegroundCompat(notification: Notification) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION)
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    private fun failStart(message: String) {
        if (singleFrameMode) {
            CueRuntime.cancelCalibrationFromOverlay(message)
        } else {
            CueRuntime.showToast(applicationContext, message)
            CueRuntime.requireSession().onCaptureServiceStopped()
        }
        stopSelf()
    }

    private fun onImageAvailable(reader: ImageReader) {
        val image = try {
            reader.acquireLatestImage()
        } catch (e: Exception) {
            Log.e(TAG, "acquireLatestImage failed", e)
            null
        } ?: return
        val bitmap = try {
            image.use { imageToBitmap(it) }
        } catch (e: Exception) {
            Log.e(TAG, "imageToBitmap failed", e)
            null
        } ?: return

        if (bitmap.width != screenWidth || bitmap.height != screenHeight) {
            bitmap.recycle()
            handleSizeMismatch()
            return
        }

        if (singleFrameMode) {
            if (frameDelivered) {
                bitmap.recycle()
                return
            }
            frameDelivered = true
            imageReader?.setOnImageAvailableListener(null, null)
            CueRuntime.onCalibrationFrame(bitmap)
            mainHandler.post { stopSelf() }
            return
        }

        val session = CueRuntime.requireSession()
        if (session.isCalibrating) {
            // Detection is paused; keep its edge state clean for when capture resumes.
            detector.reset()
            if (pendingCalibrationFrame) {
                pendingCalibrationFrame = false
                clearCalibrationTimeout()
                CueRuntime.onCalibrationFrame(bitmap)
            } else {
                bitmap.recycle()
            }
            return
        }
        if (session.captureState != CaptureState.RUNNING || session.isDetectionPaused) {
            detector.reset()
            bitmap.recycle()
            return
        }

        val profile = session.activeProfile
        if (profile == null) {
            detector.reset()
            bitmap.recycle()
            return
        }
        detector.configure(profile.detectorConfig, screenWidth, screenHeight)
        val result = detector.detect(bitmap, SystemClock.uptimeMillis())
        bitmap.recycle()

        if (result.triggered) {
            val target = CueRuntime.requireSession().activeProfile?.clickTarget
            if (target == null || !target.hasValidTarget()) {
                CueRuntime.showToast(applicationContext, "当前标定状态没有有效的点击目标")
                return
            }
            val dispatched = CueRuntime.performClickAt(target.x, target.y)
            if (!dispatched) {
                val now = SystemClock.uptimeMillis()
                if (now - lastNoAccessibilityToastAt > 3000) {
                    lastNoAccessibilityToastAt = now
                    CueRuntime.showToast(applicationContext, "无障碍服务未开启，无法模拟点击")
                }
            }
        }
    }

    private fun handleSizeMismatch() {
        if (mismatchHandled) return
        mismatchHandled = true
        val message = "当前授权仅捕获了单个应用，请重新授权并选择「整个屏幕」"
        if (singleFrameMode) {
            CueRuntime.cancelCalibrationFromOverlay(message)
            stopSelf()
        } else {
            CueRuntime.showToast(applicationContext, message)
            CueRuntime.stopCapture()
            stopSelf()
        }
    }

    private fun beginCalibrationFrameRequest() {
        val session = CueRuntime.requireSession()
        if (session.captureState != CaptureState.RUNNING || !session.isCalibrating) return
        pendingCalibrationFrame = true
        clearCalibrationTimeout()
        val timeout = Runnable {
            if (pendingCalibrationFrame) {
                pendingCalibrationFrame = false
                CueRuntime.cancelCalibrationFromOverlay("无法读取当前屏幕画面，请重试")
            }
        }
        calibrationTimeout = timeout
        mainHandler.postDelayed(timeout, 3000)
    }

    private fun clearCalibrationTimeout() {
        calibrationTimeout?.let { mainHandler.removeCallbacks(it) }
        calibrationTimeout = null
    }

    override fun onDestroy() {
        destroying = true
        clearCalibrationTimeout()
        pendingCalibrationFrame = false
        try {
            imageReader?.setOnImageAvailableListener(null, null)
        } catch (_: Exception) {
        }
        try {
            virtualDisplay?.release()
        } catch (_: Exception) {
        }
        virtualDisplay = null
        try {
            imageReader?.close()
        } catch (_: Exception) {
        }
        imageReader = null
        val projection = mediaProjection
        mediaProjection = null
        try {
            projection?.stop()
        } catch (_: Exception) {
        }
        if (!singleFrameMode) {
            val session = runCatching { CueRuntime.requireSession() }.getOrNull()
            if (session != null && session.captureState == CaptureState.RUNNING) {
                session.onCaptureServiceStopped()
            }
        }
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun imageToBitmap(image: Image): Bitmap? {
        return try {
            val width = image.width
            val height = image.height
            val planes = image.planes
            if (planes.isEmpty()) return null
            val plane = planes[0]
            val buffer = plane.buffer
            val rowStride = plane.rowStride
            val pixelStride = plane.pixelStride
            buffer.rewind()
            val bytes = ByteArray(buffer.remaining())
            buffer.get(bytes)
            val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
            val pixels = IntArray(width * height)
            if (pixelStride == 4) {
                for (y in 0 until height) {
                    val rowOffset = y * rowStride
                    for (x in 0 until width) {
                        val offset = rowOffset + x * 4
                        if (offset + 3 < bytes.size) {
                            val a = bytes[offset + 3].toInt() and 0xFF
                            val r = bytes[offset + 2].toInt() and 0xFF
                            val g = bytes[offset + 1].toInt() and 0xFF
                            val b = bytes[offset].toInt() and 0xFF
                            pixels[y * width + x] = (a shl 24) or (r shl 16) or (g shl 8) or b
                        }
                    }
                }
            } else {
                for (y in 0 until height) {
                    for (x in 0 until width) {
                        val offset = y * rowStride + x * pixelStride
                        if (offset + 3 < bytes.size) {
                            val a = bytes[offset + 3].toInt() and 0xFF
                            val r = bytes[offset + 2].toInt() and 0xFF
                            val g = bytes[offset + 1].toInt() and 0xFF
                            val b = bytes[offset].toInt() and 0xFF
                            pixels[y * width + x] = (a shl 24) or (r shl 16) or (g shl 8) or b
                        }
                    }
                }
            }
            bitmap.setPixels(pixels, 0, width, 0, 0, width, height)
            bitmap
        } catch (e: Exception) {
            Log.e(TAG, "imageToBitmap error", e)
            null
        }
    }

    private fun buildNotification(): Notification {
        ensureChannel()
        val stopIntent = Intent(this, CaptureService::class.java).setAction(ACTION_STOP_CAPTURE)
        val stopPending = PendingIntent.getService(
            this,
            1001,
            stopIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val openIntent = Intent(this, MainActivity::class.java)
        val openPending = PendingIntent.getActivity(
            this,
            1002,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        return Notification.Builder(this, CHANNEL_CAPTURE)
            .setContentTitle("Cue")
            .setContentText(if (singleFrameMode) "正在截取标定画面..." else "整屏检测中，点击可查看")
            .setSmallIcon(android.R.drawable.ic_menu_view)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(openPending)
            .addAction(android.R.drawable.ic_media_pause, "停止捕获", stopPending)
            .build()
    }
}
