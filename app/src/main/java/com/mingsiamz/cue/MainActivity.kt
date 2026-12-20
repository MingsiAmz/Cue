package com.mingsiamz.cue

import android.accessibilityservice.AccessibilityServiceInfo
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.util.Log
import android.view.View
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import com.google.android.material.button.MaterialButton
import com.google.android.material.card.MaterialCardView
import com.google.android.material.snackbar.Snackbar
import com.mingsiamz.cue.config.DetectorConfig
import com.mingsiamz.cue.session.CaptureState
import com.mingsiamz.cue.session.CueSession

class MainActivity : AppCompatActivity() {

    private lateinit var mainView: View
    private lateinit var session: CueSession

    private val sessionListener: (CueSession) -> Unit = { updateUI() }

    private val notificationPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        Log.d("CueMain", "Notification permission granted: $granted")
        updateUI()
    }

    private val overlayPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        Log.d("CueMain", "Overlay permission result: ${result.resultCode}")
        updateUI()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Log.d("CueMain", "MainActivity onCreate")
        CueRuntime.init(applicationContext)
        session = CueRuntime.requireSession()
        setupUI()
        session.addListener(sessionListener)
        requestAllPermissions()
        updateUI()
        handleIntent(intent)
    }

    override fun onDestroy() {
        if (::session.isInitialized) session.removeListener(sessionListener)
        super.onDestroy()
    }

    private fun requestAllPermissions() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (ContextCompat.checkSelfPermission(this, android.Manifest.permission.POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED
            ) {
                notificationPermissionLauncher.launch(android.Manifest.permission.POST_NOTIFICATIONS)
            }
        }
        if (!Settings.canDrawOverlays(this)) {
            val intent = Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION).apply {
                data = Uri.parse("package:$packageName")
            }
            overlayPermissionLauncher.launch(intent)
        }
    }

    override fun onResume() {
        super.onResume()
        CueRuntime.setCueUiInForeground(true)
        if (::session.isInitialized) updateUI()
    }

    override fun onPause() {
        CueRuntime.setCueUiInForeground(false)
        super.onPause()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIntent(intent)
    }

    private fun handleIntent(intent: Intent?) {
        when (intent?.action) {
            FloatingBallService.ACTION_TOGGLE_FLOATING_BALL -> toggleFloatingBall()
        }
    }

    private fun setupUI() {
        mainView = layoutInflater.inflate(R.layout.activity_main, null)
        setContentView(mainView)

        findViewById<MaterialButton>(R.id.btn_start_capture).setOnClickListener {
            val activeProfile = session.activeProfile
            if (activeProfile == null || !activeProfile.detectorConfig.hasValidRoi()) {
                navigateToCalibration()
                return@setOnClickListener
            }
            CueRuntime.requestCaptureFromApp()
        }

        findViewById<MaterialButton>(R.id.btn_stop_capture).setOnClickListener {
            CueRuntime.stopCapture()
        }

        findViewById<MaterialButton>(R.id.btn_test_bar).setOnClickListener {
            startActivity(Intent(this, TestBarActivity::class.java))
        }

        findViewById<MaterialButton>(R.id.btn_test_scene).setOnClickListener {
            startActivity(Intent(this, TestGameActivity::class.java))
        }

        findViewById<MaterialButton>(R.id.btn_profiles).setOnClickListener {
            ProfilesOverlayController.show(this)
        }

        findViewById<MaterialButton>(R.id.btn_change_profile).setOnClickListener {
            ProfilesOverlayController.show(this)
        }

        findViewById<MaterialButton>(R.id.btn_recalibrate).setOnClickListener { navigateToCalibration() }
        findViewById<MaterialButton>(R.id.btn_go_calibration).setOnClickListener { navigateToCalibration() }

        findViewById<MaterialButton>(R.id.btn_permissions).setOnClickListener {
            PermissionBottomSheet().show(supportFragmentManager, "PermissionBottomSheet")
        }

        findViewById<MaterialButton>(R.id.btn_floating_ball).setOnClickListener { toggleFloatingBall() }
    }

    private fun updateUI() {
        val activeProfile = session.activeProfile
        val activeName = activeProfile?.name ?: "默认配置"
        findViewById<TextView>(R.id.tv_active_profile_name).text = activeName

        val config = activeProfile?.detectorConfig ?: DetectorConfig.DEFAULT
        val configured = config.hasValidRoi() && config.hsvRange.hMax > config.hsvRange.hMin
        val tvConfigStatus = findViewById<TextView>(R.id.tv_config_status)
        tvConfigStatus.text = if (configured) "已配置" else "未配置"
        tvConfigStatus.setTextColor(if (configured) 0xFF4CAF50.toInt() else 0xFFEF5350.toInt())

        val state = session.captureState
        val running = state == CaptureState.RUNNING
        val authorizing = state == CaptureState.AUTHORIZING

        findViewById<MaterialButton>(R.id.btn_start_capture).apply {
            isEnabled = state == CaptureState.IDLE
            text = if (authorizing) "等待授权..." else "开始捕获"
        }
        findViewById<MaterialButton>(R.id.btn_stop_capture).isEnabled = state != CaptureState.IDLE

        val tvRunningStatus = findViewById<TextView>(R.id.tv_running_status)
        tvRunningStatus.text = when (state) {
            CaptureState.RUNNING -> "🟢 捕获运行中"
            CaptureState.AUTHORIZING -> "🟡 等待授权"
            CaptureState.IDLE -> "🔴 未运行"
        }
        tvRunningStatus.setTextColor(
            when (state) {
                CaptureState.RUNNING -> 0xFF4CAF50.toInt()
                CaptureState.AUTHORIZING -> 0xFFF9A825.toInt()
                CaptureState.IDLE -> 0xFF9E9E9E.toInt()
            }
        )

        val ballVisible = session.floatingBallVisible
        findViewById<MaterialButton>(R.id.btn_floating_ball).apply {
            text = if (ballVisible) "关闭悬浮球" else "打开悬浮球"
            setIconResource(if (ballVisible) R.drawable.ic_close else R.drawable.ic_cue_logo)
        }
    }

    private fun navigateToCalibration() {
        CueRuntime.requestCalibrationFromEntry()
    }

    private fun toggleFloatingBall() {
        if (session.floatingBallVisible) {
            CueRuntime.stopFloatingBall()
            showToast("悬浮球已关闭")
            return
        }
        if (!Settings.canDrawOverlays(this)) {
            showToast("请先开启悬浮窗权限")
            val intent = Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION).apply {
                data = Uri.parse("package:$packageName")
            }
            startActivity(intent)
            return
        }
        CueRuntime.startFloatingBall(this)
        showToast("悬浮球已启动")
    }

    @Suppress("unused")
    private fun updatePermissionCard(cardId: Int, enabled: Boolean) {
        val card = findViewById<MaterialCardView>(cardId)
        val statusView = card.findViewById<TextView>(R.id.tv_permission_status)
        val actionView = card.findViewById<TextView>(R.id.tv_permission_action)
        statusView.text = if (enabled) "已开启" else "未开启"
        statusView.setTextColor(if (enabled) 0xFF4CAF50.toInt() else 0xFFEF5350.toInt())
        actionView.visibility = if (enabled) View.GONE else View.VISIBLE
        card.setCardBackgroundColor(if (enabled) 0xFFE8F5E9.toInt() else 0xFFFFEBEE.toInt())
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
        val services = am.getEnabledAccessibilityServiceList(AccessibilityServiceInfo.FEEDBACK_ALL_MASK)
        for (s in services) {
            Log.d("CueMain", "Enabled accessibility service id: ${s.id}")
        }
        return services.any { it.id.contains("ClickAccessibilityService") }
    }
}
