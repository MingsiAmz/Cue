package com.mingsiamz.cue

import android.animation.ValueAnimator
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Color
import android.os.Bundle
import android.util.Log
import android.view.View
import android.view.ViewGroup
import android.view.animation.LinearInterpolator
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.widget.AppCompatButton
import androidx.appcompat.widget.AppCompatSeekBar
import androidx.appcompat.widget.AppCompatTextView
import androidx.localbroadcastmanager.content.LocalBroadcastManager
import com.google.android.material.button.MaterialButton
import com.google.android.material.slider.Slider
import com.mingsiamz.cue.config.CalibrationProfile
import com.mingsiamz.cue.config.CalibrationProfileRepository
import com.mingsiamz.cue.config.ConfigRepository
import com.mingsiamz.cue.config.DetectorConfig
import com.mingsiamz.cue.config.HSVRange
import com.mingsiamz.cue.accessibility.ClickAccessibilityService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.max
import kotlin.math.min

/**
 * Test Bar Activity - Simulates a horizontal progress bar with a sweeping indicator.
 * 
 * Features:
 * - Horizontal bar mostly white with a colored target zone
 * - Indicator that continuously sweeps left ↔ right
 * - When indicator enters target zone, simulates a click at that position
 * - Configurable: bar length, target zone position/size, sweep speed, indicator size
 * - Integrates with CaptureService for real detection testing
 */
class TestBarActivity : AppCompatActivity() {

    private lateinit var configRepository: ConfigRepository
    private lateinit var profileRepository: CalibrationProfileRepository
    
    // UI Components
    private var barContainer: LinearLayout? = null
    private var indicatorView: View? = null
    private var targetZoneView: View? = null
    private var barBackgroundView: View? = null
    
    // Animation
    private var sweepAnimator: ValueAnimator? = null
    private var isAnimating = false
    
    // Configuration
    private var barWidth = 800 // dp, will be scaled to screen width
    private var barHeight = 40 // dp
    private var indicatorWidth = 8 // dp
    private var indicatorHeight = 60 // dp (taller than bar)
    private var sweepDurationMs = 2000L // full cycle (left→right→left)
    private var targetZoneStartRatio = 0.3f // 0-1, start of target zone (wider default)
    private var targetZoneEndRatio = 0.7f // 0-1, end of target zone (wider default)
    private var targetZoneColor: Int = 0xFFFF5722.toInt() // Orange
    private var barBackgroundColor: Int = 0xFFFFFFFF.toInt() // White
    private var indicatorColor: Int = 0xFF2196F3.toInt() // Blue
    
    // State
    private var currentIndicatorPosition = 0f // 0-1 ratio
    private var isInTargetZone = false
    private var detectionCount = 0
    private var lastTriggerTime = 0L
    private var cooldownMs = 300L // Reduced from 1000ms for higher sensitivity
    private var clickIntervalMs = 500L // 点击间隔设置
    
    // Sensitivity mode: 0 = edge trigger (enter only), 1 = level trigger (while in zone)
    private var sensitivityMode = 1 // Default to level trigger for higher sensitivity
    
    // Listeners
    private var detectorConfigListener: ((DetectorConfig) -> Unit)? = null
    
    // Integration with CaptureService
    private var enableCaptureServiceIntegration = false
    
    // Broadcast receivers for floating ball commands (system broadcast for cross-process)
    private val floatingBallReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            val action = intent?.action
            Log.d("TestBarActivity", "Received broadcast: $action")
            when (action) {
                "com.mingsiamz.cue.action.TOGGLE_TEST_BAR_ANIMATION" -> {
                    runOnUiThread {
                        Log.d("TestBarActivity", "Toggle animation requested, isAnimating=$isAnimating")
                        if (isAnimating) stopAnimation() else startAnimation()
                    }
                }
                "com.mingsiamz.cue.action.SAVE_TEST_BAR_STATE" -> {
                    runOnUiThread { saveCurrentStateAsProfile() }
                }
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Log.d("TestBarActivity", "onCreate called")
        setContentView(R.layout.activity_test_bar)
        Log.d("TestBarActivity", "setContentView done")

        configRepository = ConfigRepository(this)
        profileRepository = CalibrationProfileRepository(this)

        // Register floating ball broadcast receiver (system broadcast for cross-process)
        val filter = IntentFilter().apply {
            addAction("com.mingsiamz.cue.action.TOGGLE_TEST_BAR_ANIMATION")
            addAction("com.mingsiamz.cue.action.SAVE_TEST_BAR_STATE")
        }
        registerReceiver(floatingBallReceiver, filter, Context.RECEIVER_EXPORTED)

        setupUI()
        setupControls()
        buildBar()
        loadConfig()
    }

    private fun setupUI() {
        // Back button
        findViewById<MaterialButton>(R.id.btn_back).setOnClickListener { finish() }
        
        // Profile selector
        findViewById<MaterialButton>(R.id.btn_profile_selector).setOnClickListener { showProfileSelector() }
        
        // Integration toggle
        val switchIntegration = findViewById<androidx.appcompat.widget.SwitchCompat>(R.id.switch_capture_integration)
        switchIntegration.setOnCheckedChangeListener { _, isChecked ->
            enableCaptureServiceIntegration = isChecked
            updateIntegrationStatus()
        }
    }

    private fun setupControls() {
        // Bar width slider
        val sliderBarWidth = findViewById<Slider>(R.id.slider_bar_width)
        val tvBarWidth = findViewById<TextView>(R.id.tv_bar_width_value)
        sliderBarWidth.addOnChangeListener { _, value, _ ->
            barWidth = value.toInt()
            tvBarWidth.text = barWidth.toString()
            rebuildBar()
        }
        
        // Bar height slider
        val sliderBarHeight = findViewById<Slider>(R.id.slider_bar_height)
        val tvBarHeight = findViewById<TextView>(R.id.tv_bar_height_value)
        sliderBarHeight.addOnChangeListener { _, value, _ ->
            barHeight = value.toInt()
            tvBarHeight.text = barHeight.toString()
            rebuildBar()
        }
        
        // Sweep duration slider
        val sliderSweepDuration = findViewById<Slider>(R.id.slider_sweep_duration)
        val tvSweepDuration = findViewById<TextView>(R.id.tv_sweep_duration_value)
        sliderSweepDuration.addOnChangeListener { _, value, _ ->
            sweepDurationMs = value.toLong()
            tvSweepDuration.text = "${sweepDurationMs}ms"
            restartAnimation()
        }
        
        // Target zone start slider
        val sliderTargetStart = findViewById<Slider>(R.id.slider_target_start)
        sliderTargetStart.addOnChangeListener { _, value, _ ->
            targetZoneStartRatio = value
            updateTargetZone()
            updateTargetZoneLabels()
        }
        
        // Target zone end slider
        val sliderTargetEnd = findViewById<Slider>(R.id.slider_target_end)
        sliderTargetEnd.addOnChangeListener { _, value, _ ->
            targetZoneEndRatio = value
            updateTargetZone()
            updateTargetZoneLabels()
        }
        
        // Click interval slider
        val sliderClickInterval = findViewById<Slider>(R.id.slider_click_interval)
        val tvClickInterval = findViewById<TextView>(R.id.tv_click_interval_value)
        sliderClickInterval.addOnChangeListener { _, value, _ ->
            clickIntervalMs = value.toLong()
            tvClickInterval.text = "${clickIntervalMs}ms"
        }
        
        // Cooldown slider
        val sliderCooldown = findViewById<Slider>(R.id.slider_cooldown)
        val tvCooldown = findViewById<TextView>(R.id.tv_cooldown_value)
        sliderCooldown.addOnChangeListener { _, value, _ ->
            cooldownMs = value.toLong()
            tvCooldown.text = "${cooldownMs}ms"
        }
        
        // Sensitivity mode spinner
        val spinnerSensitivity = findViewById<androidx.appcompat.widget.AppCompatSpinner>(R.id.spinner_sensitivity)
        spinnerSensitivity.setSelection(sensitivityMode)
        spinnerSensitivity.onItemSelectedListener = object : android.widget.AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: android.widget.AdapterView<*>?, view: android.view.View?, position: Int, id: Long) {
                sensitivityMode = position
                Log.d("TestBarActivity", "Sensitivity mode changed to: $sensitivityMode")
            }
            override fun onNothingSelected(parent: android.widget.AdapterView<*>?) {}
        }
        
        // Target zone color picker (simplified - cycle through presets)
        findViewById<MaterialButton>(R.id.btn_target_color).setOnClickListener { cycleTargetColor() }
        
        // Indicator color picker
        findViewById<MaterialButton>(R.id.btn_indicator_color).setOnClickListener { cycleIndicatorColor() }
        
        // Start/Stop animation buttons
        findViewById<MaterialButton>(R.id.btn_start_anim).setOnClickListener { startAnimation() }
        findViewById<MaterialButton>(R.id.btn_stop_anim).setOnClickListener { stopAnimation() }
        
        // Simulate detection button (for testing without animation)
        findViewById<MaterialButton>(R.id.btn_simulate_detection).setOnClickListener { simulateDetection() }
        
        // Reset button
        findViewById<MaterialButton>(R.id.btn_reset).setOnClickListener { resetTest() }
    }

    private fun buildBar() {
        barContainer = findViewById(R.id.bar_container)
        barContainer?.removeAllViews()
        
        // Create bar background (white)
        barBackgroundView = View(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                pxFromDp(barWidth),
                pxFromDp(barHeight)
            ).apply {
                setMargins(0, 0, 0, 0)
            }
            setBackgroundColor(barBackgroundColor)
        }
        
        // Create target zone view (colored portion)
        targetZoneView = View(this).apply {
            setBackgroundColor(targetZoneColor)
        }
        
        // Create indicator view (vertical line that sweeps)
        indicatorView = View(this).apply {
            layoutParams = FrameLayout.LayoutParams(
                pxFromDp(indicatorWidth),
                pxFromDp(indicatorHeight)
            ).apply {
                gravity = android.view.Gravity.CENTER_VERTICAL
            }
            setBackgroundColor(indicatorColor)
        }
        
        // FrameLayout to hold bar + indicator overlay
        val frameLayout = FrameLayout(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                pxFromDp(barWidth),
                pxFromDp(max(barHeight, indicatorHeight))
            ).apply {
                setMargins(16, 16, 16, 16)
            }
            addView(barBackgroundView!!)
            addView(targetZoneView!!)
            addView(indicatorView!!)
        }
        
        barContainer?.addView(frameLayout)
        
        // Initial positioning
        updateTargetZone()
        positionIndicator(0f)
    }

    private fun rebuildBar() {
        buildBar()
        if (isAnimating) {
            restartAnimation()
        }
    }

    private fun updateTargetZone() {
        targetZoneView?.let { zone ->
            val frameWidth = pxFromDp(barWidth)
            val startX = (frameWidth * targetZoneStartRatio).toInt()
            val endX = (frameWidth * targetZoneEndRatio).toInt()
            val width = max(1, endX - startX)
            
            val params = zone.layoutParams as FrameLayout.LayoutParams
            params.width = width
            params.leftMargin = startX
            params.height = pxFromDp(barHeight)
            params.gravity = android.view.Gravity.START or android.view.Gravity.CENTER_VERTICAL
            zone.layoutParams = params
            zone.setBackgroundColor(targetZoneColor)
        }
    }

    private fun positionIndicator(positionRatio: Float) {
        // positionRatio: 0 = left, 1 = right, 0.5 = center (for left→right sweep)
        // But we want continuous left↔right, so map 0→1→0
        currentIndicatorPosition = positionRatio
        
        indicatorView?.let { indicator ->
            val frameWidth = pxFromDp(barWidth)
            val indicatorX = (frameWidth * positionRatio).toInt() - pxFromDp(indicatorWidth) / 2
            
            val params = indicator.layoutParams as FrameLayout.LayoutParams
            params.leftMargin = indicatorX.coerceIn(0, frameWidth - pxFromDp(indicatorWidth))
            indicator.layoutParams = params
        }
        
        // Check if indicator is in target zone
        checkTargetZone()
    }

    private fun checkTargetZone() {
        val wasInZone = isInTargetZone
        isInTargetZone = currentIndicatorPosition >= targetZoneStartRatio && currentIndicatorPosition <= targetZoneEndRatio
        
        // Trigger based on sensitivity mode
        when (sensitivityMode) {
            0 -> {
                // Edge trigger: only trigger when ENTERING the zone
                if (isInTargetZone && !wasInZone) {
                    onTargetZoneEntered()
                }
            }
            1 -> {
                // Level trigger: trigger while IN zone (respects cooldown)
                if (isInTargetZone) {
                    onTargetZoneEntered()
                }
            }
        }
        
        // Visual feedback
        indicatorView?.let { indicator ->
            if (isInTargetZone) {
                indicator.setBackgroundColor(0xFF4CAF50.toInt()) // Green when in zone
            } else {
                indicator.setBackgroundColor(indicatorColor)
            }
        }
        
        updateStatusDisplay()
    }

    private fun onTargetZoneEntered() {
        val now = System.currentTimeMillis()
        if (now - lastTriggerTime >= cooldownMs) {
            lastTriggerTime = now
            detectionCount++
            triggerClickAtCurrentPosition()
            updateStatusDisplay()
        }
    }

    private fun triggerClickAtCurrentPosition() {
        // Calculate screen coordinates for the click
        indicatorView?.let { indicator ->
            val location = IntArray(2)
            indicator.getLocationOnScreen(location)
            val clickX = location[0] + indicator.width / 2f
            val clickY = location[1] + indicator.height / 2f
            
            Log.d("TestBarActivity", "Trigger click at screen coords: ($clickX, $clickY)")
            
            // Visual flash feedback
            indicator.animate()
                .scaleX(1.5f)
                .scaleY(1.5f)
                .setDuration(50)
                .withEndAction {
                    indicator.animate().scaleX(1f).scaleY(1f).setDuration(100).start()
                }
                .start()
            
            // If integration enabled, send broadcast to CaptureService
            if (enableCaptureServiceIntegration) {
                sendClickBroadcast(clickX, clickY, clickIntervalMs)
            }
        }
    }

    private fun sendClickBroadcast(x: Float, y: Float, intervalMs: Long) {
        val intent = Intent(ClickAccessibilityService.ACTION_DO_CLICK).apply {
            putExtra(ClickAccessibilityService.EXTRA_CLICK_X, x)
            putExtra(ClickAccessibilityService.EXTRA_CLICK_Y, y)
            putExtra(ClickAccessibilityService.EXTRA_CLICK_INTERVAL, intervalMs)
        }
        intent.setPackage(packageName)
        sendBroadcast(intent)
        Log.d("TestBarActivity", "Sent click broadcast to CaptureService with interval=${intervalMs}ms")
    }

    private fun startAnimation() {
        if (isAnimating) return
        isAnimating = true
        
        // ValueAnimator from 0 to 1 (left to right) then back
        sweepAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = (sweepDurationMs / 2).toLong() // Half cycle
            interpolator = LinearInterpolator()
            repeatCount = ValueAnimator.INFINITE
            repeatMode = ValueAnimator.REVERSE // Go back and forth
            addUpdateListener { animation ->
                val value = animation.animatedValue as Float
                positionIndicator(value)
            }
            start()
        }
        
        updateStatusDisplay()
        Log.d("TestBarActivity", "Animation started")
    }

    private fun stopAnimation() {
        isAnimating = false
        sweepAnimator?.cancel()
        sweepAnimator = null
        updateStatusDisplay()
        Log.d("TestBarActivity", "Animation stopped")
    }

    private fun restartAnimation() {
        stopAnimation()
        startAnimation()
    }

    private fun simulateDetection() {
        // Manually trigger a detection at current position
        onTargetZoneEntered()
    }

    private fun resetTest() {
        stopAnimation()
        detectionCount = 0
        lastTriggerTime = 0
        positionIndicator(0f)
        updateStatusDisplay()
    }

    private fun updateStatusDisplay() {
        val tvStatus = findViewById<TextView>(R.id.tv_status)
        val tvDetectionCount = findViewById<TextView>(R.id.tv_detection_count)
        val tvPosition = findViewById<TextView>(R.id.tv_indicator_position)
        
        val statusText = if (isAnimating) {
            if (isInTargetZone) "🟢 指示器在目标区内" else "🔵 指示器扫描中..."
        } else {
            "🔴 动画已停止"
        }
        tvStatus.text = statusText
        tvDetectionCount.text = "触发次数: $detectionCount"
        tvPosition.text = String.format("指示器位置: %.1f%%", currentIndicatorPosition * 100)
    }

    private fun updateTargetZoneLabels() {
        findViewById<TextView>(R.id.tv_target_start_value).text = String.format("%.0f%%", targetZoneStartRatio * 100)
        findViewById<TextView>(R.id.tv_target_end_value).text = String.format("%.0f%%", targetZoneEndRatio * 100)
    }

    private fun cycleTargetColor() {
        val colors = intArrayOf(
            0xFFFF5722.toInt(), // Orange
            0xFFE91E63.toInt(), // Pink
            0xFF9C27B0.toInt(), // Purple
            0xFF3F51B5.toInt(), // Indigo
            0xFF2196F3.toInt(), // Blue
            0xFF00BCD4.toInt(), // Cyan
            0xFF009688.toInt(), // Teal
            0xFF4CAF50.toInt(), // Green
            0xFF8BC34A.toInt(), // Light Green
            0xFFCDDC39.toInt(), // Lime
            0xFFFFEB3B.toInt(), // Yellow
            0xFFFFC107.toInt()  // Amber
        )
        val currentIndex = colors.indexOf(targetZoneColor)
        val nextIndex = (currentIndex + 1) % colors.size
        targetZoneColor = colors[nextIndex]
        updateTargetZone()
        updateTargetColorButton()
    }

    private fun cycleIndicatorColor() {
        val colors = intArrayOf(
            0xFF2196F3.toInt(), // Blue
            0xFF4CAF50.toInt(), // Green
            0xFFFF5722.toInt(), // Orange
            0xFFE91E63.toInt(), // Pink
            0xFF9C27B0.toInt(), // Purple
            0xFFFFEB3B.toInt(), // Yellow
            0xFF00BCD4.toInt(), // Cyan
            0xFF795548.toInt()  // Brown
        )
        val currentIndex = colors.indexOf(indicatorColor)
        val nextIndex = (currentIndex + 1) % colors.size
        indicatorColor = colors[nextIndex]
        if (!isInTargetZone) {
            indicatorView?.setBackgroundColor(indicatorColor)
        }
        updateIndicatorColorButton()
    }

    private fun updateTargetColorButton() {
        val btn = findViewById<MaterialButton>(R.id.btn_target_color)
        btn.setBackgroundColor(targetZoneColor)
        btn.text = "目标色"
    }

    private fun updateIndicatorColorButton() {
        val btn = findViewById<MaterialButton>(R.id.btn_indicator_color)
        btn.setBackgroundColor(indicatorColor)
        btn.text = "指示器色"
    }

    private fun updateIntegrationStatus() {
        val tv = findViewById<TextView>(R.id.tv_integration_status)
        tv.text = if (enableCaptureServiceIntegration) {
            "🟢 已启用 CaptureService 集成 (广播点击)"
        } else {
            "🔴 未启用集成 (仅本地视觉反馈)"
        }
        tv.setTextColor(if (enableCaptureServiceIntegration) 0xFF4CAF50.toInt() else 0xFFEF5350.toInt())
    }

    private fun loadConfig() {
        // Load active profile config
        val activeProfile = profileRepository.getActiveProfile()
        activeProfile?.let { profile ->
            val config = profile.detectorConfig
            if (config.hasValidRoi()) {
                // Map ROI to test bar parameters
                // For now, just use HSV range for target color
                val hsv = config.hsvRange
                // Convert HSV to RGB for target zone color
                targetZoneColor = Color.HSVToColor(floatArrayOf(
                    (hsv.hMin + hsv.hMax) / 2,
                    (hsv.sMin + hsv.sMax) / 2,
                    (hsv.vMin + hsv.vMax) / 2
                ))
                updateTargetZone()
                updateTargetColorButton()
            }
            
            // Use click target cooldown if set
            // cooldownMs = config.cooldownMs
        }
        
        // Observe config changes
        detectorConfigListener = { config ->
            runOnUiThread {
                val hsv = config.hsvRange
                targetZoneColor = Color.HSVToColor(floatArrayOf(
                    (hsv.hMin + hsv.hMax) / 2,
                    (hsv.sMin + hsv.sMax) / 2,
                    (hsv.vMin + hsv.vMax) / 2
                ))
                updateTargetZone()
                updateTargetColorButton()
            }
        }
        configRepository.observeDetectorConfig(detectorConfigListener!!)
    }

    private fun showProfileSelector() {
        val profiles = profileRepository.getProfiles()
        val activeId = profileRepository.getActiveProfileId()
        
        val items = profiles.map { profile ->
            "${profile.name}${if (profile.id == activeId) " ✓" else ""}"
        }.toTypedArray()
        
        androidx.appcompat.app.AlertDialog.Builder(this)
            .setTitle("选择标定配置")
            .setItems(items) { _, which ->
                val selectedProfile = profiles[which]
                profileRepository.setActiveProfileId(selectedProfile.id)
                loadConfig()
                updateProfileButtonText()
            }
            .setNegativeButton("取消", null)
            .setPositiveButton("新建配置") { _, _ ->
                showCreateProfileDialog()
            }
            .show()
    }

    private fun showCreateProfileDialog() {
        val input = android.widget.EditText(this).apply {
            hint = "输入配置名称"
        }
        
        androidx.appcompat.app.AlertDialog.Builder(this)
            .setTitle("新建标定配置")
            .setView(input)
            .setPositiveButton("创建") { _, _ ->
                val name = input.text.toString().trim()
                if (name.isNotEmpty()) {
                    val newProfile = CalibrationProfile.createDefault(name)
                    profileRepository.addProfile(newProfile)
                    profileRepository.setActiveProfileId(newProfile.id)
                    loadConfig()
                    updateProfileButtonText()
                }
            }
            .setNegativeButton("取消", null)
            .show()
    }

    private fun updateProfileButtonText() {
        val activeProfile = profileRepository.getActiveProfile()
        val btn = findViewById<MaterialButton>(R.id.btn_profile_selector)
        btn.text = "配置: ${activeProfile?.name ?: "默认配置"}"
    }

    private fun pxFromDp(dp: Int): Int {
        return (dp * resources.displayMetrics.density).toInt()
    }

    override fun onDestroy() {
        super.onDestroy()
        stopAnimation()
        detectorConfigListener?.let { configRepository.removeDetectorConfigListener(it) }
        try {
            unregisterReceiver(floatingBallReceiver)
        } catch (e: Exception) {
            // Already unregistered
        }
    }

    private fun saveCurrentStateAsProfile() {
        val activeProfile = profileRepository.getActiveProfile()
        activeProfile?.let { profile ->
            // Create HSV range from current target zone color
            val hsv = floatArrayOf(0f, 0f, 0f)
            Color.colorToHSV(targetZoneColor, hsv)
            val h = hsv[0]
            val s = hsv[1]
            val v = hsv[2]
            
            val hsvRange = HSVRange(
                hMin = max(0f, h - 10f),
                hMax = min(360f, h + 10f),
                sMin = max(0f, s - 0.15f),
                sMax = min(1f, s + 0.15f),
                vMin = max(0f, v - 0.15f),
                vMax = min(1f, v + 0.15f)
            )
            
            // Create detector config with current settings
            val detectorConfig = DetectorConfig(
                hsvRange = hsvRange,
                cooldownMs = cooldownMs
            )
            
            // Create click target at current indicator position (center of target zone)
            val clickTarget = com.mingsiamz.cue.config.ClickTarget(
                x = (targetZoneStartRatio + targetZoneEndRatio) / 2f * barWidth,
                y = barHeight.toFloat() / 2f
            )
            
            // Update profile with current test bar state
            val updatedProfile = profile.copyWithConfig(detectorConfig, clickTarget)
            profileRepository.updateProfile(updatedProfile)
            
            Toast.makeText(this, "已保存到配置: ${profile.name}", Toast.LENGTH_SHORT).show()
            Log.d("TestBarActivity", "Saved test bar state to profile: ${profile.name}")
        } ?: run {
            // No active profile, show dialog to create one
            showCreateProfileDialog()
        }
    }
}
