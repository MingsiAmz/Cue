package com.mingsiamz.cue.session

import com.mingsiamz.cue.config.CalibrationProfile
import com.mingsiamz.cue.config.ClickTarget
import com.mingsiamz.cue.config.DetectorConfig
import com.mingsiamz.cue.config.HSVRange
import com.mingsiamz.cue.config.TestBarConfig
import java.util.UUID

/**
 * Platform-free trigger rule shared by live detection and the test bar.
 *
 * The first in-zone evaluation is the rising edge for EDGE mode. While the indicator
 * remains in the zone no additional EDGE trigger is produced. LEVEL mode may trigger again
 * inside the same visit once the cooldown has elapsed.
 */
class TriggerRule {
    private var wasInZone = false
    private var lastTriggerAt: Long? = null

    fun reset() {
        wasInZone = false
        lastTriggerAt = null
    }

    fun evaluate(
        inZone: Boolean,
        nowMs: Long,
        cooldownMs: Long,
        sensitivityMode: Int
    ): Boolean {
        val previouslyInZone = wasInZone
        wasInZone = inZone
        if (!inZone) return false
        if (sensitivityMode == DetectorConfig.MODE_EDGE && previouslyInZone) return false
        val last = lastTriggerAt
        if (last != null && nowMs - last < cooldownMs) return false
        lastTriggerAt = nowMs
        return true
    }
}

enum class CaptureState { IDLE, AUTHORIZING, RUNNING }

enum class AuthPurpose { CAPTURE, CALIBRATION_FRAME }

sealed interface CueEffect {
    data object RequestCaptureAuthorization : CueEffect
    data object StartCaptureService : CueEffect
    data object StopCaptureService : CueEffect
    data object StopFloatingBallService : CueEffect
    data object RequestAccessibilityScreenshot : CueEffect
    data object RequestCalibrationAuthorization : CueEffect
    data object StartCalibrationFrameCapture : CueEffect
    data object RequestProjectionCalibrationFrame : CueEffect
    data object PauseDetection : CueEffect
    data object ResumeDetection : CueEffect
    data object SaveTestBarRequested : CueEffect
    data class ShowMessage(val message: String) : CueEffect
}

data class CueResult(
    val success: Boolean,
    val message: String? = null,
    val profileId: String? = null
)

/** The three calibration values that saving is allowed to change. */
data class CalibrationDraft(
    val roiLeft: Int,
    val roiTop: Int,
    val roiRight: Int,
    val roiBottom: Int,
    val hsvRange: HSVRange,
    val clickTarget: ClickTarget
) {
    fun hasValidRoi(): Boolean = roiRight > roiLeft && roiBottom > roiTop
    fun hasValidTarget(): Boolean = clickTarget.hasValidTarget()

    companion object {
        fun fromProfile(profile: CalibrationProfile): CalibrationDraft {
            val c = profile.detectorConfig
            return CalibrationDraft(
                roiLeft = c.roiLeft,
                roiTop = c.roiTop,
                roiRight = c.roiRight,
                roiBottom = c.roiBottom,
                hsvRange = c.hsvRange,
                clickTarget = profile.clickTarget
            )
        }
    }
}

/**
 * The single pure-Kotlin seam of the app. It owns calibration profiles and all
 * capture / calibration / test-bar session state. Android services are thin adapters
 * that translate platform callbacks into calls on this class and execute the returned
 * effects.
 */
class CueSession(
    initialProfiles: List<CalibrationProfile> = emptyList(),
    initialActiveProfileId: String? = null,
    private val wallClock: () -> Long = { System.currentTimeMillis() },
    private val idFactory: () -> String = { UUID.randomUUID().toString() },
    private val persistProfiles: (List<CalibrationProfile>, String?) -> Unit = { _, _ -> }
) {
    private val listeners = mutableListOf<(CueSession) -> Unit>()

    var profiles: List<CalibrationProfile> = initialProfiles.toList()
        private set

    var activeProfileId: String? = initialActiveProfileId
        private set

    val activeProfile: CalibrationProfile?
        get() = profiles.firstOrNull { it.id == activeProfileId } ?: profiles.firstOrNull()

    var floatingBallVisible: Boolean = false
        private set

    var captureState: CaptureState = CaptureState.IDLE
        private set

    var pendingAuthorizationPurpose: AuthPurpose? = null
        private set

    var isDetectionPaused: Boolean = false
        private set

    var isCalibrating: Boolean = false
        private set

    var calibrationPreferredProfileId: String? = null
        private set

    var calibrationPreferredName: String? = null
        private set

    var isTestBarOpen: Boolean = false
        private set

    var isTestBarScanning: Boolean = false
        private set

    private var ballVisibleBeforeCalibration = false

    init {
        var changed = false
        if (profiles.isEmpty()) {
            val default = CalibrationProfile.createDefault("默认配置")
            profiles = listOf(default)
            activeProfileId = default.id
            changed = true
        } else if (profiles.none { it.id == activeProfileId }) {
            activeProfileId = profiles.first().id
            changed = true
        }
        if (changed) persist()
    }

    // ---------------------------------------------------------------------
    // Observation / persistence
    // ---------------------------------------------------------------------

    fun addListener(listener: (CueSession) -> Unit) {
        if (!listeners.contains(listener)) listeners.add(listener)
    }

    fun removeListener(listener: (CueSession) -> Unit) {
        listeners.remove(listener)
    }

    /** Registers and immediately delivers the current state. */
    fun observe(listener: (CueSession) -> Unit) {
        addListener(listener)
        listener(this)
    }

    private fun notifyListeners() {
        listeners.toList().forEach { it(this) }
    }

    private fun persist() {
        persistProfiles(profiles, activeProfileId)
    }

    private fun commitProfiles() {
        persist()
        notifyListeners()
    }

    private fun commitState() {
        notifyListeners()
    }

    // ---------------------------------------------------------------------
    // Floating ball
    // ---------------------------------------------------------------------

    fun setFloatingBallVisible(visible: Boolean) {
        if (floatingBallVisible == visible) return
        floatingBallVisible = visible
        commitState()
    }

    /** Closing the floating ball must never stop or pause capture. */
    fun requestCloseFloatingBall(): List<CueEffect> {
        if (!floatingBallVisible) return emptyList()
        floatingBallVisible = false
        commitState()
        return listOf(CueEffect.StopFloatingBallService)
    }

    fun onFloatingBallServiceDestroyed() {
        if (!floatingBallVisible) return
        floatingBallVisible = false
        commitState()
    }

    // ---------------------------------------------------------------------
    // Capture session
    // ---------------------------------------------------------------------

    fun requestCaptureStart(): List<CueEffect> {
        return when (captureState) {
            CaptureState.RUNNING, CaptureState.AUTHORIZING -> emptyList()
            CaptureState.IDLE -> {
                if (isCalibrating) return listOf(CueEffect.ShowMessage("标定中，暂不能开始捕获"))
                captureState = CaptureState.AUTHORIZING
                pendingAuthorizationPurpose = AuthPurpose.CAPTURE
                commitState()
                listOf(CueEffect.RequestCaptureAuthorization)
            }
        }
    }

    fun onCaptureAuthorizationResult(granted: Boolean): List<CueEffect> {
        if (pendingAuthorizationPurpose != AuthPurpose.CAPTURE) return emptyList()
        pendingAuthorizationPurpose = null
        if (granted) {
            captureState = CaptureState.RUNNING
            commitState()
            return listOf(CueEffect.StartCaptureService)
        }
        captureState = CaptureState.IDLE
        commitState()
        return listOf(CueEffect.ShowMessage("未获得屏幕捕获授权，未开始捕获"))
    }

    /** Stops capture. A running single-frame calibration keeps its frozen frame. */
    fun stopCapture(): List<CueEffect> {
        val wasRunning = captureState == CaptureState.RUNNING
        if (captureState == CaptureState.IDLE && pendingAuthorizationPurpose == null) return emptyList()
        captureState = CaptureState.IDLE
        if (pendingAuthorizationPurpose == AuthPurpose.CAPTURE) pendingAuthorizationPurpose = null
        isDetectionPaused = false
        commitState()
        return if (wasRunning) listOf(CueEffect.StopCaptureService) else emptyList()
    }

    /** Called by the Android capture service when its projection ends on its own. */
    fun onCaptureServiceStopped() {
        if (captureState != CaptureState.RUNNING) return
        captureState = CaptureState.IDLE
        isDetectionPaused = false
        commitState()
    }

    // ---------------------------------------------------------------------
    // Calibration session
    // ---------------------------------------------------------------------

    /**
     * Enters calibration. With capture running the caller freezes the next projection
     * frame; otherwise it takes one accessibility screenshot, falling back to a one-shot
     * projection authorization when the screenshot is unavailable.
     */
    fun requestCalibration(
        accessibilityScreenshotAvailable: Boolean,
        preferredProfileId: String? = null,
        preferredName: String? = null
    ): List<CueEffect> {
        if (isCalibrating) return emptyList()
        if (pendingAuthorizationPurpose != null) {
            return listOf(CueEffect.ShowMessage("请先完成屏幕捕获授权"))
        }
        isCalibrating = true
        calibrationPreferredProfileId = preferredProfileId?.takeIf { id -> profiles.any { it.id == id } }
        calibrationPreferredName = preferredName?.trim()?.takeIf { it.isNotEmpty() }
        ballVisibleBeforeCalibration = floatingBallVisible
        floatingBallVisible = false
        isDetectionPaused = captureState == CaptureState.RUNNING
        if (captureState == CaptureState.RUNNING) {
            commitState()
            return listOf(CueEffect.PauseDetection, CueEffect.RequestProjectionCalibrationFrame)
        }
        if (accessibilityScreenshotAvailable) {
            commitState()
            return listOf(CueEffect.RequestAccessibilityScreenshot)
        }
        pendingAuthorizationPurpose = AuthPurpose.CALIBRATION_FRAME
        commitState()
        return listOf(CueEffect.RequestCalibrationAuthorization)
    }

    fun onCalibrationAuthorizationResult(granted: Boolean): List<CueEffect> {
        if (pendingAuthorizationPurpose != AuthPurpose.CALIBRATION_FRAME) return emptyList()
        pendingAuthorizationPurpose = null
        if (!isCalibrating) return emptyList()
        if (granted) {
            commitState()
            return listOf(CueEffect.StartCalibrationFrameCapture)
        }
        val effects = cancelCalibrationInternal()
        return effects + CueEffect.ShowMessage("未获得屏幕捕获授权，标定已取消")
    }

    /** Accessibility screenshot was unavailable or failed; fall back to system consent. */
    fun onAccessibilityScreenshotFailed(): List<CueEffect> {
        if (!isCalibrating || captureState == CaptureState.RUNNING) return emptyList()
        if (pendingAuthorizationPurpose != null) return emptyList()
        pendingAuthorizationPurpose = AuthPurpose.CALIBRATION_FRAME
        commitState()
        return listOf(CueEffect.RequestCalibrationAuthorization)
    }

    /**
     * Saves calibration values into a brand-new state. Only ROI / HSV / click target
     * are written; all other settings start from their defaults.
     */
    fun saveCalibrationAsNew(name: String, draft: CalibrationDraft): CueResult {
        val cleanName = name.trim()
        validateName(cleanName, excludeId = null)?.let { return CueResult(false, it) }
        validateDraft(draft)?.let { return CueResult(false, it) }
        val now = wallClock()
        val base = CalibrationProfile(
            id = idFactory(),
            name = cleanName,
            detectorConfig = DetectorConfig.DEFAULT,
            clickTarget = ClickTarget(),
            createdAt = now,
            updatedAt = now,
            testBarConfig = TestBarConfig.DEFAULT
        )
        val created = base.copy(
            detectorConfig = base.detectorConfig.copy(
                roiLeft = draft.roiLeft,
                roiTop = draft.roiTop,
                roiRight = draft.roiRight,
                roiBottom = draft.roiBottom,
                hsvRange = draft.hsvRange
            ),
            clickTarget = draft.clickTarget
        )
        profiles = profiles + created
        activeProfileId = created.id
        commitProfiles()
        return CueResult(true, "已保存为「$cleanName」", created.id)
    }

    /**
     * Overwrites only ROI / HSV / click target of an existing state. Test bar settings,
     * sensitivity and cooldown are deliberately preserved.
     */
    fun overwriteCalibration(profileId: String, draft: CalibrationDraft): CueResult {
        validateDraft(draft)?.let { return CueResult(false, it) }
        val existing = profiles.firstOrNull { it.id == profileId }
            ?: return CueResult(false, "标定状态不存在")
        val updated = existing.copy(
            detectorConfig = existing.detectorConfig.copy(
                roiLeft = draft.roiLeft,
                roiTop = draft.roiTop,
                roiRight = draft.roiRight,
                roiBottom = draft.roiBottom,
                hsvRange = draft.hsvRange
            ),
            clickTarget = draft.clickTarget,
            updatedAt = wallClock()
        )
        profiles = profiles.map { if (it.id == profileId) updated else it }
        activeProfileId = profileId
        commitProfiles()
        return CueResult(true, "已覆盖「${existing.name}」并设为当前状态", profileId)
    }

    /** Removes an in-progress calibration without touching capture or profiles. */
    fun cancelCalibration(message: String? = null): List<CueEffect> {
        if (!isCalibrating) return emptyList()
        val effects = cancelCalibrationInternal()
        return if (message != null) effects + CueEffect.ShowMessage(message) else effects
    }

    private fun cancelCalibrationInternal(): List<CueEffect> {
        val hadRunningCapture = captureState == CaptureState.RUNNING
        if (pendingAuthorizationPurpose == AuthPurpose.CALIBRATION_FRAME) {
            pendingAuthorizationPurpose = null
        }
        isCalibrating = false
        calibrationPreferredProfileId = null
        calibrationPreferredName = null
        isDetectionPaused = false
        floatingBallVisible = ballVisibleBeforeCalibration
        commitState()
        return if (hadRunningCapture) listOf(CueEffect.ResumeDetection) else emptyList()
    }

    /** Called after the overlay has already saved or the user dismissed the save panel. */
    fun finishCalibration(): List<CueEffect> {
        if (!isCalibrating) return emptyList()
        val captureWasRunning = captureState == CaptureState.RUNNING
        isCalibrating = false
        calibrationPreferredProfileId = null
        calibrationPreferredName = null
        isDetectionPaused = false
        if (pendingAuthorizationPurpose == AuthPurpose.CALIBRATION_FRAME) {
            pendingAuthorizationPurpose = null
        }
        floatingBallVisible = ballVisibleBeforeCalibration
        commitState()
        return if (captureWasRunning) listOf(CueEffect.ResumeDetection) else emptyList()
    }

    // ---------------------------------------------------------------------
    // Profile operations
    // ---------------------------------------------------------------------

    fun getProfile(profileId: String): CalibrationProfile? = profiles.firstOrNull { it.id == profileId }

    fun nameExists(name: String, excludeId: String? = null): Boolean {
        val clean = name.trim()
        return profiles.any { it.id != excludeId && it.name == clean }
    }

    private fun validateName(clean: String, excludeId: String?): String? {
        if (clean.isEmpty()) return "请输入标定状态名称"
        if (profiles.any { it.id != excludeId && it.name == clean }) return "标定状态名称已存在"
        return null
    }

    private fun validateDraft(draft: CalibrationDraft): String? {
        if (!draft.hasValidRoi()) return "标定数据不完整：请选择有效的检测区域"
        if (!draft.hasValidTarget()) return "标定数据不完整：请选择点击目标"
        return null
    }

    /** Creates an empty state with defaults; used by the test bar "new state" entry. */
    fun createProfile(name: String): CueResult {
        val clean = name.trim()
        validateName(clean, excludeId = null)?.let { return CueResult(false, it) }
        val now = wallClock()
        val created = CalibrationProfile.createDefault(clean).copy(
            id = idFactory(),
            createdAt = now,
            updatedAt = now,
            testBarConfig = TestBarConfig.DEFAULT
        )
        profiles = profiles + created
        activeProfileId = created.id
        commitProfiles()
        return CueResult(true, "已新建「$clean」", created.id)
    }

    fun renameProfile(profileId: String, newName: String): CueResult {
        val clean = newName.trim()
        validateName(clean, excludeId = profileId)?.let { return CueResult(false, it) }
        val existing = profiles.firstOrNull { it.id == profileId }
            ?: return CueResult(false, "标定状态不存在")
        if (existing.name == clean) return CueResult(true, null, profileId)
        val updated = existing.copy(name = clean, updatedAt = wallClock())
        profiles = profiles.map { if (it.id == profileId) updated else it }
        commitProfiles()
        return CueResult(true, "已重命名为「$clean」", profileId)
    }

    fun deleteProfile(profileId: String): CueResult {
        val existing = profiles.firstOrNull { it.id == profileId }
            ?: return CueResult(false, "标定状态不存在")
        val remaining = profiles.filterNot { it.id == profileId }.toMutableList()
        var newActive = activeProfileId
        if (remaining.isEmpty()) {
            val now = wallClock()
            val default = CalibrationProfile.createDefault("默认配置").copy(
                id = idFactory(),
                createdAt = now,
                updatedAt = now,
                testBarConfig = TestBarConfig.DEFAULT
            )
            remaining.add(default)
            newActive = default.id
        } else if (newActive == profileId || remaining.none { it.id == newActive }) {
            newActive = remaining.first().id
        }
        profiles = remaining
        activeProfileId = newActive
        commitProfiles()
        return CueResult(true, "已删除「${existing.name}」", activeProfileId)
    }

    fun setActiveProfile(profileId: String): CueResult {
        if (profiles.none { it.id == profileId }) return CueResult(false, "标定状态不存在")
        if (activeProfileId == profileId) return CueResult(true, null, profileId)
        activeProfileId = profileId
        commitProfiles()
        return CueResult(true, null, profileId)
    }

    /**
     * Saves test bar settings, sensitivity mode and cooldown into one profile.
     * ROI, HSV range and click target are copied from the current record unchanged.
     */
    fun saveTestBarSettings(
        profileId: String?,
        testBarConfig: TestBarConfig,
        sensitivityMode: Int,
        cooldownMs: Long
    ): CueResult {
        val id = profileId ?: activeProfileId ?: return CueResult(false, "当前没有激活的标定状态")
        val existing = profiles.firstOrNull { it.id == id }
            ?: return CueResult(false, "标定状态不存在")
        if (sensitivityMode != DetectorConfig.MODE_EDGE && sensitivityMode != DetectorConfig.MODE_LEVEL) {
            return CueResult(false, "灵敏度模式无效")
        }
        if (cooldownMs < 0) return CueResult(false, "防抖冷却时间无效")
        val cleanBar = normalizeTestBar(testBarConfig)
        val updated = existing.copy(
            detectorConfig = existing.detectorConfig.copy(
                sensitivityMode = sensitivityMode,
                cooldownMs = cooldownMs
            ),
            testBarConfig = cleanBar,
            updatedAt = wallClock()
        )
        profiles = profiles.map { if (it.id == id) updated else it }
        commitProfiles()
        return CueResult(true, "已保存测试条设置到「${existing.name}」", id)
    }

    private fun normalizeTestBar(config: TestBarConfig): TestBarConfig {
        val start = config.targetZoneStartRatio.coerceIn(0f, 1f)
        val end = config.targetZoneEndRatio.coerceIn(0f, 1f)
        val lo = minOf(start, end)
        val hi = maxOf(start, end)
        return config.copy(
            barWidthDp = config.barWidthDp.coerceAtLeast(1),
            barHeightDp = config.barHeightDp.coerceAtLeast(1),
            indicatorWidthDp = config.indicatorWidthDp.coerceAtLeast(1),
            indicatorHeightDp = config.indicatorHeightDp.coerceAtLeast(1),
            sweepDurationMs = config.sweepDurationMs.coerceAtLeast(1L),
            targetZoneStartRatio = lo,
            targetZoneEndRatio = hi,
            clickIntervalMs = config.clickIntervalMs.coerceAtLeast(0L)
        )
    }

    // ---------------------------------------------------------------------
    // Test bar session commands (from floating ball while it is open)
    // ---------------------------------------------------------------------

    fun onTestBarOpened() {
        if (isTestBarOpen) return
        isTestBarOpen = true
        isTestBarScanning = false
        commitState()
    }

    fun onTestBarClosed() {
        if (!isTestBarOpen) return
        isTestBarOpen = false
        isTestBarScanning = false
        commitState()
    }

    fun setTestBarScanning(scanning: Boolean) {
        if (!isTestBarOpen) return
        if (isTestBarScanning == scanning) return
        isTestBarScanning = scanning
        commitState()
    }

    fun requestToggleTestBarScan(): List<CueEffect> {
        if (!isTestBarOpen) return listOf(CueEffect.ShowMessage("请先打开测试条"))
        isTestBarScanning = !isTestBarScanning
        commitState()
        return emptyList()
    }

    fun requestSaveTestBar(): List<CueEffect> {
        if (!isTestBarOpen) return listOf(CueEffect.ShowMessage("请先打开测试条"))
        return listOf(CueEffect.SaveTestBarRequested)
    }
}
