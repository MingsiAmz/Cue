package com.mingsiamz.cue

import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.os.SystemClock
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.animation.LinearInterpolator
import android.widget.ArrayAdapter
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.widget.AppCompatSpinner
import androidx.appcompat.widget.SwitchCompat
import com.google.android.material.button.MaterialButton
import com.google.android.material.slider.Slider
import com.mingsiamz.cue.accessibility.ClickAccessibilityService
import com.mingsiamz.cue.config.CalibrationProfile
import com.mingsiamz.cue.config.DetectorConfig
import com.mingsiamz.cue.config.TestBarConfig
import com.mingsiamz.cue.session.CueSession
import com.mingsiamz.cue.session.TriggerRule
import java.util.Locale
import kotlin.math.max
import kotlin.math.min

/**
 * Visual and behavioural test strip. All edits are local drafts until the save command
 * arrives (test bar button or floating ball). Saving merges only test bar parameters,
 * sensitivity mode and cooldown into the active profile without touching ROI/HSV/target.
 */
class TestBarActivity : AppCompatActivity() {

    private var session: CueSession? = null

    private var config: TestBarConfig = TestBarConfig.DEFAULT
    private var detector: DetectorConfig = DetectorConfig.DEFAULT

    private var barContainer: LinearLayout? = null
    private var indicatorView: View? = null
    private var targetZoneView: View? = null
    private var barBackgroundView: View? = null
    private var barFrame: FrameLayout? = null

    private var sweepAnimator: android.animation.ValueAnimator? = null
    private var isAnimating = false
    private var currentIndicatorPosition = 0f
    private var inTargetZone = false
    private var detectionCount = 0
    private var triggerRule = TriggerRule()

    private var loadedSignature: String? = null
    private var applyingConfig = false
    private var lastFeedback: String? = null
    private var lastFeedbackAt = 0L

    private val sessionListener: (CueSession) -> Unit = { onSessionChanged(it) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        CueRuntime.init(applicationContext)
        session = CueRuntime.requireSession()
        setContentView(R.layout.activity_test_bar)
        instance = this
        setupControls()
        session?.addListener(sessionListener)
        session?.onTestBarOpened()
        loadFromProfile(restartAnimation = false)
    }

    override fun onDestroy() {
        if (instance === this) instance = null
        stopAnimatorInternal()
        session?.removeListener(sessionListener)
        session?.setTestBarScanning(false)
        session?.onTestBarClosed()
        session = null
        super.onDestroy()
    }

    private fun onSessionChanged(s: CueSession) {
        updateProfileButtonText()
        val signature = profileSignature(s.activeProfile)
        if (signature != loadedSignature) {
            val wasScanning = isAnimating
            loadFromProfile(restartAnimation = wasScanning)
        }
        val shouldScan = s.isTestBarOpen && s.isTestBarScanning
        if (shouldScan && !isAnimating) {
            startAnimator()
        } else if (!shouldScan && isAnimating) {
            stopAnimatorInternal()
            updateStatusDisplay()
        }
    }

    private fun profileSignature(profile: CalibrationProfile?): String {
        if (profile == null) return "none"
        val b = profile.testBarConfig
        val d = profile.detectorConfig
        return "${profile.id}|${profile.updatedAt}|$b|${d.sensitivityMode}|${d.cooldownMs}"
    }

    private fun loadFromProfile(restartAnimation: Boolean) {
        val s = session ?: return
        val profile = s.activeProfile ?: return
        val wasScanning = isAnimating
        applyingConfig = true
        config = profile.testBarConfig
        detector = profile.detectorConfig
        loadedSignature = profileSignature(profile)
        detectionCount = 0
        triggerRule.reset()
        applyConfigToControls()
        renderBar()
        applyingConfig = false
        updateProfileButtonText()
        updateStatusDisplay()
        if (restartAnimation || wasScanning) {
            restartAnimator()
        } else {
            positionIndicator(0f)
        }
    }

    private fun applyConfigToControls() {
        findViewById<Slider>(R.id.slider_bar_width).value = config.barWidthDp.toFloat().coerceIn(300f, 1200f)
        findViewById<Slider>(R.id.slider_bar_height).value = config.barHeightDp.toFloat().coerceIn(20f, 100f)
        findViewById<Slider>(R.id.slider_sweep_duration).value = config.sweepDurationMs.toFloat().coerceIn(500f, 5000f)
        findViewById<Slider>(R.id.slider_target_start).value = config.targetZoneStartRatio.coerceIn(0f, 0.9f)
        findViewById<Slider>(R.id.slider_target_end).value = config.targetZoneEndRatio.coerceIn(0.1f, 1f)
        findViewById<Slider>(R.id.slider_click_interval).value = config.clickIntervalMs.toFloat().coerceIn(100f, 3000f)
        findViewById<Slider>(R.id.slider_cooldown).value = detector.cooldownMs.toFloat().coerceIn(50f, 2000f)
        findViewById<AppCompatSpinner>(R.id.spinner_sensitivity).setSelection(
            if (detector.sensitivityMode == DetectorConfig.MODE_EDGE) 0 else 1,
            false
        )
        updateAllLabels()
        updateTargetColorButton()
        updateIndicatorColorButton()
    }

    private fun setupControls() {
        barContainer = findViewById(R.id.bar_container)
        val switchIntegration = findViewById<SwitchCompat?>(R.id.switch_capture_integration)
        switchIntegration?.let {
            it.isChecked = false
            it.isEnabled = false
            it.visibility = View.GONE
        }
        findViewById<TextView?>(R.id.tv_integration_status)?.text =
            "测试条点击使用活动标定状态的点击目标与无障碍手势"

        findViewById<MaterialButton>(R.id.btn_back).setOnClickListener { finish() }
        findViewById<MaterialButton>(R.id.btn_profile_selector).setOnClickListener { showProfileSelector() }

        findViewById<Slider>(R.id.slider_bar_width).addOnChangeListener { _, value, _ ->
            updateLabel(R.id.tv_bar_width_value, value.toInt().toString())
            if (!applyingConfig) updateConfig { copy(barWidthDp = value.toInt()) }
        }
        findViewById<Slider>(R.id.slider_bar_height).addOnChangeListener { _, value, _ ->
            updateLabel(R.id.tv_bar_height_value, value.toInt().toString())
            if (!applyingConfig) updateConfig { copy(barHeightDp = value.toInt()) }
        }
        findViewById<Slider>(R.id.slider_sweep_duration).addOnChangeListener { _, value, _ ->
            updateLabel(R.id.tv_sweep_duration_value, "${value.toInt()}ms")
            if (!applyingConfig) updateConfig { copy(sweepDurationMs = value.toLong()) }
        }
        findViewById<Slider>(R.id.slider_target_start).addOnChangeListener { _, value, _ ->
            updateLabel(R.id.tv_target_start_value, String.format(Locale.US, "%.0f%%", value * 100f))
            if (!applyingConfig) updateConfig { copy(targetZoneStartRatio = value) }
        }
        findViewById<Slider>(R.id.slider_target_end).addOnChangeListener { _, value, _ ->
            updateLabel(R.id.tv_target_end_value, String.format(Locale.US, "%.0f%%", value * 100f))
            if (!applyingConfig) updateConfig { copy(targetZoneEndRatio = value) }
        }
        findViewById<Slider>(R.id.slider_click_interval).addOnChangeListener { _, value, _ ->
            updateLabel(R.id.tv_click_interval_value, "${value.toInt()}ms")
            if (!applyingConfig) updateConfig { copy(clickIntervalMs = value.toLong()) }
        }
        findViewById<Slider>(R.id.slider_cooldown).addOnChangeListener { _, value, _ ->
            updateLabel(R.id.tv_cooldown_value, "${value.toInt()}ms")
            if (!applyingConfig) updateDetector { copy(cooldownMs = value.toLong()) }
        }

        val spinner = findViewById<AppCompatSpinner>(R.id.spinner_sensitivity)
        val adapter = ArrayAdapter.createFromResource(
            this, R.array.sensitivity_modes, android.R.layout.simple_spinner_item
        )
        adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item)
        spinner.adapter = adapter
        spinner.onItemSelectedListener = object : android.widget.AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: android.widget.AdapterView<*>?, view: View?, position: Int, id: Long) {
                if (applyingConfig) return
                updateDetector { copy(sensitivityMode = if (position == 0) DetectorConfig.MODE_EDGE else DetectorConfig.MODE_LEVEL) }
            }

            override fun onNothingSelected(parent: android.widget.AdapterView<*>?) {}
        }

        findViewById<MaterialButton>(R.id.btn_target_color).setOnClickListener { cycleTargetColor() }
        findViewById<MaterialButton>(R.id.btn_indicator_color).setOnClickListener { cycleIndicatorColor() }

        findViewById<MaterialButton>(R.id.btn_start_anim).setOnClickListener {
            session?.setTestBarScanning(true)
        }
        findViewById<MaterialButton>(R.id.btn_stop_anim).setOnClickListener {
            session?.setTestBarScanning(false)
        }
        findViewById<MaterialButton>(R.id.btn_simulate_detection).setOnClickListener { simulateDetection() }
        findViewById<MaterialButton>(R.id.btn_reset).setOnClickListener { resetTest() }
        findViewById<MaterialButton?>(R.id.btn_save_test_bar)?.setOnClickListener { saveFromCommand() }
    }

    private fun updateConfig(transform: TestBarConfig.() -> TestBarConfig) {
        config = config.transform()
        updateTargetZoneLabels()
        rebuildBarKeepingAnimation()
        updateStatusDisplay()
    }

    private fun updateDetector(transform: DetectorConfig.() -> DetectorConfig) {
        detector = detector.transform()
        // Cooldown / sensitivity changes apply to the next animation run too.
        if (isAnimating) restartAnimator()
    }

    /** Called by CueRuntime when the floating ball or the button asks to save the test bar. */
    fun saveFromCommand() {
        runOnUiThread {
            val s = session ?: return@runOnUiThread
            val profile = s.activeProfile ?: return@runOnUiThread
            val result = s.saveTestBarSettings(
                profileId = profile.id,
                testBarConfig = config,
                sensitivityMode = detector.sensitivityMode,
                cooldownMs = detector.cooldownMs
            )
            toast(result.message ?: if (result.success) "测试条设置已保存" else "保存失败")
        }
    }

    private fun showProfileSelector() {
        val s = session ?: return
        val profiles = s.profiles
        val labels = profiles.map {
            if (it.id == s.activeProfileId) "${it.name}  ·  当前" else it.name
        }.toMutableList()
        labels.add("＋ 新建标定状态")
        AlertDialog.Builder(this)
            .setTitle("标定状态")
            .setItems(labels.toTypedArray()) { _, which ->
                if (which < profiles.size) {
                    val result = s.setActiveProfile(profiles[which].id)
                    if (!result.success) toast(result.message ?: "切换失败")
                } else {
                    showCreateProfileDialog()
                }
            }
            .setNegativeButton("取消", null)
            .show()
    }

    private fun showCreateProfileDialog() {
        val s = session ?: return
        val input = EditText(this).apply {
            hint = "输入标定状态名称"
            inputType = InputType.TYPE_CLASS_TEXT
            setSingleLine(true)
        }
        val dialog = AlertDialog.Builder(this)
            .setTitle("新建标定状态")
            .setView(input)
            .setPositiveButton("新建", null)
            .setNegativeButton("取消", null)
            .create()
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val result = s.createProfile(input.text.toString())
                if (result.success) {
                    toast(result.message ?: "已新建标定状态")
                    dialog.dismiss()
                } else {
                    input.error = result.message ?: "无法新建标定状态"
                    toast(result.message ?: "无法新建标定状态")
                }
            }
        }
        dialog.show()
    }

    private fun updateProfileButtonText() {
        val btn = findViewById<MaterialButton?>(R.id.btn_profile_selector) ?: return
        val name = session?.activeProfile?.name ?: "默认"
        btn.text = "配置: $name"
    }

    private fun renderBar() {
        val container = barContainer ?: return
        container.removeAllViews()
        val density = resources.displayMetrics.density
        val availableWidth = resources.displayMetrics.widthPixels - (48 * density).toInt()
        val frameWidth = min(pxFromDp(config.barWidthDp), availableWidth).coerceAtLeast(pxFromDp(120))
        val barHeight = pxFromDp(config.barHeightDp)
        val indicatorHeight = pxFromDp(config.indicatorHeightDp)
        val indicatorWidth = pxFromDp(config.indicatorWidthDp).coerceAtLeast(1)
        val frameHeight = max(barHeight, indicatorHeight) + pxFromDp(16)

        val barBgView = View(this).apply {
            layoutParams = FrameLayout.LayoutParams(frameWidth, barHeight).apply {
                gravity = Gravity.CENTER_VERTICAL
            }
            this.background = GradientDrawable().apply {
                cornerRadius = 4f * density
                setColor(config.barBackgroundColor)
            }
        }
        val zone = View(this).apply {
            this.background = GradientDrawable().apply {
                cornerRadius = 4f * density
                setColor(config.targetZoneColor)
            }
        }
        val indicator = View(this).apply {
            this.background = GradientDrawable().apply {
                cornerRadius = 2f * density
                setColor(config.indicatorColor)
            }
        }
        val frame = FrameLayout(this).apply {
            layoutParams = LinearLayout.LayoutParams(frameWidth, frameHeight).apply {
                setMargins(pxFromDp(8), pxFromDp(8), pxFromDp(8), pxFromDp(8))
            }
            addView(barBgView)
            addView(zone)
            addView(indicator)
        }
        container.addView(frame)

        barFrame = frame
        barBackgroundView = barBgView
        targetZoneView = zone
        indicatorView = indicator
        updateTargetZoneGeometry()
        positionIndicator(currentIndicatorPosition.coerceIn(0f, 1f))
    }

    private fun rebuildBarKeepingAnimation() {
        val wasAnimating = isAnimating
        renderBar()
        if (wasAnimating) restartAnimator()
    }

    private fun updateTargetZoneGeometry() {
        val frame = barFrame ?: return
        val zone = targetZoneView ?: return
        val frameWidth = frame.layoutParams.width
        val barHeight = pxFromDp(config.barHeightDp)
        val lo = min(config.targetZoneStartRatio, config.targetZoneEndRatio).coerceIn(0f, 1f)
        val hi = max(config.targetZoneStartRatio, config.targetZoneEndRatio).coerceIn(0f, 1f)
        val startX = (frameWidth * lo).toInt()
        val endX = (frameWidth * hi).toInt()
        val params = FrameLayout.LayoutParams(max(1, endX - startX), barHeight).apply {
            gravity = Gravity.START or Gravity.CENTER_VERTICAL
            leftMargin = startX
        }
        zone.layoutParams = params
    }

    private fun positionIndicator(positionRatio: Float) {
        currentIndicatorPosition = positionRatio.coerceIn(0f, 1f)
        val frame = barFrame ?: return
        val indicator = indicatorView ?: return
        val frameWidth = frame.layoutParams.width
        val indicatorWidth = pxFromDp(config.indicatorWidthDp).coerceAtLeast(1)
        val indicatorHeight = pxFromDp(config.indicatorHeightDp)
        val x = (frameWidth * currentIndicatorPosition).toInt() - indicatorWidth / 2
        val params = (indicator.layoutParams as? FrameLayout.LayoutParams)
            ?: FrameLayout.LayoutParams(indicatorWidth, indicatorHeight).apply {
                gravity = Gravity.START or Gravity.CENTER_VERTICAL
            }
        params.width = indicatorWidth
        params.height = indicatorHeight
        params.gravity = Gravity.START or Gravity.CENTER_VERTICAL
        params.leftMargin = x.coerceIn(0, max(0, frameWidth - indicatorWidth))
        indicator.layoutParams = params
        indicator.background = GradientDrawable().apply {
            cornerRadius = 2f * resources.displayMetrics.density
            setColor(config.indicatorColor)
        }
    }

    private fun checkTargetZone() {
        val lo = min(config.targetZoneStartRatio, config.targetZoneEndRatio)
        val hi = max(config.targetZoneStartRatio, config.targetZoneEndRatio)
        inTargetZone = currentIndicatorPosition in lo..hi
        val shouldTrigger = triggerRule.evaluate(
            inZone = inTargetZone,
            nowMs = SystemClock.elapsedRealtime(),
            cooldownMs = detector.cooldownMs,
            sensitivityMode = detector.sensitivityMode
        )
        if (shouldTrigger) performSimulatedClick()
        updateStatusDisplay()
    }

    private fun performSimulatedClick() {
        val s = session ?: return
        val target = s.activeProfile?.clickTarget
        if (target == null || !target.hasValidTarget()) {
            giveFeedback("点击目标无效，请先完成标定")
            return
        }
        if (ClickAccessibilityService.instance == null) {
            giveFeedback("无障碍服务未开启，无法模拟点击")
            return
        }
        if (CueRuntime.performClickAt(target.x, target.y)) {
            detectionCount++
            lastFeedback = null
            indicatorView?.let { indicator ->
                indicator.animate().scaleX(1.35f).scaleY(1.35f).setDuration(60)
                    .withEndAction { indicator.animate().scaleX(1f).scaleY(1f).setDuration(100).start() }
                    .start()
            }
        } else {
            giveFeedback("模拟点击失败，请检查无障碍服务")
        }
        updateStatusDisplay()
    }

    private fun giveFeedback(message: String) {
        lastFeedback = message
        lastFeedbackAt = SystemClock.elapsedRealtime()
        toast(message)
    }

    private fun startAnimator() {
        if (isAnimating) return
        isAnimating = true
        detectionCount = 0
        triggerRule.reset()
        currentIndicatorPosition = 0f
        positionIndicator(0f)
        val halfCycle = max(50L, config.sweepDurationMs / 2)
        sweepAnimator = android.animation.ValueAnimator.ofFloat(0f, 1f).apply {
            duration = halfCycle
            interpolator = LinearInterpolator()
            repeatCount = android.animation.ValueAnimator.INFINITE
            repeatMode = android.animation.ValueAnimator.REVERSE
            addUpdateListener { animation ->
                positionIndicator(animation.animatedValue as Float)
                checkTargetZone()
            }
            start()
        }
        updateStatusDisplay()
    }

    private fun stopAnimatorInternal() {
        isAnimating = false
        sweepAnimator?.cancel()
        sweepAnimator = null
        updateStatusDisplay()
    }

    private fun restartAnimator() {
        stopAnimatorInternal()
        startAnimator()
    }

    private fun simulateDetection() {
        performSimulatedClick()
    }

    private fun resetTest() {
        session?.setTestBarScanning(false)
        stopAnimatorInternal()
        detectionCount = 0
        triggerRule.reset()
        lastFeedback = null
        positionIndicator(0f)
        updateStatusDisplay()
    }

    private fun updateStatusDisplay() {
        val tvStatus = findViewById<TextView>(R.id.tv_status)
        val tvDetectionCount = findViewById<TextView>(R.id.tv_detection_count)
        val tvPosition = findViewById<TextView>(R.id.tv_indicator_position)
        val feedback = lastFeedback
        val statusText = if (feedback != null && SystemClock.elapsedRealtime() - lastFeedbackAt < 1600) {
            feedback
        } else if (isAnimating) {
            if (inTargetZone) "🟢 指示器在目标区内" else "🔵 指示器扫描中..."
        } else {
            "🔴 动画已停止"
        }
        tvStatus.text = statusText
        tvDetectionCount.text = "触发次数: $detectionCount"
        tvPosition.text = String.format(Locale.US, "指示器位置: %.1f%%", currentIndicatorPosition * 100f)
    }

    private fun updateAllLabels() {
        updateLabel(R.id.tv_bar_width_value, config.barWidthDp.toString())
        updateLabel(R.id.tv_bar_height_value, config.barHeightDp.toString())
        updateLabel(R.id.tv_sweep_duration_value, "${config.sweepDurationMs}ms")
        updateLabel(R.id.tv_click_interval_value, "${config.clickIntervalMs}ms")
        updateLabel(R.id.tv_cooldown_value, "${detector.cooldownMs}ms")
        updateTargetZoneLabels()
    }

    private fun updateTargetZoneLabels() {
        updateLabel(R.id.tv_target_start_value, String.format(Locale.US, "%.0f%%", config.targetZoneStartRatio * 100f))
        updateLabel(R.id.tv_target_end_value, String.format(Locale.US, "%.0f%%", config.targetZoneEndRatio * 100f))
    }

    private fun updateLabel(viewId: Int, text: String) {
        findViewById<TextView>(viewId).text = text
    }

    private fun cycleTargetColor() {
        val colors = intArrayOf(
            0xFFFF5722.toInt(), 0xFFE91E63.toInt(), 0xFF9C27B0.toInt(), 0xFF3F51B5.toInt(),
            0xFF2196F3.toInt(), 0xFF00BCD4.toInt(), 0xFF009688.toInt(), 0xFF4CAF50.toInt(),
            0xFF8BC34A.toInt(), 0xFFCDDC39.toInt(), 0xFFFFEB3B.toInt(), 0xFFFFC107.toInt()
        )
        val index = colors.indexOf(config.targetZoneColor)
        config = config.copy(targetZoneColor = colors[(index + 1) % colors.size])
        updateTargetColorButton()
        rebuildBarKeepingAnimation()
    }

    private fun cycleIndicatorColor() {
        val colors = intArrayOf(
            0xFF2196F3.toInt(), 0xFF4CAF50.toInt(), 0xFFFF5722.toInt(), 0xFFE91E63.toInt(),
            0xFF9C27B0.toInt(), 0xFFFFEB3B.toInt(), 0xFF00BCD4.toInt(), 0xFF795548.toInt()
        )
        val index = colors.indexOf(config.indicatorColor)
        config = config.copy(indicatorColor = colors[(index + 1) % colors.size])
        updateIndicatorColorButton()
        indicatorView?.background = GradientDrawable().apply {
            cornerRadius = 2f * resources.displayMetrics.density
            setColor(config.indicatorColor)
        }
    }

    private fun updateTargetColorButton() {
        val btn = findViewById<MaterialButton>(R.id.btn_target_color)
        btn.backgroundTintList = android.content.res.ColorStateList.valueOf(config.targetZoneColor)
        btn.text = "目标色"
    }

    private fun updateIndicatorColorButton() {
        val btn = findViewById<MaterialButton>(R.id.btn_indicator_color)
        btn.backgroundTintList = android.content.res.ColorStateList.valueOf(config.indicatorColor)
        btn.text = "指示器色"
    }

    private fun pxFromDp(dp: Int): Int = (dp * resources.displayMetrics.density + 0.5f).toInt()

    private fun toast(message: String) {
        Toast.makeText(this, message, Toast.LENGTH_SHORT).show()
    }

    companion object {
        @Volatile
        @JvmStatic
        var instance: TestBarActivity? = null
            private set
    }
}
