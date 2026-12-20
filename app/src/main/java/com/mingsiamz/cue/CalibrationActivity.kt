package com.mingsiamz.cue

import android.app.Activity
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Bitmap
import androidx.localbroadcastmanager.content.LocalBroadcastManager
import android.graphics.Point
import android.graphics.PointF
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.util.Log
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.ImageView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.widget.AppCompatButton
import androidx.appcompat.widget.AppCompatImageView
import androidx.appcompat.widget.AppCompatTextView
import androidx.core.content.ContextCompat
import com.google.android.material.button.MaterialButton
import com.mingsiamz.cue.config.CalibrationProfile
import com.mingsiamz.cue.config.CalibrationProfileRepository
import com.mingsiamz.cue.config.ClickTarget
import com.mingsiamz.cue.config.ConfigRepository
import com.mingsiamz.cue.config.DetectorConfig
import com.mingsiamz.cue.config.HSVRange
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Locale

/**
 * Calibration Activity - Step-by-step calibration wizard with profile management.
 * 
 * Steps:
 * 1. Capture screen screenshot
 * 2. Select ROI (Region of Interest) by dragging
 * 3. Pick target color (HSV range) by tapping
 * 4. Set click target by tapping
 * 5. Save as named profile or update existing
 */
class CalibrationActivity : AppCompatActivity() {

    private lateinit var mediaProjectionManager: MediaProjectionManager
    private lateinit var configRepository: ConfigRepository
    private lateinit var profileRepository: CalibrationProfileRepository

    private var currentStep = CalibrationStep.CAPTURE
    private var screenshot: Bitmap? = null
    private var roiStart: Point? = null
    private var roiEnd: Point? = null
    private var hsvRange: HSVRange? = null
    private var clickTarget: PointF? = null

    // Profile management
    private var editingProfileId: String? = null
    private var isNewProfile = false

    private lateinit var captureContainer: View
    private lateinit var roiContainer: View
    private lateinit var hsvContainer: View
    private lateinit var clickTargetContainer: View
    private lateinit var doneContainer: View

    private lateinit var ivRoiScreenshot: AppCompatImageView
    private lateinit var ivHsvScreenshot: AppCompatImageView
    private lateinit var ivClickScreenshot: AppCompatImageView

    private var displayScale = 1f
    private var imageOffsetX = 0f
    private var imageOffsetY = 0f

    private val captureLauncher = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        isCapturing = false
        updateCaptureButton()
        Log.d("CalibrationActivity", "Capture launcher callback: resultCode=${result.resultCode}, data=${result.data != null}")
        try {
            if (result.data != null && result.resultCode == Activity.RESULT_OK) {
                val serviceIntent = Intent(this, CaptureService::class.java).apply {
                    putExtra(CaptureService.EXTRA_RESULT_CODE, result.resultCode)
                    putExtra(CaptureService.EXTRA_RESULT_DATA, result.data)
                    putExtra("calibration_mode", true)
                }
                startForegroundService(serviceIntent)
                Log.d("CalibrationActivity", "Started CaptureService for calibration")
            } else {
                showToast("需要屏幕捕获权限才能标定")
                Log.w("CalibrationActivity", "User denied MediaProjection permission")
            }
        } catch (e: Exception) {
            Log.e("CalibrationActivity", "Error in capture launcher", e)
            showToast("启动截图失败: ${e.message}")
        }
    }

    private var isCapturing = false
    private val screenshotReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            Log.d("CalibrationActivity", "LocalBroadcastReceiver onReceive: action=${intent?.action}, hasBitmap=${intent?.hasExtra(EXTRA_CALIBRATION_BITMAP)}")
            if (intent?.action != ACTION_CALIBRATION_SCREENSHOT) return
            val bitmap = intent.getParcelableExtra<Bitmap>(EXTRA_CALIBRATION_BITMAP)
            bitmap?.let {
                screenshot = it
                Log.d("CalibrationActivity", "Received screenshot: ${bitmap.width}x${bitmap.height}")
                showStep(CalibrationStep.ROI)
            } ?: run {
                Log.w("CalibrationActivity", "Received broadcast but bitmap is null")
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_calibration)

        // Register screenshot receiver using LocalBroadcastManager (more reliable for in-app)
        val filter = IntentFilter(ACTION_CALIBRATION_SCREENSHOT)
        LocalBroadcastManager.getInstance(this).registerReceiver(screenshotReceiver, filter)

        mediaProjectionManager = getSystemService(MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        configRepository = ConfigRepository(this)
        profileRepository = CalibrationProfileRepository(this)

        // Check if editing existing profile
        editingProfileId = intent.getStringExtra("profile_id")
        isNewProfile = intent.getBooleanExtra("new_profile", false)

        captureContainer = findViewById(R.id.container_capture)
        roiContainer = findViewById(R.id.container_roi)
        hsvContainer = findViewById(R.id.container_hsv)
        clickTargetContainer = findViewById(R.id.container_click_target)
        doneContainer = findViewById(R.id.container_done)

        ivRoiScreenshot = findViewById(R.id.iv_roi_screenshot)
        ivHsvScreenshot = findViewById(R.id.iv_hsv_screenshot)
        ivClickScreenshot = findViewById(R.id.iv_click_screenshot)

        setupClickListeners()
        
        // If editing existing profile, load its data
        if (editingProfileId != null) {
            loadProfileForEditing(editingProfileId!!)
        } else {
            showStep(CalibrationStep.CAPTURE)
        }
    }

    private fun loadProfileForEditing(profileId: String) {
        val profile = profileRepository.getProfileById(profileId)
        if (profile != null) {
            // Pre-fill with existing profile data
            val config = profile.detectorConfig
            if (config.hasValidRoi()) {
                roiStart = Point(config.roiLeft, config.roiTop)
                roiEnd = Point(config.roiRight, config.roiBottom)
            }
            hsvRange = config.hsvRange
            clickTarget = PointF(profile.clickTarget.x, profile.clickTarget.y)
            
            // We still need a screenshot for visual editing
            // Show capture step but with profile info
            updateProfileInfoDisplay(profile)
        }
        showStep(CalibrationStep.CAPTURE)
    }

    private fun updateProfileInfoDisplay(profile: CalibrationProfile) {
        val tvTitle = findViewById<TextView>(R.id.tv_calibration_title)
        val tvSubtitle = findViewById<TextView>(R.id.tv_calibration_subtitle)
        val sdf = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault())
        tvTitle.text = "编辑配置: ${profile.name}"
        tvSubtitle.text = "创建于 ${sdf.format(profile.createdAt)} · 更新于 ${sdf.format(profile.updatedAt)}"
    }

    override fun onDestroy() {
        super.onDestroy()
        try {
            LocalBroadcastManager.getInstance(this).unregisterReceiver(screenshotReceiver)
        } catch (e: Exception) {
            // Already unregistered
        }
    }

    private fun setupClickListeners() {
        // Capture step
        findViewById<AppCompatButton>(R.id.btn_capture).setOnClickListener {
            Log.d("CalibrationActivity", "Capture button clicked")
            if (!Settings.canDrawOverlays(this)) {
                showToast("请先开启悬浮窗权限")
                return@setOnClickListener
            }
            isCapturing = true
            updateCaptureButton()
            val intent = mediaProjectionManager.createScreenCaptureIntent()
            Log.d("CalibrationActivity", "Launching capture intent")
            captureLauncher.launch(intent)
        }

        // ROI step
        ivRoiScreenshot.setOnTouchListener { v, event ->
            handleRoiTouch(event)
            true
        }
        findViewById<AppCompatButton>(R.id.btn_roi_back).setOnClickListener { showStep(CalibrationStep.CAPTURE) }
        findViewById<AppCompatButton>(R.id.btn_roi_confirm).setOnClickListener {
            if (roiStart != null && roiEnd != null) {
                showStep(CalibrationStep.HSV)
            }
        }

        // HSV step
        ivHsvScreenshot.setOnTouchListener { v, event ->
            handleHsvTouch(event)
            true
        }
        findViewById<AppCompatButton>(R.id.btn_hsv_back).setOnClickListener { showStep(CalibrationStep.ROI) }
        findViewById<AppCompatButton>(R.id.btn_hsv_confirm).setOnClickListener {
            if (hsvRange != null) {
                showStep(CalibrationStep.CLICK_TARGET)
            }
        }

        // Click target step
        ivClickScreenshot.setOnTouchListener { v, event ->
            handleClickTargetTouch(event)
            true
        }
        findViewById<AppCompatButton>(R.id.btn_click_back).setOnClickListener { showStep(CalibrationStep.HSV) }
        findViewById<AppCompatButton>(R.id.btn_click_confirm).setOnClickListener {
            if (clickTarget != null) {
                showStep(CalibrationStep.DONE)
            }
        }

        // Done step - Save options
        findViewById<AppCompatButton>(R.id.btn_done_retake).setOnClickListener { restartCalibration() }
        findViewById<AppCompatButton>(R.id.btn_done_save).setOnClickListener { showSaveOptionsDialog() }
    }

    private fun showSaveOptionsDialog() {
        val options = arrayOf(
            "更新当前配置${if (editingProfileId != null) " (${profileRepository.getProfileById(editingProfileId!!)?.name})" else ""}",
            "另存为新配置",
            "取消"
        )

        AlertDialog.Builder(this)
            .setTitle("保存标定配置")
            .setItems(options) { _, which ->
                when (which) {
                    0 -> saveProfile(updateExisting = true)
                    1 -> showCreateProfileNameDialog()
                    2 -> {} // Cancel
                }
            }
            .show()
    }

    private fun showCreateProfileNameDialog() {
        val input = EditText(this).apply {
            hint = getString(R.string.profile_name_hint)
            if (editingProfileId != null) {
                val existingProfile = profileRepository.getProfileById(editingProfileId!!)
                setText("${existingProfile?.name ?: "配置"} 副本")
                selectAll()
            }
        }

        AlertDialog.Builder(this)
            .setTitle("新建标定配置")
            .setView(input)
            .setPositiveButton("创建") { _, _ ->
                val name = input.text.toString().trim()
                if (name.isNotEmpty()) {
                    // Check for duplicate name
                    val profiles = profileRepository.getProfiles()
                    val nameExists = profiles.any { it.name == name && it.id != editingProfileId }
                    if (nameExists) {
                        showToast(getString(R.string.profile_name_exists))
                        showCreateProfileNameDialog()
                    } else {
                        saveProfile(updateExisting = false, customName = name)
                    }
                } else {
                    showToast("请输入配置名称")
                }
            }
            .setNegativeButton("取消", null)
            .show()
    }

    private fun saveProfile(updateExisting: Boolean, customName: String? = null) {
        roiStart?.let { start ->
            roiEnd?.let { end ->
                val currentRange = hsvRange
                clickTarget?.let { target ->
                    currentRange?.let { range: HSVRange ->
                        val config = DetectorConfig(
                            roiLeft = start.x,
                            roiTop = start.y,
                            roiRight = end.x,
                            roiBottom = end.y,
                            hsvRange = range,
                            cooldownMs = 1000L
                        )
                        val clickTargetObj = ClickTarget(target.x, target.y)

                        if (updateExisting && editingProfileId != null) {
                            // Update existing profile
                            val profile = profileRepository.getProfileById(editingProfileId!!)
                                ?.copyWithConfig(config, clickTargetObj)
                                ?.copy(name = customName ?: profileRepository.getProfileById(editingProfileId!!)?.name ?: "配置")
                            profile?.let {
                                profileRepository.updateProfile(it)
                                showToast("配置已更新")
                            }
                        } else {
                            // Create new profile
                            val newProfile = CalibrationProfile.createDefault(customName ?: "新配置")
                                .copyWithConfig(config, clickTargetObj)
                            profileRepository.addProfile(newProfile)
                            profileRepository.setActiveProfileId(newProfile.id)
                            showToast("新配置已保存并激活")
                        }
                        finish()
                    }
                }
            }
        }
    }

    private fun showStep(step: CalibrationStep) {
        Log.d("CalibrationActivity", "showStep: $step")
        currentStep = step
        captureContainer.visibility = if (step == CalibrationStep.CAPTURE) View.VISIBLE else View.GONE
        roiContainer.visibility = if (step == CalibrationStep.ROI) View.VISIBLE else View.GONE
        hsvContainer.visibility = if (step == CalibrationStep.HSV) View.VISIBLE else View.GONE
        clickTargetContainer.visibility = if (step == CalibrationStep.CLICK_TARGET) View.VISIBLE else View.GONE
        doneContainer.visibility = if (step == CalibrationStep.DONE) View.VISIBLE else View.GONE

        updateStepIndicator(step)

        when (step) {
            CalibrationStep.CAPTURE -> {}
            CalibrationStep.ROI -> displayScreenshotOnView(ivRoiScreenshot)
            CalibrationStep.HSV -> {
                displayScreenshotOnView(ivHsvScreenshot)
                drawRoiOverlay()
            }
            CalibrationStep.CLICK_TARGET -> {
                displayScreenshotOnView(ivClickScreenshot)
            }
            CalibrationStep.DONE -> {}
        }
    }

    private fun updateStepIndicator(step: CalibrationStep) {
        val steps = arrayOf(
            findViewById<TextView>(R.id.step1),
            findViewById<TextView>(R.id.step2),
            findViewById<TextView>(R.id.step3),
            findViewById<TextView>(R.id.step4)
        )
        for (i in steps.indices) {
            val tv = steps[i]
            tv.setBackgroundResource(if (i <= step.ordinal) R.drawable.step_active else R.drawable.step_inactive)
            tv.setTextColor(ContextCompat.getColor(this, if (i <= step.ordinal) R.color.on_primary else R.color.on_surface_variant))
        }
    }

    private fun updateCaptureButton() {
        val btn = findViewById<AppCompatButton>(R.id.btn_capture)
        btn.isEnabled = !isCapturing
        btn.text = if (isCapturing) "正在请求权限..." else "开始截图"
    }

    private fun displayScreenshotOnView(imageView: AppCompatImageView) {
        screenshot?.let { bitmap ->
            imageView.post {
                val viewWidth = imageView.width
                val viewHeight = imageView.height
                if (viewWidth > 0 && viewHeight > 0) {
                    val scaleX = viewWidth.toFloat() / bitmap.width
                    val scaleY = viewHeight.toFloat() / bitmap.height
                    displayScale = kotlin.math.min(scaleX, scaleY)
                    val scaledWidth = (bitmap.width * displayScale).toInt()
                    val scaledHeight = (bitmap.height * displayScale).toInt()
                    imageOffsetX = (viewWidth - scaledWidth) / 2f
                    imageOffsetY = (viewHeight - scaledHeight) / 2f

                    val scaledBitmap = Bitmap.createScaledBitmap(bitmap, scaledWidth, scaledHeight, true)
                    imageView.setImageBitmap(scaledBitmap)
                    imageView.scaleType = ImageView.ScaleType.MATRIX
                    val matrix = android.graphics.Matrix()
                    matrix.postTranslate(imageOffsetX, imageOffsetY)
                    imageView.imageMatrix = matrix
                }
            }
        }
    }

    private fun handleRoiTouch(event: android.view.MotionEvent): Boolean {
        when (event.action) {
            android.view.MotionEvent.ACTION_DOWN -> {
                val x = ((event.x - imageOffsetX) / displayScale).toInt()
                val y = ((event.y - imageOffsetY) / displayScale).toInt()
                roiStart = Point(x.coerceIn(0, screenshot?.width ?: 1 - 1), y.coerceIn(0, screenshot?.height ?: 1 - 1))
                roiEnd = null
                drawRoiOverlay()
            }
            android.view.MotionEvent.ACTION_MOVE -> {
                if (roiStart != null) {
                    val x = ((event.x - imageOffsetX) / displayScale).toInt()
                    val y = ((event.y - imageOffsetY) / displayScale).toInt()
                    roiEnd = Point(x.coerceIn(0, screenshot?.width ?: 1 - 1), y.coerceIn(0, screenshot?.height ?: 1 - 1))
                    drawRoiOverlay()
                }
            }
            android.view.MotionEvent.ACTION_UP -> {
                if (roiStart != null) {
                    val x = ((event.x - imageOffsetX) / displayScale).toInt()
                    val y = ((event.y - imageOffsetY) / displayScale).toInt()
                    roiEnd = Point(x.coerceIn(0, screenshot?.width ?: 1 - 1), y.coerceIn(0, screenshot?.height ?: 1 - 1))
                    drawRoiOverlay()
                    findViewById<AppCompatButton>(R.id.btn_roi_confirm).isEnabled = true
                }
            }
        }
        return true
    }

    private fun drawRoiOverlay() {
        screenshot?.let { bitmap ->
            roiStart?.let { start ->
                val overlay = Bitmap.createBitmap(bitmap.width, bitmap.height, Bitmap.Config.ARGB_8888)
                val canvas = android.graphics.Canvas(overlay)
                canvas.drawBitmap(bitmap, 0f, 0f, null)

                val paint = android.graphics.Paint()
                paint.isAntiAlias = true
                paint.style = android.graphics.Paint.Style.FILL
                paint.color = 0x804CAF50.toInt()

                val left = kotlin.math.min(start.x, roiEnd?.x ?: start.x)
                val top = kotlin.math.min(start.y, roiEnd?.y ?: start.y)
                val right = kotlin.math.max(start.x, roiEnd?.x ?: start.x)
                val bottom = kotlin.math.max(start.y, roiEnd?.y ?: start.y)

                canvas.drawRect(left.toFloat(), top.toFloat(), right.toFloat(), bottom.toFloat(), paint)

                paint.style = android.graphics.Paint.Style.STROKE
                paint.strokeWidth = 4f
                paint.color = 0xFF4CAF50.toInt()
                canvas.drawRect(left.toFloat(), top.toFloat(), right.toFloat(), bottom.toFloat(), paint)

                if (roiEnd == null) {
                    paint.style = android.graphics.Paint.Style.FILL
                    paint.color = 0xFF4CAF50.toInt()
                    canvas.drawCircle(start.x.toFloat(), start.y.toFloat(), 20f, paint)
                }

                val displayBitmap = Bitmap.createScaledBitmap(overlay,
                    (bitmap.width * displayScale).toInt(),
                    (bitmap.height * displayScale).toInt(), true)
                ivRoiScreenshot.setImageBitmap(displayBitmap)
                val matrix = android.graphics.Matrix()
                matrix.postTranslate(imageOffsetX, imageOffsetY)
                ivRoiScreenshot.imageMatrix = matrix
            }
        }
    }

    private fun handleHsvTouch(event: android.view.MotionEvent): Boolean {
        screenshot?.let { bitmap ->
            val x = ((event.x - imageOffsetX) / displayScale).toInt()
            val y = ((event.y - imageOffsetY) / displayScale).toInt()
            val clampedX = x.coerceIn(0, bitmap.width - 1)
            val clampedY = y.coerceIn(0, bitmap.height - 1)

            val color = bitmap.getPixel(clampedX, clampedY)
            val hsv = FloatArray(3)
            android.graphics.Color.colorToHSV(color, hsv)
            val newRange = HSVRange.fromColor(hsv[0], hsv[1], hsv[2])
            hsvRange = newRange

            // Update HSV info display
            val tvHsvInfo = findViewById<TextView>(R.id.tv_hsv_info)
            tvHsvInfo.text = "H: ${"%.0f".format(newRange.hMin)}-${"%.0f".format(newRange.hMax)} " +
                "S: ${"%.2f".format(newRange.sMin)}-${"%.2f".format(newRange.sMax)} " +
                "V: ${"%.2f".format(newRange.vMin)}-${"%.2f".format(newRange.vMax)}"

            // Generate and show preview mask
            generateAndShowMask()

            findViewById<AppCompatButton>(R.id.btn_hsv_confirm).isEnabled = true
        }
        return true
    }

    private fun generateAndShowMask() {
        screenshot?.let { bitmap ->
            roiStart?.let { start ->
                roiEnd?.let { end ->
                    val currentRange = hsvRange
                    currentRange?.let { range: HSVRange ->
                        val left = kotlin.math.min(start.x, end.x)
                        val top = kotlin.math.min(start.y, end.y)
                        val right = kotlin.math.max(start.x, end.x)
                        val bottom = kotlin.math.max(start.y, end.y)

                        val mask = Bitmap.createBitmap(bitmap.width, bitmap.height, Bitmap.Config.ARGB_8888)
                        val canvas = android.graphics.Canvas(mask)
                        val paint = android.graphics.Paint()
                        paint.isAntiAlias = true

                        for (y in top until bottom) {
                            for (x in left until right) {
                                val color = bitmap.getPixel(x, y)
                                val hsv = FloatArray(3)
                                android.graphics.Color.colorToHSV(color, hsv)
                                if (range.contains(hsv[0], hsv[1], hsv[2])) {
                                    paint.color = 0xFF00FF00.toInt()
                                } else {
                                    paint.color = 0x00000000.toInt()
                                }
                                canvas.drawPoint(x.toFloat(), y.toFloat(), paint)
                            }
                        }

                        val displayMask = Bitmap.createScaledBitmap(mask,
                            (bitmap.width * displayScale).toInt(),
                            (bitmap.height * displayScale).toInt(), true)
                        ivHsvScreenshot.setImageBitmap(displayMask)
                        val matrix = android.graphics.Matrix()
                        matrix.postTranslate(imageOffsetX, imageOffsetY)
                        ivHsvScreenshot.imageMatrix = matrix
                    }
                }
            }
        }
    }

    private fun handleClickTargetTouch(event: android.view.MotionEvent): Boolean {
        screenshot?.let { bitmap ->
            val x = (event.x - imageOffsetX) / displayScale
            val y = (event.y - imageOffsetY) / displayScale
            clickTarget = PointF(x, y)

            // Draw target marker
            val overlay = Bitmap.createBitmap(bitmap.width, bitmap.height, Bitmap.Config.ARGB_8888)
            val canvas = android.graphics.Canvas(overlay)
            canvas.drawBitmap(bitmap, 0f, 0f, null)

            val paint = android.graphics.Paint()
            paint.isAntiAlias = true
            paint.style = android.graphics.Paint.Style.FILL
            paint.color = 0xFFFF0000.toInt()
            canvas.drawCircle(x, y, 30f, paint)
            paint.style = android.graphics.Paint.Style.STROKE
            paint.strokeWidth = 6f
            paint.color = 0xFFFFFFFF.toInt()
            canvas.drawCircle(x, y, 30f, paint)

            val displayBitmap = Bitmap.createScaledBitmap(overlay,
                (bitmap.width * displayScale).toInt(),
                (bitmap.height * displayScale).toInt(), true)
            ivClickScreenshot.setImageBitmap(displayBitmap)
            val matrix = android.graphics.Matrix()
            matrix.postTranslate(imageOffsetX, imageOffsetY)
            ivClickScreenshot.imageMatrix = matrix

            findViewById<AppCompatButton>(R.id.btn_click_confirm).isEnabled = true
        }
        return true
    }

    private fun restartCalibration() {
        screenshot = null
        roiStart = null
        roiEnd = null
        hsvRange = null
        clickTarget = null
        findViewById<AppCompatButton>(R.id.btn_roi_confirm).isEnabled = false
        findViewById<AppCompatButton>(R.id.btn_hsv_confirm).isEnabled = false
        findViewById<AppCompatButton>(R.id.btn_click_confirm).isEnabled = false
        showStep(CalibrationStep.CAPTURE)
    }

    private fun showToast(message: String) {
        Toast.makeText(this, message, Toast.LENGTH_SHORT).show()
    }

    enum class CalibrationStep {
        CAPTURE, ROI, HSV, CLICK_TARGET, DONE
    }

    // Called from CaptureService via broadcast
    companion object {
        const val ACTION_CALIBRATION_SCREENSHOT = "com.mingsiamz.cue.CALIBRATION_SCREENSHOT"
        const val EXTRA_CALIBRATION_BITMAP = "calibration_bitmap"
    }
}
