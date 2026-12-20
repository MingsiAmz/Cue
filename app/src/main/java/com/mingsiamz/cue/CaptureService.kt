package com.mingsiamz.cue

import android.app.*
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import com.mingsiamz.cue.accessibility.ClickAccessibilityService
import com.mingsiamz.cue.config.ClickTarget
import com.mingsiamz.cue.config.ConfigRepository
import com.mingsiamz.cue.config.DetectorConfig
import android.graphics.Bitmap
import android.graphics.ImageFormat
import android.hardware.display.DisplayManager
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.util.Log
import android.view.WindowManager
import androidx.localbroadcastmanager.content.LocalBroadcastManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class CaptureService : Service() {

    private var mediaProjection: MediaProjection? = null
    private var mediaProjectionNonNull: MediaProjection? = null
    private var imageReader: ImageReader? = null
    private var virtualDisplay: android.hardware.display.VirtualDisplay? = null
    private val detector = Detector()
    private val TAG = "CaptureService"
    private var calibrationMode = false
    private var configJob: Job? = null
    private val configScope = CoroutineScope(Dispatchers.IO)
    private val mainHandler = Handler(Looper.getMainLooper())

    companion object {
        const val EXTRA_RESULT_CODE = "result_code"
        const val EXTRA_RESULT_DATA = "result_data"
        const val EXTRA_CALIBRATION_MODE = "calibration_mode"
        const val ACTION_CALIBRATION_SCREENSHOT = "com.mingsiamz.cue.CALIBRATION_SCREENSHOT"
        const val EXTRA_CALIBRATION_BITMAP = "calibration_bitmap"
        
        // Broadcast actions for capture status
        const val ACTION_CAPTURE_STARTED = "com.mingsiamz.cue.CAPTURE_STARTED"
        const val ACTION_CAPTURE_STOPPED = "com.mingsiamz.cue.CAPTURE_STOPPED"
        
        private const val CHANNEL_ID = "cue_capture"
        private const val NOTIFICATION_ID = 1
    }

    override fun onCreate() {
        super.onCreate()
        val manager = getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL_ID, "Cue", NotificationManager.IMPORTANCE_LOW)
        )
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val notification = buildNotification()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            startForeground(
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }

        val resultCode = intent?.getIntExtra(EXTRA_RESULT_CODE, Activity.RESULT_CANCELED) ?: Activity.RESULT_CANCELED
        val resultData = intent?.getParcelableExtra<Intent>(EXTRA_RESULT_DATA)
        calibrationMode = intent?.getBooleanExtra(EXTRA_CALIBRATION_MODE, false) ?: false

        if (resultData == null || resultCode != Activity.RESULT_OK) {
            Log.e(TAG, "Invalid MediaProjection data: resultCode=$resultCode, data=$resultData")
            stopSelf()
            return START_NOT_STICKY
        }

        val manager = getSystemService(MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        mediaProjection = manager.getMediaProjection(resultCode, resultData)

        if (mediaProjection == null) {
            Log.e(TAG, "Failed to get MediaProjection")
            stopSelf()
            return START_NOT_STICKY
        }

        // Register MediaProjection callback BEFORE creating virtual display
        // Required by Android 14+ (API 34): "Must register a callback before starting capture"
        val projection = mediaProjection!!
        projection.registerCallback(object : MediaProjection.Callback() {
            override fun onStop() {
                super.onStop()
                Log.d(TAG, "MediaProjection stopped")
                mainHandler.post { stopSelf() }
            }
        }, mainHandler)

        // Store non-null reference for later use
        mediaProjectionNonNull = projection

        val winManager = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        val display = android.util.DisplayMetrics()
        // Use getRealMetrics for API 30+ to avoid deprecated API
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            winManager.currentWindowMetrics.getBounds().let { bounds ->
                display.widthPixels = bounds.width()
                display.heightPixels = bounds.height()
            }
            // Get density DPI - WindowMetrics.getWindowContext() requires API 31+
            // Fallback to 160 (mdpi) if not available
            display.densityDpi = 160
        } else {
            @Suppress("DEPRECATION")
            winManager.defaultDisplay.getMetrics(display)
        }
        val width = display.widthPixels
        val height = display.heightPixels
        val dpi = if (display.densityDpi > 0) display.densityDpi else 160 // Fallback to 160 (mdpi)

        Log.d(TAG, "Screen size: ${width}x${height}, dpi: $dpi (densityDpi: ${display.densityDpi})")

        // Try FLEX_RGBA_8888 first, fall back to RGBA_8888
        var reader: ImageReader? = null
        try {
            reader = ImageReader.newInstance(width, height, ImageFormat.FLEX_RGBA_8888, 2)
        } catch (e: Exception) {
            Log.w(TAG, "FLEX_RGBA_8888 not supported, falling back to RGBA_8888", e)
            try {
                reader = ImageReader.newInstance(width, height, 0x1, 2) // ImageFormat.RGBA_8888 = 1
            } catch (e2: Exception) {
                Log.e(TAG, "Failed to create ImageReader", e2)
                stopSelf()
                return START_NOT_STICKY
            }
        }
        imageReader = reader
        Log.d(TAG, "ImageReader created successfully, launching config load...")

        // Send capture started broadcast
        if (!calibrationMode) {
            sendCaptureStatusBroadcast(true)
        }

        // Load config from DataStore
        configJob = configScope.launch {
            val repo = ConfigRepository(this@CaptureService)
            val config = repo.getDetectorConfig()
            val clickTarget = repo.getClickTarget()

            Log.d(TAG, "Config loaded: hasValidRoi=${config.hasValidRoi()}, clickTarget=${clickTarget.x},${clickTarget.y}")
            withContext(Dispatchers.Main) {
                applyConfig(config, clickTarget, width, height, dpi, mediaProjectionNonNull!!)
            }
        }

        return START_STICKY
    }

    private fun applyConfig(config: DetectorConfig, clickTarget: ClickTarget, width: Int, height: Int, dpi: Int, projection: MediaProjection) {
        Log.d(TAG, "applyConfig called: width=$width, height=$height, dpi=$dpi, projection=$projection")
        try {
            if (config.hasValidRoi()) {
                detector.roiLeft = config.roiLeft
                detector.roiTop = config.roiTop
                detector.roiRight = config.roiRight
                detector.roiBottom = config.roiBottom
            } else {
                detector.roiLeft = 0
                detector.roiTop = 0
                detector.roiRight = width
                detector.roiBottom = height
            }
            detector.hMin = config.hsvRange.hMin
            detector.hMax = config.hsvRange.hMax
            detector.sMin = config.hsvRange.sMin
            detector.sMax = config.hsvRange.sMax
            detector.vMin = config.hsvRange.vMin
            detector.vMax = config.hsvRange.vMax
            detector.cooldownMs = config.cooldownMs

            Log.d(TAG, "Detector config applied: roi=${detector.roiLeft}-${detector.roiRight},${detector.roiTop}-${detector.roiBottom}, hsv=[${detector.hMin},${detector.hMax}],[${detector.sMin},${detector.sMax}],[${detector.vMin},${detector.vMax}]")
        } catch (e: Exception) {
            Log.e(TAG, "Error applying config", e)
        }

        if (calibrationMode) {
            // In calibration mode, capture ONE frame and broadcast it via LocalBroadcastManager
            var calibrationListenerSet = false
            imageReader?.setOnImageAvailableListener({ reader ->
                // Only process the first image
                if (calibrationListenerSet) return@setOnImageAvailableListener
                calibrationListenerSet = true
                
                reader.acquireLatestImage()?.use { img ->
                    val bitmap = imageToBitmap(img) ?: return@use
                    val broadcastIntent = Intent(ACTION_CALIBRATION_SCREENSHOT).apply {
                        putExtra(EXTRA_CALIBRATION_BITMAP, bitmap)
                    }
                    Log.d(TAG, "Sending calibration screenshot broadcast via LocalBroadcastManager, bitmap=${bitmap.width}x${bitmap.height}")
                    LocalBroadcastManager.getInstance(this@CaptureService).sendBroadcast(broadcastIntent)
                    // Remove listener to prevent further callbacks
                    imageReader?.setOnImageAvailableListener(null, null)
                    // Stop after a short delay to allow broadcast delivery
                    mainHandler.postDelayed({ stopSelf() }, 1000)
                }
            }, mainHandler)
        } else {
            // Normal detection mode - use a handler to avoid blocking the image reader thread
            imageReader?.setOnImageAvailableListener({ reader ->
                try {
                    reader.acquireLatestImage()?.use { img ->
                        try {
                            val bitmap = imageToBitmap(img) ?: return@use
                            val result = detector.detect(bitmap)
                            if (result.triggered) {
                                // Get click target from DataStore
                                configScope.launch {
                                    val repo = ConfigRepository(this@CaptureService)
                                    val clickTarget = repo.getClickTarget()
                                    if (clickTarget.hasValidTarget()) {
                                        Log.d(TAG, "Triggered at detection (${result.cx}, ${result.cy}), sending click to (${clickTarget.x}, ${clickTarget.y})")
                                        sendClickBroadcast(clickTarget.x, clickTarget.y)
                                    } else {
                                        Log.w(TAG, "Detection triggered but no valid click target configured")
                                    }
                                }
                            }
                        } catch (e: Exception) {
                            Log.e(TAG, "Error processing image", e)
                        }
                    }
                } catch (e: Exception) {
                    Log.e(TAG, "Error acquiring image", e)
                }
            }, mainHandler)
        }

        Log.d(TAG, "Creating virtual display: width=$width, height=$height, dpi=$dpi")
        virtualDisplay = projection.createVirtualDisplay(
            "CueDisplay",
            width,
            height,
            dpi,
            DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
            imageReader!!.surface,
            null,
            null
        )
        Log.d(TAG, "Virtual display created: ${virtualDisplay != null}")
    }

    override fun onDestroy() {
        configJob?.cancel()
        virtualDisplay?.release()
        virtualDisplay = null
        imageReader?.setOnImageAvailableListener(null, null)
        imageReader?.close()
        imageReader = null
        mediaProjection?.stop()
        mediaProjection = null
        mediaProjectionNonNull = null
        
        // Send capture stopped broadcast
        if (!calibrationMode) {
            sendCaptureStatusBroadcast(false)
        }
        
        super.onDestroy()
    }

    override fun onBind(p0: Intent?): IBinder? = null

    private fun imageToBitmap(image: android.media.Image): Bitmap? {
        return try {
            val width = image.width
            val height = image.height
            val planes = image.planes
            if (planes.isEmpty()) {
                Log.e(TAG, "Image has no planes")
                return null
            }

            // Handle different image formats
            val buffer = planes[0].buffer
            val rowStride = planes[0].rowStride
            val pixelStride = planes[0].pixelStride

            buffer.rewind()
            val bytes = ByteArray(buffer.remaining())
            buffer.get(bytes)

            val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
            val pixels = IntArray(width * height)

            // RGBA_8888 or FLEX_RGBA_8888 format
            if (pixelStride == 4) {
                for (y in 0 until height) {
                    val rowOffset = y * rowStride
                    for (x in 0 until width) {
                        val offset = rowOffset + x * 4
                        if (offset + 3 < bytes.size) {
                            val a = bytes[offset + 3].toInt() and 0xFF
                            val r = bytes[offset + 2].toInt() and 0xFF
                            val g = bytes[offset + 1].toInt() and 0xFF
                            val b = bytes[offset + 0].toInt() and 0xFF
                            pixels[y * width + x] = (a shl 24) or (r shl 16) or (g shl 8) or b
                        }
                    }
                }
            } else {
                // Fallback for other pixel strides
                Log.w(TAG, "Unexpected pixelStride: $pixelStride, using fallback")
                for (y in 0 until height) {
                    for (x in 0 until width) {
                        val offset = y * rowStride + x * pixelStride
                        if (offset + 3 < bytes.size) {
                            val a = bytes[offset + 3].toInt() and 0xFF
                            val r = bytes[offset + 2].toInt() and 0xFF
                            val g = bytes[offset + 1].toInt() and 0xFF
                            val b = bytes[offset + 0].toInt() and 0xFF
                            pixels[y * width + x] = (a shl 24) or (r shl 16) or (g shl 8) or b
                        }
                    }
                }
            }

            bitmap.setPixels(pixels, 0, width, 0, 0, width, height)
            bitmap
        } catch (e: Exception) {
            Log.e(TAG, "Failed to convert image to bitmap", e)
            null
        }
    }

    private fun sendClickBroadcast(x: Float, y: Float) {
        val intent = Intent(ClickAccessibilityService.ACTION_DO_CLICK).apply {
            putExtra(ClickAccessibilityService.EXTRA_CLICK_X, x)
            putExtra(ClickAccessibilityService.EXTRA_CLICK_Y, y)
        }
        intent.setPackage(packageName)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            intent.addFlags(Intent.FLAG_RECEIVER_REGISTERED_ONLY)
        } else {
            intent.addFlags(Intent.FLAG_RECEIVER_REGISTERED_ONLY)
        }
        sendBroadcast(intent)
    }

    private fun sendCaptureStatusBroadcast(running: Boolean) {
        val intent = Intent(if (running) ACTION_CAPTURE_STARTED else ACTION_CAPTURE_STOPPED)
        intent.setPackage(packageName)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            intent.addFlags(Intent.FLAG_RECEIVER_REGISTERED_ONLY)
        }
        sendBroadcast(intent)
        Log.d(TAG, "Sent capture status broadcast: running=$running")
    }

    private fun buildNotification(): Notification {
        val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "Cue capture service",
                NotificationManager.IMPORTANCE_LOW
            )
            manager.createNotificationChannel(channel)
        }
        return Notification.Builder(this, CHANNEL_ID)
            .setContentTitle("Cue running")
            .setContentText(if (calibrationMode) "标定截图中..." else "自动点击运行中")
            .setSmallIcon(android.R.drawable.ic_menu_view)
            .setOngoing(true)
            .build()
    }
}
