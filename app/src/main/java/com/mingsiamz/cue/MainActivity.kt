package com.mingsiamz.cue

import android.accessibilityservice.AccessibilityServiceInfo
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import android.util.Log
import android.view.View
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.widget.AppCompatButton
import androidx.appcompat.widget.AppCompatTextView
import androidx.cardview.widget.CardView
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.google.android.material.button.MaterialButton
import com.google.android.material.card.MaterialCardView
import com.google.android.material.snackbar.Snackbar
import androidx.activity.result.ActivityResultLauncher
import com.mingsiamz.cue.config.CalibrationProfileRepository
import com.mingsiamz.cue.config.ConfigRepository

class MainActivity : AppCompatActivity() {

    private lateinit var mediaProjectionManager: MediaProjectionManager
    private lateinit var configRepository: ConfigRepository
    private lateinit var profileRepository: CalibrationProfileRepository
    private lateinit var mainView: View
    private var isCapturing = false
    private var isFloatingBallRunning = false

    // Permission request launchers
    private val notificationPermissionLauncher = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        Log.d("CueMain", "Notification permission granted: $granted")
        updateUI()
    }

    private val overlayPermissionLauncher = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        Log.d("CueMain", "Overlay permission result: ${result.resultCode}")
        updateUI()
    }

    private val captureLauncher: ActivityResultLauncher<Intent> = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        Log.d("CueMain", "MediaProjection callback: resultCode=${result.resultCode}, data=${result.data}")
        if (result.data != null && result.resultCode == Activity.RESULT_OK) {
            val serviceIntent = Intent(this, CaptureService::class.java).apply {
                putExtra(CaptureService.EXTRA_RESULT_CODE, result.resultCode)
                putExtra(CaptureService.EXTRA_RESULT_DATA, result.data)
            }
            startForegroundService(serviceIntent)
            Log.d("CueMain", "Started CaptureService foreground service")
            updateCaptureButton(true)
        } else {
            Log.d("CueMain", "User did not grant MediaProjection permission")
            updateCaptureButton(false)
            showSnackbarWithAction("需要屏幕捕获权限才能运行", "去授权") {
                val intent = mediaProjectionManager.createScreenCaptureIntent()
                captureLauncher.launch(intent)
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Log.d("CueMain", "MainActivity onCreate")

        mediaProjectionManager = getSystemService(MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        configRepository = ConfigRepository(this)
        profileRepository = CalibrationProfileRepository(this)

        setupUI()
        requestAllPermissions()
        updateUI()
        handleIntent(intent)
    }

    private fun requestAllPermissions() {
        // 1. Request notification permission (Android 13+)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (ContextCompat.checkSelfPermission(this, android.Manifest.permission.POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED
            ) {
                notificationPermissionLauncher.launch(android.Manifest.permission.POST_NOTIFICATIONS)
            }
        }

        // 2. Check overlay permission (SYSTEM_ALERT_WINDOW)
        if (!Settings.canDrawOverlays(this)) {
            val intent = Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION).apply {
                data = android.net.Uri.parse("package:$packageName")
            }
            overlayPermissionLauncher.launch(intent)
        }

        // 3. Accessibility service and battery optimization are handled via PermissionBottomSheet
        // as they require user action in Settings
    }

    override fun onResume() {
        super.onResume()
        // Re-check overlay permission when returning from settings
        if (!Settings.canDrawOverlays(this)) {
            // Don't auto-launch again to avoid spam, just update UI
        }
        updateUI()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIntent(intent)
    }

    private fun handleIntent(intent: Intent?) {
        intent?.action?.let { action ->
            when (action) {
                "com.mingsiamz.cue.action.TOGGLE_FLOATING_BALL" -> {
                    toggleFloatingBall()
                }
            }
        }
    }

    private fun setupUI() {
        Log.d("CueMain", "setupUI called")
        mainView = layoutInflater.inflate(R.layout.activity_main, null)
        setContentView(mainView)
        Log.d("CueMain", "Content view set, mainView: $mainView")

        // Start capture button
        val btnStartCapture = findViewById<MaterialButton>(R.id.btn_start_capture)
        btnStartCapture.setOnClickListener {
            val activeProfile = profileRepository.getActiveProfile()
            if (activeProfile == null || !activeProfile.detectorConfig.hasValidRoi()) {
                navigateToCalibration()
                return@setOnClickListener
            }
            Log.d("CueMain", "Start capture button clicked")
            // Ensure activity is brought to front so MediaProjection dialog appears on top
            val intent = mediaProjectionManager.createScreenCaptureIntent().apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT)
            }
            captureLauncher.launch(intent)
        }

        // Stop capture button
        val btnStopCapture = findViewById<MaterialButton>(R.id.btn_stop_capture)
        btnStopCapture.setOnClickListener {
            stopService(Intent(this, CaptureService::class.java))
            updateCaptureButton(false)
        }

        // Test Bar button
        val btnTestBar = findViewById<MaterialButton>(R.id.btn_test_bar)
        btnTestBar.setOnClickListener {
            Log.d("CueMain", "Test Bar button clicked")
            val intent = Intent(this, TestBarActivity::class.java)
            startActivity(intent)
        }

        // Test scene button
        val btnTestScene = findViewById<MaterialButton>(R.id.btn_test_scene)
        btnTestScene.setOnClickListener {
            Log.d("CueMain", "Test scene button clicked, starting TestGameActivity")
            val intent = Intent(this, TestGameActivity::class.java)
            startActivity(intent)
        }

        // Profiles button
        val btnProfiles = findViewById<MaterialButton>(R.id.btn_profiles)
        btnProfiles.setOnClickListener {
            val intent = Intent(this, ProfilesActivity::class.java)
            startActivity(intent)
        }

        // Recalibrate button
        val btnRecalibrate = findViewById<MaterialButton>(R.id.btn_recalibrate)
        btnRecalibrate.setOnClickListener { navigateToCalibration() }

        // Permission button (bottom sheet)
        val btnPermissions = findViewById<MaterialButton>(R.id.btn_permissions)
        btnPermissions.setOnClickListener {
            PermissionBottomSheet().show(supportFragmentManager, "PermissionBottomSheet")
        }

        // Go calibration button (in config status card)
        val btnGoCalibration = findViewById<MaterialButton>(R.id.btn_go_calibration)
        btnGoCalibration.setOnClickListener { navigateToCalibration() }

        // Change profile button (in active profile card)
        val btnChangeProfile = findViewById<MaterialButton>(R.id.btn_change_profile)
        btnChangeProfile.setOnClickListener {
            val intent = Intent(this, ProfilesActivity::class.java)
            startActivity(intent)
        }

        // Floating Ball button
        val btnFloatingBall = findViewById<MaterialButton>(R.id.btn_floating_ball)
        btnFloatingBall.setOnClickListener { toggleFloatingBall() }
    }

    private fun updateUI() {
        // Update active profile name
        val activeProfile = profileRepository.getActiveProfile()
        val tvActiveProfileName = findViewById<TextView>(R.id.tv_active_profile_name)
        tvActiveProfileName.text = activeProfile?.name ?: "默认配置"

        // Update config status
        val config = activeProfile?.detectorConfig ?: configRepository.getDetectorConfig()
        val configStatus = if (config.hasValidRoi() && config.hsvRange.hMax > config.hsvRange.hMin) "已配置" else "未配置"
        val tvConfigStatus = findViewById<TextView>(R.id.tv_config_status)
        tvConfigStatus.text = configStatus
        tvConfigStatus.setTextColor(if (configStatus == "已配置") 0xFF4CAF50.toInt() else 0xFFEF5350.toInt())

        // Update button states
        val btnStartCapture = findViewById<MaterialButton>(R.id.btn_start_capture)
        btnStartCapture.isEnabled = !isCapturing

        val btnStopCapture = findViewById<MaterialButton>(R.id.btn_stop_capture)
        btnStopCapture.isEnabled = isCapturing

        val tvRunningStatus = findViewById<TextView>(R.id.tv_running_status)
        tvRunningStatus.text = if (isCapturing) "🟢 捕获运行中" else "🔴 未运行"
        tvRunningStatus.setTextColor(if (isCapturing) 0xFF4CAF50.toInt() else 0xFF9E9E9E.toInt())

        // Update floating ball button
        val btnFloatingBall = findViewById<MaterialButton>(R.id.btn_floating_ball)
        btnFloatingBall.text = if (isFloatingBallRunning) "关闭悬浮球" else "打开悬浮球"
        btnFloatingBall.setIconResource(if (isFloatingBallRunning) R.drawable.ic_close else R.drawable.ic_cue_logo)
    }

    private fun updatePermissionCard(cardId: Int, enabled: Boolean) {
        val card = findViewById<MaterialCardView>(cardId)
        val statusView = card.findViewById<TextView>(R.id.tv_permission_status)
        val actionView = card.findViewById<TextView>(R.id.tv_permission_action)

        statusView.text = if (enabled) "已开启" else "未开启"
        statusView.setTextColor(if (enabled) 0xFF4CAF50.toInt() else 0xFFEF5350.toInt())
        actionView.visibility = if (enabled) View.GONE else View.VISIBLE
        card.setCardBackgroundColor(if (enabled) 0xFFE8F5E9.toInt() else 0xFFFFEBEE.toInt())
    }

    private fun updateCaptureButton(capturing: Boolean) {
        isCapturing = capturing
        val btnStartCapture = findViewById<MaterialButton>(R.id.btn_start_capture)
        val btnStopCapture = findViewById<MaterialButton>(R.id.btn_stop_capture)
        btnStartCapture.isEnabled = !capturing
        btnStartCapture.text = if (capturing) "启动中..." else "开始捕获"
        btnStopCapture.isEnabled = capturing

        val tvRunningStatus = findViewById<TextView>(R.id.tv_running_status)
        tvRunningStatus.text = if (capturing) "🟢 捕获运行中" else "🔴 未运行"
        tvRunningStatus.setTextColor(if (capturing) 0xFF4CAF50.toInt() else 0xFF9E9E9E.toInt())
    }

    private fun navigateToCalibration() {
        val intent = Intent(this, CalibrationActivity::class.java).apply {
            putExtra("new_profile", true)
        }
        startActivity(intent)
    }

    private fun toggleFloatingBall() {
        if (isFloatingBallRunning) {
            stopService(Intent(this, FloatingBallService::class.java))
            isFloatingBallRunning = false
            showToast("悬浮球已关闭")
        } else {
            if (!Settings.canDrawOverlays(this)) {
                showToast("请先开启悬浮窗权限")
                val intent = Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION).apply {
                    data = android.net.Uri.parse("package:$packageName")
                }
                startActivity(intent)
                return
            }
            val intent = Intent(this, FloatingBallService::class.java)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                startForegroundService(intent)
            } else {
                startService(intent)
            }
            isFloatingBallRunning = true
            showToast("悬浮球已启动")
        }
        updateUI()
    }

    private fun showSnackbar(message: String) {
        Snackbar.make(mainView, message, Snackbar.LENGTH_LONG).show()
    }

    private fun showSnackbarWithAction(message: String, actionLabel: String, onAction: () -> Unit) {
        Snackbar.make(mainView, message, Snackbar.LENGTH_LONG)
            .setAction(actionLabel) { onAction() }
            .setActionTextColor(resources.getColor(R.color.primary, null))
            .show()
    }

    private fun showToast(message: String) {
        Toast.makeText(this, message, Toast.LENGTH_SHORT).show()
    }

    fun isAccessibilityServiceEnabled(context: Context): Boolean {
        val am = context.getSystemService(Context.ACCESSIBILITY_SERVICE) as android.view.accessibility.AccessibilityManager
        val services = am.getEnabledAccessibilityServiceList(
            AccessibilityServiceInfo.FEEDBACK_ALL_MASK
        )
        for (s in services) {
            Log.d("CueMain", "Enabled accessibility service id: ${s.id}")
        }
        return services.any { it.id.contains("ClickAccessibilityService") }
    }
}
