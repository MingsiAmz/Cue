package com.mingsiamz.cue.session

import com.mingsiamz.cue.config.CalibrationProfile
import com.mingsiamz.cue.config.ClickTarget
import com.mingsiamz.cue.config.DetectorConfig
import com.mingsiamz.cue.config.HSVRange
import com.mingsiamz.cue.config.TestBarConfig
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TriggerRuleTest {

    @Test
    fun edge_triggersOnlyOnFirstEntryAndNotWhileStayingInside() {
        val rule = TriggerRule()
        assertTrue(rule.evaluate(true, 0, 1000, DetectorConfig.MODE_EDGE))
        assertFalse(rule.evaluate(true, 2000, 1000, DetectorConfig.MODE_EDGE))
        assertFalse(rule.evaluate(true, 9000, 1000, DetectorConfig.MODE_EDGE))
        assertFalse(rule.evaluate(false, 9500, 1000, DetectorConfig.MODE_EDGE))
        assertTrue(rule.evaluate(true, 9600, 1000, DetectorConfig.MODE_EDGE))
    }

    @Test
    fun edge_tooEarlyReentryIsSuppressedUntilAnotherEntry() {
        val rule = TriggerRule()
        assertTrue(rule.evaluate(true, 1000, 500, DetectorConfig.MODE_EDGE))
        assertFalse(rule.evaluate(false, 1100, 500, DetectorConfig.MODE_EDGE))
        // Back inside before cooldown: no trigger and the visit is now "in zone".
        assertFalse(rule.evaluate(true, 1200, 500, DetectorConfig.MODE_EDGE))
        // Cooldown has elapsed, but edge was already consumed by the failed entry.
        assertFalse(rule.evaluate(true, 5000, 500, DetectorConfig.MODE_EDGE))
        assertFalse(rule.evaluate(false, 5100, 500, DetectorConfig.MODE_EDGE))
        assertTrue(rule.evaluate(true, 5200, 500, DetectorConfig.MODE_EDGE))
    }

    @Test
    fun level_repeatsInsideZoneAtCooldownBoundaries() {
        val rule = TriggerRule()
        assertTrue(rule.evaluate(true, 0, 1000, DetectorConfig.MODE_LEVEL))
        assertFalse(rule.evaluate(true, 999, 1000, DetectorConfig.MODE_LEVEL))
        assertTrue(rule.evaluate(true, 1000, 1000, DetectorConfig.MODE_LEVEL))
        assertFalse(rule.evaluate(true, 1499, 1000, DetectorConfig.MODE_LEVEL))
        assertFalse(rule.evaluate(true, 1500, 1000, DetectorConfig.MODE_LEVEL))
        assertTrue(rule.evaluate(true, 2000, 1000, DetectorConfig.MODE_LEVEL))
    }

    @Test
    fun level_cooldownSurvivesLeavingTheZone() {
        val rule = TriggerRule()
        assertTrue(rule.evaluate(true, 0, 1000, DetectorConfig.MODE_LEVEL))
        assertFalse(rule.evaluate(false, 100, 1000, DetectorConfig.MODE_LEVEL))
        assertFalse(rule.evaluate(true, 700, 1000, DetectorConfig.MODE_LEVEL))
        assertTrue(rule.evaluate(true, 1000, 1000, DetectorConfig.MODE_LEVEL))
    }

    @Test
    fun zeroCooldownAllowsEveryInZoneEvaluationInLevelMode() {
        val rule = TriggerRule()
        assertTrue(rule.evaluate(true, 10, 0, DetectorConfig.MODE_LEVEL))
        assertTrue(rule.evaluate(true, 10, 0, DetectorConfig.MODE_LEVEL))
        assertTrue(rule.evaluate(true, 10, 0, DetectorConfig.MODE_LEVEL))
    }

    @Test
    fun reset_forgetsLastTriggerAndInZoneState() {
        val rule = TriggerRule()
        assertTrue(rule.evaluate(true, 0, 1000, DetectorConfig.MODE_EDGE))
        assertFalse(rule.evaluate(true, 100, 1000, DetectorConfig.MODE_EDGE))
        rule.reset()
        assertTrue(rule.evaluate(true, 100, 1000, DetectorConfig.MODE_EDGE))
    }
}

class CueSessionTest {

    private val start = 1_000L

    private fun profile(
        id: String,
        name: String,
        roiRight: Int = 200,
        targetX: Float = 120f,
        targetY: Float = 220f,
        cooldownMs: Long = 500,
        sensitivity: Int = DetectorConfig.MODE_LEVEL,
        bar: TestBarConfig = TestBarConfig.DEFAULT
    ) = CalibrationProfile(
        id = id,
        name = name,
        detectorConfig = DetectorConfig(
            roiLeft = 10,
            roiTop = 20,
            roiRight = roiRight,
            roiBottom = 120,
            hsvRange = HSVRange(hMin = 10f, hMax = 30f, sMin = 0.5f, sMax = 0.9f, vMin = 0.4f, vMax = 0.8f),
            cooldownMs = cooldownMs,
            sensitivityMode = sensitivity
        ),
        clickTarget = ClickTarget(targetX, targetY),
        createdAt = 111L,
        updatedAt = 222L,
        testBarConfig = bar,
        schemaVersion = CalibrationProfile.CURRENT_SCHEMA_VERSION
    )

    private fun draft(roiRight: Int = 300, targetX: Float = 88f, targetY: Float = 99f) = CalibrationDraft(
        roiLeft = 5,
        roiTop = 6,
        roiRight = roiRight,
        roiBottom = 77,
        hsvRange = HSVRange(hMin = 40f, hMax = 60f, sMin = 0.2f, sMax = 0.7f, vMin = 0.3f, vMax = 0.9f),
        clickTarget = ClickTarget(targetX, targetY)
    )

    private class Harness(
        initial: List<CalibrationProfile>,
        activeId: String? = initial.firstOrNull()?.id
    ) {
        var now: Long = 1_000L
        var idCounter = 0
        val persistedProfiles = mutableListOf<List<CalibrationProfile>>()
        val persistedActive = mutableListOf<String?>()
        var notifications = 0
        val session = CueSession(
            initialProfiles = initial,
            initialActiveProfileId = activeId,
            wallClock = { now },
            idFactory = { "new-${++idCounter}" },
            persistProfiles = { p, active ->
                persistedProfiles.add(p)
                persistedActive.add(active)
            }
        ).also { s -> s.addListener { notifications++ } }
    }

    // ---- TriggerRule + shared trigger config ------------------------------------------------

    // ---- profile initialization / persistence ---------------------------------------------

    @Test
    fun emptyInitialStateCreatesOneDefaultProfileAndPersistsIt() {
        val h = Harness(emptyList(), null)
        val p = h.session.profiles.single()
        assertEquals("默认配置", p.name)
        assertEquals(p.id, h.session.activeProfileId)
        assertEquals(TestBarConfig.DEFAULT, p.testBarConfig)
        assertEquals(DetectorConfig.MODE_LEVEL, p.detectorConfig.sensitivityMode)
        assertTrue(p.detectorConfig.hsvRange.hMax > p.detectorConfig.hsvRange.hMin)
        assertEquals(1, h.persistedProfiles.size)
        assertEquals(listOf(p.id), h.persistedActive)
    }

    @Test
    fun invalidInitialActiveIdFallsBackToFirstProfile() {
        val a = profile("a", "甲")
        val b = profile("b", "乙")
        val h = Harness(listOf(a, b), "missing")
        assertEquals("a", h.session.activeProfileId)
        assertEquals("a", h.persistedActive.single())
    }

    @Test
    fun validInitialStateIsNotRewritten() {
        val p = profile("p", "原配置")
        val h = Harness(listOf(p), "p")
        assertTrue(h.persistedProfiles.isEmpty())
        assertEquals("原配置", h.session.activeProfile?.name)
        assertEquals(0, h.notifications)
    }

    @Test
    fun observeDeliversCurrentStateImmediatelyAndFutureChanges() {
        val p = profile("p", "甲")
        val h = Harness(listOf(p), "p")
        val seen = mutableListOf<String?>()
        val listener: (CueSession) -> Unit = { seen.add(it.activeProfileId) }
        h.session.observe(listener)
        assertEquals(listOf("p"), seen)
        assertTrue(h.session.renameProfile("p", "乙").success)
        assertEquals(listOf("p", "p"), seen) // active id unchanged, state listener notified
        h.session.removeListener(listener)
        h.session.renameProfile("p", "丙")
        assertEquals(2, seen.size)
    }

    // ---- calibration save / overwrite ------------------------------------------------------

    @Test
    fun saveCalibrationAsNewTrimsNameUsesDefaultsAndActivatesIt() {
        val existing = profile("p1", "已有")
        val h = Harness(listOf(existing), "p1")
        h.now = 5_000L
        val result = h.session.saveCalibrationAsNew("  新状态  ", draft())
        assertTrue(result.success)
        assertEquals("new-1", result.profileId)
        assertEquals(2, h.session.profiles.size)
        val created = h.session.getProfile("new-1")!!
        assertEquals("新状态", created.name)
        assertEquals(5_000L, created.createdAt)
        assertEquals(5_000L, created.updatedAt)
        assertEquals(5, created.detectorConfig.roiLeft)
        assertEquals(77, created.detectorConfig.roiBottom)
        assertEquals(draft().hsvRange, created.detectorConfig.hsvRange)
        assertEquals(ClickTarget(88f, 99f), created.clickTarget)
        assertEquals(TestBarConfig.DEFAULT, created.testBarConfig)
        assertEquals(DetectorConfig.MODE_LEVEL, created.detectorConfig.sensitivityMode)
        assertEquals("new-1", h.session.activeProfileId)
        assertEquals("new-1", h.persistedActive.last())
        assertEquals(listOf(existing.id, "new-1"), h.persistedProfiles.last().map { it.id })
    }

    @Test
    fun saveCalibrationRejectsBlankDuplicateInvalidRoiAndTarget() {
        val h = Harness(listOf(profile("p1", "已有")))
        val before = h.session.profiles
        assertFalse(h.session.saveCalibrationAsNew("   ", draft()).success)
        assertFalse(h.session.saveCalibrationAsNew("已有", draft()).success)
        assertFalse(h.session.saveCalibrationAsNew("已有 ", draft()).success)
        assertFalse(h.session.saveCalibrationAsNew("x", draft(roiRight = 5)).success)
        assertFalse(h.session.saveCalibrationAsNew("x", draft(targetX = 0f)).success)
        assertFalse(h.session.saveCalibrationAsNew("x", draft(targetY = -1f)).success)
        assertEquals(before, h.session.profiles)
        assertEquals("p1", h.session.activeProfileId)
        assertTrue(h.persistedProfiles.isEmpty())
    }

    @Test
    fun overwriteCalibrationWritesOnlyCalibrationValuesAndPreservesIdentityAndTestBar() {
        val customBar = TestBarConfig.DEFAULT.copy(sweepDurationMs = 4321, targetZoneStartRatio = 0.2f)
        val h = Harness(listOf(profile("p2", "乙", cooldownMs = 777, sensitivity = DetectorConfig.MODE_EDGE, bar = customBar), profile("p1", "甲")), "p1")
        h.now = 9_000L
        val result = h.session.overwriteCalibration("p2", draft())
        assertTrue(result.success)
        val updated = h.session.getProfile("p2")!!
        assertEquals("乙", updated.name)
        assertEquals(111L, updated.createdAt)
        assertEquals(9_000L, updated.updatedAt)
        assertEquals(customBar, updated.testBarConfig)
        assertEquals(777L, updated.detectorConfig.cooldownMs)
        assertEquals(DetectorConfig.MODE_EDGE, updated.detectorConfig.sensitivityMode)
        assertEquals(5, updated.detectorConfig.roiLeft)
        assertEquals(draft().hsvRange, updated.detectorConfig.hsvRange)
        assertEquals(ClickTarget(88f, 99f), updated.clickTarget)
        assertEquals("p2", h.session.activeProfileId)
        assertEquals("p2", h.persistedActive.last())
    }

    @Test
    fun overwriteCalibrationRejectsMissingProfileAndInvalidDraft() {
        val h = Harness(listOf(profile("p1", "甲")))
        assertFalse(h.session.overwriteCalibration("missing", draft()).success)
        assertFalse(h.session.overwriteCalibration("p1", draft(targetX = 0f)).success)
        assertEquals("p1", h.session.activeProfileId)
        assertEquals(222L, h.session.activeProfile!!.updatedAt)
    }

    @Test
    fun calibrationSaveAndFinishRestoreBallAndResumeCaptureWithoutNewAuthorization() {
        val p = profile("p1", "甲")
        val h = Harness(listOf(p), "p1")
        h.session.setFloatingBallVisible(true)
        assertTrue(h.session.requestCaptureStart().contains(CueEffect.RequestCaptureAuthorization))
        assertTrue(h.session.onCaptureAuthorizationResult(true).contains(CueEffect.StartCaptureService))
        assertEquals(CaptureState.RUNNING, h.session.captureState)

        val effects = h.session.requestCalibration(accessibilityScreenshotAvailable = true)
        assertEquals(listOf(CueEffect.PauseDetection, CueEffect.RequestProjectionCalibrationFrame), effects)
        assertTrue(h.session.isCalibrating)
        assertTrue(h.session.isDetectionPaused)
        assertFalse(h.session.floatingBallVisible)
        assertEquals(CaptureState.RUNNING, h.session.captureState)
        assertNull(h.session.pendingAuthorizationPurpose)

        h.now = 77_000L
        assertTrue(h.session.saveCalibrationAsNew("第二状态", draft()).success)
        val finish = h.session.finishCalibration()
        assertEquals(listOf(CueEffect.ResumeDetection), finish)
        assertFalse(h.session.isCalibrating)
        assertFalse(h.session.isDetectionPaused)
        assertTrue(h.session.floatingBallVisible)
        assertEquals(CaptureState.RUNNING, h.session.captureState)
        assertEquals("new-1", h.session.activeProfileId)
        assertEquals(draft().hsvRange, h.session.activeProfile!!.detectorConfig.hsvRange)
    }

    @Test
    fun cancelCalibrationRestoresBallAndResumesSameCaptureSession() {
        val h = Harness(listOf(profile("p1", "甲")))
        h.session.setFloatingBallVisible(true)
        h.session.requestCaptureStart()
        h.session.onCaptureAuthorizationResult(true)
        h.session.requestCalibration(accessibilityScreenshotAvailable = false)
        assertTrue(h.session.isDetectionPaused)

        val effects = h.session.cancelCalibration("已取消标定")
        assertEquals(listOf(CueEffect.ResumeDetection, CueEffect.ShowMessage("已取消标定")), effects)
        assertFalse(h.session.isCalibrating)
        assertFalse(h.session.isDetectionPaused)
        assertTrue(h.session.floatingBallVisible)
        assertEquals(CaptureState.RUNNING, h.session.captureState)
        assertEquals(1, h.session.profiles.size)
        assertTrue(h.session.cancelCalibration("ignored").isEmpty())
    }

    @Test
    fun captureRunningCalibrationIgnoresAccessibilityFailureBecauseNoScreenshotWasRequested() {
        val h = Harness(listOf(profile("p1", "甲")))
        h.session.requestCaptureStart()
        h.session.onCaptureAuthorizationResult(true)
        h.session.requestCalibration(accessibilityScreenshotAvailable = false)
        assertTrue(h.session.onAccessibilityScreenshotFailed().isEmpty())
        assertNull(h.session.pendingAuthorizationPurpose)
        assertTrue(h.session.isCalibrating)
    }

    // ---- authorization / capture state machine ---------------------------------------------

    @Test
    fun captureAuthorizationGrantAndDenyAreExclusive() {
        val h = Harness(listOf(profile("p1", "甲")))
        assertEquals(CaptureState.IDLE, h.session.captureState)
        val start = h.session.requestCaptureStart()
        assertEquals(listOf(CueEffect.RequestCaptureAuthorization), start)
        assertEquals(CaptureState.AUTHORIZING, h.session.captureState)
        assertEquals(AuthPurpose.CAPTURE, h.session.pendingAuthorizationPurpose)
        assertTrue(h.session.requestCaptureStart().isEmpty())
        val blocked = h.session.requestCalibration(accessibilityScreenshotAvailable = true)
        assertEquals(listOf(CueEffect.ShowMessage("请先完成屏幕捕获授权")), blocked)
        assertFalse(h.session.isCalibrating)
        assertEquals(CaptureState.AUTHORIZING, h.session.captureState)

        val deny = h.session.onCaptureAuthorizationResult(false)
        assertEquals(listOf(CueEffect.ShowMessage("未获得屏幕捕获授权，未开始捕获")), deny)
        assertEquals(CaptureState.IDLE, h.session.captureState)
        assertNull(h.session.pendingAuthorizationPurpose)

        h.session.requestCaptureStart()
        val grant = h.session.onCaptureAuthorizationResult(true)
        assertEquals(listOf(CueEffect.StartCaptureService), grant)
        assertEquals(CaptureState.RUNNING, h.session.captureState)
        assertNull(h.session.pendingAuthorizationPurpose)
        // Stray callbacks do not change a stable state.
        assertTrue(h.session.onCaptureAuthorizationResult(false).isEmpty())
        assertEquals(CaptureState.RUNNING, h.session.captureState)
    }

    @Test
    fun stopCaptureFromRunningStopsServiceAndFromIdleIsNoOp() {
        val h = Harness(listOf(profile("p1", "甲")))
        assertTrue(h.session.stopCapture().isEmpty())
        h.session.requestCaptureStart()
        val cancelAuth = h.session.stopCapture()
        assertTrue(cancelAuth.isEmpty())
        assertEquals(CaptureState.IDLE, h.session.captureState)
        assertNull(h.session.pendingAuthorizationPurpose)
        assertTrue(h.session.onCaptureAuthorizationResult(true).isEmpty())
        assertEquals(CaptureState.IDLE, h.session.captureState)

        h.session.requestCaptureStart()
        h.session.onCaptureAuthorizationResult(true)
        val effects = h.session.stopCapture()
        assertEquals(listOf(CueEffect.StopCaptureService), effects)
        assertEquals(CaptureState.IDLE, h.session.captureState)
        assertFalse(h.session.isDetectionPaused)
        assertTrue(h.session.stopCapture().isEmpty())
    }

    @Test
    fun projectionStoppedBySystemUpdatesSharedCaptureState() {
        val h = Harness(listOf(profile("p1", "甲")))
        h.session.requestCaptureStart()
        h.session.onCaptureAuthorizationResult(true)
        h.session.onCaptureServiceStopped()
        assertEquals(CaptureState.IDLE, h.session.captureState)
        val notifications = h.notifications
        h.session.onCaptureServiceStopped()
        assertEquals(notifications, h.notifications)
    }

    // ---- calibration screenshot paths ------------------------------------------------------

    @Test
    fun idleCalibrationUsesAccessibilityFirstAndFallsBackToOneShotAuthorization() {
        val h = Harness(listOf(profile("p1", "甲")))
        val effects = h.session.requestCalibration(accessibilityScreenshotAvailable = true)
        assertEquals(listOf(CueEffect.RequestAccessibilityScreenshot), effects)
        assertTrue(h.session.isCalibrating)
        assertFalse(h.session.isDetectionPaused)
        assertEquals(CaptureState.IDLE, h.session.captureState)
        assertNull(h.session.pendingAuthorizationPurpose)

        val fallback = h.session.onAccessibilityScreenshotFailed()
        assertEquals(listOf(CueEffect.RequestCalibrationAuthorization), fallback)
        assertEquals(AuthPurpose.CALIBRATION_FRAME, h.session.pendingAuthorizationPurpose)
        // Only a pending calibration request may consume the consent result.
        assertTrue(h.session.onCaptureAuthorizationResult(true).isEmpty())
        val denied = h.session.onCalibrationAuthorizationResult(false)
        assertTrue(denied.any { it is CueEffect.ShowMessage && it.message.contains("标定已取消") })
        assertFalse(h.session.isCalibrating)
        assertNull(h.session.pendingAuthorizationPurpose)
        assertFalse(h.session.floatingBallVisible)
        assertFalse(h.persistedProfiles.any { it.size > 1 })
    }

    @Test
    fun idleCalibrationWithoutAccessibilityRequestsProjectionAuthorizationDirectly() {
        val h = Harness(listOf(profile("p1", "甲")))
        val effects = h.session.requestCalibration(accessibilityScreenshotAvailable = false)
        assertEquals(listOf(CueEffect.RequestCalibrationAuthorization), effects)
        assertEquals(AuthPurpose.CALIBRATION_FRAME, h.session.pendingAuthorizationPurpose)
        assertTrue(h.session.isCalibrating)
        val granted = h.session.onCalibrationAuthorizationResult(true)
        assertEquals(listOf(CueEffect.StartCalibrationFrameCapture), granted)
        assertNull(h.session.pendingAuthorizationPurpose)
        h.session.cancelCalibration()
        assertEquals(CaptureState.IDLE, h.session.captureState)
        assertFalse(h.session.isCalibrating)
    }

    @Test
    fun calibrationWhileAlreadyCalibratingOrDuringOtherAuthorizationIsRejected() {
        val h = Harness(listOf(profile("p1", "甲")))
        h.session.requestCaptureStart()
        val blocked = h.session.requestCalibration(accessibilityScreenshotAvailable = true)
        assertEquals(listOf(CueEffect.ShowMessage("请先完成屏幕捕获授权")), blocked)
        assertFalse(h.session.isCalibrating)

        h.session.onCaptureAuthorizationResult(false)
        h.session.requestCalibration(accessibilityScreenshotAvailable = true)
        assertTrue(h.session.isCalibrating)
        assertTrue(h.session.requestCalibration(accessibilityScreenshotAvailable = true).isEmpty())
    }

    @Test
    fun requestCaptureStartIsRejectedDuringCalibration() {
        val h = Harness(listOf(profile("p1", "甲")))
        h.session.requestCalibration(accessibilityScreenshotAvailable = true)
        val effects = h.session.requestCaptureStart()
        assertEquals(listOf(CueEffect.ShowMessage("标定中，暂不能开始捕获")), effects)
        assertEquals(CaptureState.IDLE, h.session.captureState)
        assertNull(h.session.pendingAuthorizationPurpose)
    }

    @Test
    fun finishingCalibrationWithNoRunningCaptureDoesNotResumeDetection() {
        val h = Harness(listOf(profile("p1", "甲")))
        h.session.requestCalibration(accessibilityScreenshotAvailable = true)
        assertTrue(h.session.finishCalibration().isEmpty())
        assertFalse(h.session.isCalibrating)
        assertFalse(h.session.isDetectionPaused)
        assertFalse(h.session.floatingBallVisible) // was hidden before entering calibration
        assertFalse(h.session.floatingBallVisible)
    }

    @Test
    fun systemStoppingCaptureDuringCalibrationPreventsResumeEffectOnFinish() {
        val h = Harness(listOf(profile("p1", "甲")))
        h.session.requestCaptureStart()
        h.session.onCaptureAuthorizationResult(true)
        h.session.requestCalibration(accessibilityScreenshotAvailable = true)
        h.session.onCaptureServiceStopped()
        assertEquals(CaptureState.IDLE, h.session.captureState)
        assertFalse(h.session.isDetectionPaused)
        val effects = h.session.finishCalibration()
        assertTrue(effects.isEmpty())
        assertFalse(h.session.isCalibrating)
    }

    // ---- floating ball --------------------------------------------------------------------

    @Test
    fun closingFloatingBallNeverStopsCaptureAndReopenUsesSharedState() {
        val h = Harness(listOf(profile("p1", "甲")))
        h.session.setFloatingBallVisible(true)
        h.session.requestCaptureStart()
        h.session.onCaptureAuthorizationResult(true)
        val effects = h.session.requestCloseFloatingBall()
        assertEquals(listOf(CueEffect.StopFloatingBallService), effects)
        assertFalse(h.session.floatingBallVisible)
        assertEquals(CaptureState.RUNNING, h.session.captureState)

        h.session.setFloatingBallVisible(true)
        assertTrue(h.session.floatingBallVisible)
        assertEquals(CaptureState.RUNNING, h.session.captureState)

        h.session.onFloatingBallServiceDestroyed()
        assertFalse(h.session.floatingBallVisible)
        assertEquals(CaptureState.RUNNING, h.session.captureState)
        assertTrue(h.session.requestCloseFloatingBall().isEmpty())
    }

    // ---- profile CRUD ----------------------------------------------------------------------

    @Test
    fun createRenameSelectDeleteProfilesFollowValidationAndPreservationRules() {
        val h = Harness(listOf(profile("p1", "甲"), profile("p2", "乙"), profile("p3", "丙")), "p1")
        assertFalse(h.session.createProfile("  ").success)
        assertFalse(h.session.createProfile(" 乙 ").success)
        h.now = 1_500L
        val created = h.session.createProfile("丁")
        assertTrue(created.success)
        assertEquals("new-1", created.profileId)
        val newProfile = h.session.getProfile("new-1")!!
        assertEquals(TestBarConfig.DEFAULT, newProfile.testBarConfig)
        assertEquals(DetectorConfig.MODE_LEVEL, newProfile.detectorConfig.sensitivityMode)
        assertEquals(1_500L, newProfile.createdAt)
        assertEquals("new-1", h.session.activeProfileId)

        // Rename: validation, timestamp bump, identity/config preserved.
        assertFalse(h.session.renameProfile("p1", "乙").success)
        assertFalse(h.session.renameProfile("p1", "").success)
        assertFalse(h.session.renameProfile("missing", "x").success)
        h.now = 2_000L
        val renamed = h.session.renameProfile("p1", " 甲二 ")
        assertTrue(renamed.success)
        val p1 = h.session.getProfile("p1")!!
        assertEquals("甲二", p1.name)
        assertEquals(111L, p1.createdAt)
        assertEquals(2_000L, p1.updatedAt)
        assertEquals(profile("p1", "x").detectorConfig, p1.detectorConfig)
        assertEquals(profile("p1", "x").clickTarget, p1.clickTarget)

        // Switching only changes the active id and not the content.
        val beforeSwitch = h.session.getProfile("p2")!!
        val switched = h.session.setActiveProfile("p2")
        assertTrue(switched.success)
        assertEquals("p2", h.session.activeProfileId)
        assertEquals(beforeSwitch, h.session.getProfile("p2")!!)
        assertFalse(h.session.setActiveProfile("missing").success)
        assertTrue(h.session.setActiveProfile("p2").success)

        // Deleting inactive keeps active.
        assertTrue(h.session.deleteProfile("p3").success)
        assertEquals("p2", h.session.activeProfileId)
        assertEquals(3, h.session.profiles.size)
        // Deleting active falls back to one of the remaining profiles.
        assertTrue(h.session.deleteProfile("p2").success)
        assertTrue(h.session.activeProfileId in h.session.profiles.map { it.id })
        assertFalse(h.session.deleteProfile("missing").success)

        // Deleting the last remaining profile creates one fresh default state.
        for (p in h.session.profiles.toList()) {
            assertTrue(h.session.deleteProfile(p.id).success)
        }
        val last = h.session.profiles.single()
        assertEquals("默认配置", last.name)
        assertEquals(last.id, h.session.activeProfileId)
        assertEquals("new-2", last.id)
    }

    // ---- test bar settings merge ------------------------------------------------------------

    @Test
    fun saveTestBarSettingsChangesOnlyBarTriggerFieldsAndNormalizesBar() {
        val original = profile("p1", "甲", roiRight = 250, targetX = 55f, targetY = 66f)
        val h = Harness(listOf(original))
        h.now = 8_888L
        val dirtyBar = TestBarConfig(
            barWidthDp = 0,
            barHeightDp = 10,
            indicatorWidthDp = 0,
            indicatorHeightDp = 25,
            sweepDurationMs = 0,
            targetZoneStartRatio = 0.8f,
            targetZoneEndRatio = 0.2f,
            targetZoneColor = 0xFF00FF00.toInt(),
            barBackgroundColor = 0xFFFFFFFF.toInt(),
            indicatorColor = 0xFF123456.toInt(),
            clickIntervalMs = -5L
        )
        assertFalse(h.session.saveTestBarSettings("p1", dirtyBar, 2, 400).success)
        assertFalse(h.session.saveTestBarSettings("p1", dirtyBar, DetectorConfig.MODE_LEVEL, -1).success)
        assertFalse(h.session.saveTestBarSettings("missing", dirtyBar, DetectorConfig.MODE_LEVEL, 400).success)

        val result = h.session.saveTestBarSettings("p1", dirtyBar, DetectorConfig.MODE_EDGE, 400)
        assertTrue(result.success)
        val saved = h.session.getProfile("p1")!!
        assertEquals(original.detectorConfig.roiLeft, saved.detectorConfig.roiLeft)
        assertEquals(original.detectorConfig.roiRight, saved.detectorConfig.roiRight)
        assertEquals(original.detectorConfig.hsvRange, saved.detectorConfig.hsvRange)
        assertEquals(original.clickTarget, saved.clickTarget)
        assertEquals(1, saved.testBarConfig.barWidthDp)
        assertEquals(25, saved.testBarConfig.indicatorHeightDp)
        assertEquals(1, saved.testBarConfig.sweepDurationMs)
        assertEquals(0.2f, saved.testBarConfig.targetZoneStartRatio)
        assertEquals(0.8f, saved.testBarConfig.targetZoneEndRatio)
        assertEquals(0L, saved.testBarConfig.clickIntervalMs)
        assertEquals(DetectorConfig.MODE_EDGE, saved.detectorConfig.sensitivityMode)
        assertEquals(400L, saved.detectorConfig.cooldownMs)
        assertEquals(8_888L, saved.updatedAt)
        assertEquals(original.createdAt, saved.createdAt)
        assertEquals("p1", h.session.activeProfileId)
    }

    @Test
    fun testBarSaveWithNullProfileIdUsesActiveProfile() {
        val h = Harness(listOf(profile("p1", "甲"), profile("p2", "乙")), "p2")
        val result = h.session.saveTestBarSettings(null, TestBarConfig.DEFAULT.copy(sweepDurationMs = 3000), DetectorConfig.MODE_LEVEL, 250)
        assertTrue(result.success)
        assertEquals("p2", result.profileId)
        assertEquals(3000L, h.session.getProfile("p2")!!.testBarConfig.sweepDurationMs)
        assertEquals(222L, h.session.getProfile("p1")!!.updatedAt)
    }

    // ---- test bar open / scan commands -------------------------------------------------------

    @Test
    fun testBarCommandsWhenClosedShowMessageAndDoNotToggle() {
        val h = Harness(listOf(profile("p1", "甲")))
        assertEquals(listOf(CueEffect.ShowMessage("请先打开测试条")), h.session.requestToggleTestBarScan())
        assertEquals(listOf(CueEffect.ShowMessage("请先打开测试条")), h.session.requestSaveTestBar())
        assertFalse(h.session.isTestBarScanning)
        h.session.setTestBarScanning(true)
        assertFalse(h.session.isTestBarScanning)
    }

    @Test
    fun testBarOpenAllowsToggleAndSaveCommandsUntilClosed() {
        val h = Harness(listOf(profile("p1", "甲")))
        h.session.onTestBarOpened()
        assertTrue(h.session.isTestBarOpen)
        assertFalse(h.session.isTestBarScanning)
        assertTrue(h.session.requestToggleTestBarScan().isEmpty())
        assertTrue(h.session.isTestBarScanning)
        assertEquals(listOf(CueEffect.SaveTestBarRequested), h.session.requestSaveTestBar())
        assertTrue(h.session.requestToggleTestBarScan().isEmpty())
        assertFalse(h.session.isTestBarScanning)
        h.session.onTestBarClosed()
        assertFalse(h.session.isTestBarOpen)
        assertFalse(h.session.isTestBarScanning)
        assertEquals(listOf(CueEffect.ShowMessage("请先打开测试条")), h.session.requestToggleTestBarScan())
    }
}
