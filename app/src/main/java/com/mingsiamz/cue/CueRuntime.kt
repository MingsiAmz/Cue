package com.mingsiamz.cue

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.DisplayMetrics
import android.view.WindowManager
import android.widget.Toast
import androidx.core.content.ContextCompat
import com.mingsiamz.cue.accessibility.ClickAccessibilityService
import com.mingsiamz.cue.config.CalibrationProfileRepository
import com.mingsiamz.cue.config.DetectorConfig
import com.mingsiamz.cue.session.AuthPurpose
import com.mingsiamz.cue.session.CueEffect
import com.mingsiamz.cue.session.CueSession

/**
 * Android adapter around the pure CueSession. Every UI/service observes [session]; all
 * cross-component actions go through the session and execute its returned effects here.
 */
object CueRuntime {
    lateinit var app: Context
        private set
    lateinit var session: CueSession
        private set
    private val handler = Handler(Looper.getMainLooper())

    private var pendingResultCode: Int = 0
    private var pendingResultData: Intent? = null
    @Volatile
    private var cueUiInForeground: Boolean = false

    @Synchronized
    fun init(context: Context) {
        if (::app.isInitialized) return
        app = context.applicationContext
        val repository = CalibrationProfileRepository(app)
        session = CueSession(
            initialProfiles = repository.loadProfiles(),
            initialActiveProfileId = repository.loadActiveProfileId(),
            persistProfiles = { profiles, activeId -> repository.save(profiles, activeId) }
        )
    }

    fun requireSession(): CueSession {
        if (!::session.isInitialized) throw IllegalStateException("CueRuntime not initialized")
        return session
    }

    /** MainActivity tells us whether a calibration entry was started from Cue's own UI. */
    fun setCueUiInForeground(foreground: Boolean) {
        cueUiInForeground = foreground
    }

    private fun ensureInitialized(context: Context) {
        if (!::app.isInitialized) init(context)
    }

    fun dispatch(context: Context, effects: List<CueEffect>, onMain: Boolean = true) {
        ensureInitialized(context)
        if (onMain && Looper.myLooper() != Looper.getMainLooper()) {
            handler.post { dispatch(context, effects, onMain = false) }
            return
        }
        for (effect in effects) {
            when (effect) {
                CueEffect.RequestCaptureAuthorization ->
                    launchProjectionRequest(context, AuthPurpose.CAPTURE)
                CueEffect.RequestCalibrationAuthorization ->
                    launchProjectionRequest(context, AuthPurpose.CALIBRATION_FRAME)

                CueEffect.StartCaptureService -> {
                    val data = pendingResultData
                    if (data == null) {
                        showToast(context, "屏幕捕获授权数据无效，请重试")
                    } else {
                        startCaptureService(context, pendingResultCode, data, singleFrame = false)
                    }
                    clearPendingResult()
                }

                CueEffect.StartCalibrationFrameCapture -> {
                    val data = pendingResultData
                    if (data == null) {
                        showToast(context, "屏幕捕获授权数据无效，请重试")
                    } else {
                        startCaptureService(context, pendingResultCode, data, singleFrame = true)
                    }
                    clearPendingResult()
                }

                CueEffect.RequestAccessibilityScreenshot -> {
                    // Give WindowManager a moment to remove the floating ball/menu so the
                    // frozen frame is clean.
                    handler.postDelayed({
                        if (!session.isCalibrating) return@postDelayed
                        val accessibility = ClickAccessibilityService.instance
                        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R || accessibility == null) {
                            dispatch(context, session.onAccessibilityScreenshotFailed())
                        } else {
                            accessibility.captureScreenshotOnce { bitmap ->
                                handler.post {
                                    if (!session.isCalibrating) {
                                        bitmap?.recycle()
                                    } else if (bitmap != null) {
                                        onCalibrationFrame(bitmap)
                                    } else {
                                        dispatch(context, session.onAccessibilityScreenshotFailed())
                                    }
                                }
                            }
                        }
                    }, 180)
                }

                CueEffect.RequestProjectionCalibrationFrame -> {
                    // Same wait for the floating ball window to disappear before the frame.
                    handler.postDelayed({
                        if (!session.isCalibrating || session.captureState != com.mingsiamz.cue.session.CaptureState.RUNNING) {
                            return@postDelayed
                        }
                        context.startService(
                            Intent(context, CaptureService::class.java)
                                .setAction(CaptureService.ACTION_REQUEST_CALIBRATION_FRAME)
                        )
                    }, 180)
                }

                CueEffect.StopCaptureService -> context.stopService(Intent(context, CaptureService::class.java))
                CueEffect.StopFloatingBallService -> context.stopService(Intent(context, FloatingBallService::class.java))
                CueEffect.PauseDetection, CueEffect.ResumeDetection -> Unit
                CueEffect.SaveTestBarRequested -> TestBarActivity.instance?.saveFromCommand()
                is CueEffect.ShowMessage -> showToast(context, effect.message)
            }
        }
    }

    private fun launchProjectionRequest(context: Context, purpose: AuthPurpose) {
        val intent = Intent(context, ProjectionRequestActivity::class.java).apply {
            addFlags(
                Intent.FLAG_ACTIVITY_NEW_TASK or
                    Intent.FLAG_ACTIVITY_NO_ANIMATION or
                    Intent.FLAG_ACTIVITY_EXCLUDE_FROM_RECENTS
            )
            putExtra(ProjectionRequestActivity.EXTRA_PURPOSE, purpose.name)
        }
        context.startActivity(intent)
    }

    private fun startCaptureService(context: Context, resultCode: Int, data: Intent, singleFrame: Boolean) {
        val intent = Intent(context, CaptureService::class.java).apply {
            putExtra(CaptureService.EXTRA_RESULT_CODE, resultCode)
            putExtra(CaptureService.EXTRA_RESULT_DATA, data)
            putExtra(CaptureService.EXTRA_SINGLE_FRAME, singleFrame)
        }
        ContextCompat.startForegroundService(context, intent)
    }

    private fun clearPendingResult() {
        pendingResultCode = 0
        pendingResultData = null
    }

    fun showToast(context: Context, message: String) {
        handler.post { Toast.makeText(context.applicationContext, message, Toast.LENGTH_SHORT).show() }
    }

    /** Called by the transparent projection trampoline activity. */
    fun onProjectionAuthorizationResult(
        purposeName: String,
        granted: Boolean,
        resultCode: Int,
        data: Intent?
    ) {
        val session = requireSession()
        val purpose = runCatching { AuthPurpose.valueOf(purposeName) }.getOrNull() ?: return
        // A consent result without a usable token is a denial. Do not let the session
        // enter RUNNING / calibrating and then fail to start the capture service.
        val effectiveGranted = granted && data != null
        if (effectiveGranted) {
            pendingResultCode = resultCode
            pendingResultData = data
        }
        val effects = when (purpose) {
            AuthPurpose.CAPTURE -> session.onCaptureAuthorizationResult(effectiveGranted)
            AuthPurpose.CALIBRATION_FRAME -> session.onCalibrationAuthorizationResult(effectiveGranted)
        }
        dispatch(app, effects)
    }

    /**
     * Entry used by the floating ball (and by the app's own calibration buttons after
     * the app has moved itself to the background).
     */
    fun requestCalibrationFromEntry(preferredProfileId: String? = null, preferredName: String? = null) {
        if (cueUiInForeground) {
            // A calibration frame must show the user's real screen, not Cue itself.
            // AppTask has no moveToBack(); sending the HOME intent is the standard way
            // for a foreground app to yield to the launcher before taking a screenshot.
            runCatching {
                app.startActivity(
                    Intent(Intent.ACTION_MAIN)
                        .addCategory(Intent.CATEGORY_HOME)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                )
            }
            handler.postDelayed({
                startCalibrationRequest(preferredProfileId, preferredName)
            }, 480)
            return
        }
        startCalibrationRequest(preferredProfileId, preferredName)
    }

    private fun startCalibrationRequest(preferredProfileId: String?, preferredName: String?) {
        val session = requireSession()
        val hasAccessibility = Build.VERSION.SDK_INT >= Build.VERSION_CODES.R &&
            ClickAccessibilityService.instance != null
        val effects = session.requestCalibration(
            accessibilityScreenshotAvailable = hasAccessibility,
            preferredProfileId = preferredProfileId,
            preferredName = preferredName
        )
        dispatch(app, effects)
    }

    fun screenBounds(context: Context): Pair<Int, Int> {
        val windowManager = context.getSystemService(Context.WINDOW_SERVICE) as WindowManager
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val bounds = windowManager.currentWindowMetrics.bounds
            bounds.width() to bounds.height()
        } else {
            val metrics = DisplayMetrics()
            @Suppress("DEPRECATION")
            windowManager.defaultDisplay.getRealMetrics(metrics)
            metrics.widthPixels to metrics.heightPixels
        }
    }

    fun onCalibrationFrame(bitmap: Bitmap) {
        if (!session.isCalibrating) {
            bitmap.recycle()
            return
        }
        val (screenW, screenH) = screenBounds(app)
        if (bitmap.width != screenW || bitmap.height != screenH) {
            bitmap.recycle()
            cancelCalibrationFromOverlay("当前画面不是全屏截图，请重新授权并选择「整个屏幕」")
            return
        }
        CalibrationOverlayController.show(app, bitmap)
    }

    fun finishCalibrationAfterSave(message: String) {
        val effects = session.finishCalibration()
        CalibrationOverlayController.dismiss(app)
        SaveCalibrationOverlay.dismiss(app)
        dispatch(app, effects)
        if (message.isNotEmpty()) showToast(app, message)
    }

    fun cancelCalibrationFromOverlay(message: String? = null) {
        CalibrationOverlayController.dismiss(app)
        SaveCalibrationOverlay.dismiss(app)
        val effects = session.cancelCalibration(message)
        dispatch(app, effects)
    }

    fun performClickAt(x: Float, y: Float): Boolean {
        val service = ClickAccessibilityService.instance ?: return false
        return service.performClickAt(x, y)
    }

    fun showProfilesPanel() {
        ProfilesOverlayController.show(app)
    }

    fun startProfileOverwriteCalibration(profileId: String) {
        ProfilesOverlayController.dismiss(app)
        requestCalibrationFromEntry(preferredProfileId = profileId)
    }

    fun startNewProfileCalibration(name: String) {
        ProfilesOverlayController.dismiss(app)
        requestCalibrationFromEntry(preferredName = name)
    }

    /** Shows the shared save dialog for the current active calibration data. */
    fun showSaveCurrentProfileDialog() {
        val session = requireSession()
        val active = session.activeProfile
        if (active == null) {
            showToast(app, "当前没有可保存的标定状态")
            return
        }
        val draft = com.mingsiamz.cue.session.CalibrationDraft.fromProfile(active)
        if (!draft.hasValidRoi() || !draft.hasValidTarget()) {
            showToast(app, "当前标定数据不完整，请先完成标定")
            return
        }
        SaveCalibrationOverlay.show(
            context = app,
            draft = draft,
            preferredProfileId = null,
            preferredName = null,
            allowBack = false,
            onCancel = { SaveCalibrationOverlay.dismiss(app) },
            onBack = { SaveCalibrationOverlay.dismiss(app) },
            onSaved = { message ->
                SaveCalibrationOverlay.dismiss(app)
                showToast(app, message)
            }
        )
    }

    fun openSettingsFromFloatingBall() {
        val intent = Intent(app, MainActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        }
        app.startActivity(intent)
    }

    fun requestCaptureFromApp() {
        val effects = session.requestCaptureStart()
        dispatch(app, effects)
    }

    fun stopCapture() {
        val effects = session.stopCapture()
        dispatch(app, effects)
    }

    fun toggleTestBarScanFromFloatingBall() {
        dispatch(app, session.requestToggleTestBarScan())
    }

    fun saveTestBarFromFloatingBall() {
        dispatch(app, session.requestSaveTestBar())
    }

    fun startFloatingBall(context: Context) {
        if (!android.provider.Settings.canDrawOverlays(context)) {
            showToast(context, "请先授予悬浮窗权限")
            return
        }
        ContextCompat.startForegroundService(context, Intent(context, FloatingBallService::class.java))
    }

    fun stopFloatingBall() {
        val effects = session.requestCloseFloatingBall()
        dispatch(app, effects)
    }

    fun uptimeNow(): Long = SystemClock.uptimeMillis()
}
