package com.mingsiamz.cue

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.ServiceInfo
import android.graphics.PixelFormat
import android.os.Build
import android.os.IBinder
import android.util.Log
import android.view.Gravity
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.ImageView
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.view.ContextThemeWrapper
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.mingsiamz.cue.session.CaptureState
import com.mingsiamz.cue.session.CueSession

/**
 * Floating ball overlay. It is a thin observer of CueSession: every action is sent through
 * CueRuntime and every label/visibility is derived from session state, so the floating ball
 * stays in sync with the main screen, calibration overlay and capture service.
 */
class FloatingBallService : Service() {

    private lateinit var windowManager: WindowManager
    private lateinit var session: CueSession
    private var floatingBallView: View? = null
    private var expandedMenuView: View? = null
    private var menuLayoutParams: WindowManager.LayoutParams? = null
    private var isExpanded = false
    private var isDragging = false
    private var initialX = 0f
    private var initialY = 0f
    private var initialTouchX = 0f
    private var initialTouchY = 0f
    private var sharedPrefs: SharedPreferences? = null
    private var pulseRunning = false

    private val sessionListener: (CueSession) -> Unit = { onSessionChanged(it) }

    companion object {
        const val CHANNEL_FLOATING_BALL = "floating_ball_channel"
        const val ACTION_TOGGLE_FLOATING_BALL = "com.mingsiamz.cue.action.TOGGLE_FLOATING_BALL"
        const val ACTION_SHOW_FLOATING_BALL = "com.mingsiamz.cue.action.SHOW_FLOATING_BALL"
        const val ACTION_HIDE_FLOATING_BALL = "com.mingsiamz.cue.action.HIDE_FLOATING_BALL"
        const val EXTRA_CAPTURE_STATUS = "capture_running"

        private const val FLOATING_BALL_SIZE_DP = 56
        private const val MENU_WIDTH_DP = 220
        private const val NOTIFICATION_ID = 1001
    }

    override fun onCreate() {
        super.onCreate()
        CueRuntime.init(this)
        session = CueRuntime.requireSession()
        windowManager = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        sharedPrefs = getSharedPreferences("floating_ball_prefs", Context.MODE_PRIVATE)

        createNotificationChannel()
        startForegroundNotification()
        createFloatingBall()
        createExpandedMenu()
        loadPosition()
        session.observe(sessionListener)
        session.setFloatingBallVisible(true)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (::session.isInitialized && !session.floatingBallVisible) {
            session.setFloatingBallVisible(true)
        }
        return START_NOT_STICKY
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_FLOATING_BALL,
                "悬浮球",
                NotificationManager.IMPORTANCE_MIN
            ).apply {
                description = "悬浮球前台服务"
                setShowBadge(false)
            }
            getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        }
    }

    private fun startForegroundNotification() {
        val notification = buildNotification()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    private fun buildNotification(): Notification {
        val intent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val pendingIntent = PendingIntent.getActivity(
            this, 0, intent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        return NotificationCompat.Builder(this, CHANNEL_FLOATING_BALL)
            .setContentTitle("Cue 悬浮球")
            .setContentText("点击打开 Cue 主界面")
            .setSmallIcon(R.drawable.ic_cue_logo)
            .setContentIntent(pendingIntent)
            .setOngoing(true)
            .setPriority(NotificationCompat.PRIORITY_MIN)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .build()
    }

    private fun overlayType(): Int =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
            @Suppress("DEPRECATION")
            WindowManager.LayoutParams.TYPE_PHONE
        }

    private fun createFloatingBall() {
        val params = WindowManager.LayoutParams(
            dpToPx(FLOATING_BALL_SIZE_DP),
            dpToPx(FLOATING_BALL_SIZE_DP),
            overlayType(),
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.START or Gravity.TOP
            x = sharedPrefs?.getInt("ball_x", dpToPx(16)) ?: dpToPx(16)
            y = sharedPrefs?.getInt("ball_y", dpToPx(200)) ?: dpToPx(200)
        }
        val view = LayoutInflater.from(this).inflate(R.layout.floating_ball, null)
        floatingBallView = view
        windowManager.addView(view, params)
        view.setOnTouchListener { v, event ->
            handleFloatingBallTouch(v, event)
            true
        }
        updateContent()
    }

    private fun createExpandedMenu() {
        val params = WindowManager.LayoutParams(
            dpToPx(MENU_WIDTH_DP),
            WindowManager.LayoutParams.WRAP_CONTENT,
            overlayType(),
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.START or Gravity.TOP
        }
        menuLayoutParams = params
        val themedContext = ContextThemeWrapper(this, R.style.Theme_Cue)
        val menu = LayoutInflater.from(themedContext).inflate(R.layout.floating_ball_menu, null)
        expandedMenuView = menu
        menu.alpha = 0f
        menu.translationX = -dpToPx(20).toFloat()
        setupMenuButtons(menu)
        updateMenuContent()
    }

    private fun setupMenuButtons(menu: View) {
        // Active profile name is informational only; state list lives in its own panel.
        menu.findViewById<View>(R.id.menu_capture).setOnClickListener {
            when (session.captureState) {
                CaptureState.RUNNING -> {
                    collapseMenu(animated = false)
                    CueRuntime.stopCapture()
                }
                CaptureState.IDLE -> {
                    collapseMenu(animated = false)
                    CueRuntime.requestCaptureFromApp()
                }
                CaptureState.AUTHORIZING -> {
                    CueRuntime.showToast(this, "正在等待屏幕捕获授权")
                }
            }
        }

        menu.findViewById<View>(R.id.menu_test_bar_control).setOnClickListener {
            collapseMenu(animated = false)
            CueRuntime.toggleTestBarScanFromFloatingBall()
        }

        menu.findViewById<View>(R.id.menu_save_profile).setOnClickListener {
            collapseMenu(animated = false)
            CueRuntime.saveTestBarFromFloatingBall()
        }

        menu.findViewById<View>(R.id.menu_calibrate).setOnClickListener {
            collapseMenu(animated = false)
            CueRuntime.requestCalibrationFromEntry()
        }

        menu.findViewById<View>(R.id.menu_profiles).setOnClickListener {
            collapseMenu(animated = false)
            CueRuntime.showProfilesPanel()
        }

        menu.findViewById<View>(R.id.menu_settings).setOnClickListener {
            collapseMenu(animated = false)
            CueRuntime.openSettingsFromFloatingBall()
        }

        menu.findViewById<View>(R.id.menu_close).setOnClickListener {
            collapseMenu(animated = false)
            CueRuntime.stopFloatingBall()
        }
    }

    private fun onSessionChanged(state: CueSession) {
        val visible = state.floatingBallVisible
        if (!visible) {
            if (isExpanded) collapseMenu(animated = false)
            floatingBallView?.visibility = View.GONE
        } else {
            floatingBallView?.visibility = View.VISIBLE
            updateContent()
            updateMenuContent()
            if (isExpanded) {
                // Menu was opened/left attached while the ball was visible; keep it synced.
                updateMenuPosition()
            }
        }
    }

    private fun updateContent() {
        val view = floatingBallView ?: return
        val name = session.activeProfile?.name
        val tvName = view.findViewById<TextView>(R.id.floating_ball_profile_name)
        tvName.text = name ?: ""
        tvName.visibility = if (name.isNullOrBlank()) View.GONE else View.VISIBLE

        val running = session.captureState == CaptureState.RUNNING
        view.findViewById<ImageView>(R.id.floating_ball_icon).setColorFilter(
            ContextCompat.getColor(this, if (running) R.color.success else R.color.primary)
        )
        updatePulse(running)
    }

    private fun updatePulse(running: Boolean) {
        val pulse = floatingBallView?.findViewById<View>(R.id.floating_ball_pulse) ?: return
        if (running) {
            if (pulseRunning) return
            pulseRunning = true
            pulse.visibility = View.VISIBLE
            pulse.alpha = 1f
            pulse.scaleX = 1f
            pulse.scaleY = 1f
            pulse.animate()
                .scaleX(1.55f).scaleY(1.55f).alpha(0f).setDuration(1000)
                .setListener(object : AnimatorListenerAdapter() {
                    override fun onAnimationEnd(animation: Animator) {
                        if (!pulseRunning) return
                        pulse.scaleX = 1f
                        pulse.scaleY = 1f
                        pulse.alpha = 1f
                        pulse.animate()
                            .scaleX(1.55f).scaleY(1.55f).alpha(0f).setDuration(1000)
                            .setListener(this).start()
                    }
                }).start()
        } else {
            pulseRunning = false
            pulse.animate().setListener(null).cancel()
            pulse.visibility = View.GONE
            pulse.alpha = 1f
            pulse.scaleX = 1f
            pulse.scaleY = 1f
        }
    }

    private fun updateMenuContent() {
        val menu = expandedMenuView ?: return
        val activeName = session.activeProfile?.name ?: "默认配置"
        menu.findViewById<TextView>(R.id.menu_active_profile_name).text = "当前: $activeName"

        val tvCapture = menu.findViewById<TextView>(R.id.menu_capture_text)
        val ivCapture = menu.findViewById<ImageView>(R.id.menu_capture_icon)
        when (session.captureState) {
            CaptureState.RUNNING -> {
                tvCapture.text = "停止捕获"
                ivCapture.setImageResource(R.drawable.ic_stop)
            }
            CaptureState.AUTHORIZING -> {
                tvCapture.text = "等待授权…"
                ivCapture.setImageResource(R.drawable.ic_play_arrow)
            }
            CaptureState.IDLE -> {
                tvCapture.text = "开始捕获"
                ivCapture.setImageResource(R.drawable.ic_play_arrow)
            }
        }

        val tvTestBar = menu.findViewById<TextView>(R.id.menu_test_bar_text)
        val ivTestBar = menu.findViewById<ImageView>(R.id.menu_test_bar_icon)
        if (session.isTestBarOpen && session.isTestBarScanning) {
            tvTestBar.text = "暂停扫描"
            ivTestBar.setImageResource(R.drawable.ic_stop)
        } else {
            tvTestBar.text = "开始扫描"
            ivTestBar.setImageResource(R.drawable.ic_play_arrow)
        }
    }

    private fun handleFloatingBallTouch(v: View, event: MotionEvent): Boolean {
        val params = v.layoutParams as? WindowManager.LayoutParams ?: return true
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                initialX = params.x.toFloat()
                initialY = params.y.toFloat()
                initialTouchX = event.rawX
                initialTouchY = event.rawY
                isDragging = false
                v.animate().scaleX(1.08f).scaleY(1.08f).setDuration(100).start()
            }
            MotionEvent.ACTION_MOVE -> {
                val dx = event.rawX - initialTouchX
                val dy = event.rawY - initialTouchY
                if (!isDragging && (kotlin.math.abs(dx) > 10f || kotlin.math.abs(dy) > 10f)) {
                    isDragging = true
                    if (isExpanded) collapseMenu(animated = false)
                }
                if (isDragging) {
                    updateFloatingBallPosition(initialX + dx, initialY + dy)
                }
            }
            MotionEvent.ACTION_UP -> {
                v.animate().scaleX(1f).scaleY(1f).setDuration(100).start()
                if (!isDragging) {
                    toggleMenu()
                } else {
                    savePosition()
                }
            }
            MotionEvent.ACTION_CANCEL -> {
                v.animate().scaleX(1f).scaleY(1f).setDuration(100).start()
            }
        }
        return true
    }

    private fun updateFloatingBallPosition(x: Float, y: Float) {
        val view = floatingBallView ?: return
        val params = view.layoutParams as? WindowManager.LayoutParams ?: return
        val (screenWidth, screenHeight) = CueRuntime.screenBounds(this)
        val ballSize = dpToPx(FLOATING_BALL_SIZE_DP)
        params.x = x.coerceIn(0f, (screenWidth - ballSize).coerceAtLeast(0).toFloat()).toInt()
        params.y = y.coerceIn(0f, (screenHeight - ballSize).coerceAtLeast(0).toFloat()).toInt()
        try {
            windowManager.updateViewLayout(view, params)
        } catch (_: Exception) {
            return
        }
        if (isExpanded) updateMenuPosition()
    }

    private fun updateMenuPosition() {
        val menu = expandedMenuView ?: return
        val params = menuLayoutParams ?: return
        val ballView = floatingBallView ?: return
        val ballParams = ballView.layoutParams as? WindowManager.LayoutParams ?: return
        val (screenWidth, screenHeight) = CueRuntime.screenBounds(this)
        val menuWidth = dpToPx(MENU_WIDTH_DP)
        val gap = dpToPx(8)
        val ballSize = dpToPx(FLOATING_BALL_SIZE_DP)
        params.x = if (ballParams.x + ballSize + gap + menuWidth <= screenWidth) {
            ballParams.x + ballSize + gap
        } else {
            (ballParams.x - gap - menuWidth).coerceAtLeast(0)
        }
        params.y = ballParams.y.coerceIn(0, (screenHeight - dpToPx(360)).coerceAtLeast(0))
    }

    private fun toggleMenu() {
        if (isExpanded) collapseMenu() else expandMenu()
    }

    private fun expandMenu() {
        val menu = expandedMenuView ?: return
        if (isExpanded) return
        isExpanded = true
        updateMenuContent()
        updateMenuPosition()
        try {
            windowManager.addView(menu, menuLayoutParams ?: return)
        } catch (_: Exception) {
            isExpanded = false
            return
        }
        menu.alpha = 0f
        menu.translationX = -dpToPx(20).toFloat()
        menu.animate().alpha(1f).translationX(0f).setDuration(180).start()
        floatingBallView?.animate()?.rotation(45f)?.setDuration(180)?.start()
    }

    private fun collapseMenu(animated: Boolean = true) {
        if (!isExpanded) return
        isExpanded = false
        val menu = expandedMenuView ?: return
        val remove = Runnable {
            try {
                windowManager.removeView(menu)
            } catch (_: Exception) {
            }
        }
        if (!animated) {
            menu.animate().cancel()
            remove.run()
        } else {
            menu.animate()
                .alpha(0f)
                .translationX(-dpToPx(20).toFloat())
                .setDuration(160)
                .withEndAction(remove)
                .start()
        }
        floatingBallView?.animate()?.rotation(0f)?.setDuration(160)?.start()
    }

    private fun loadPosition() {
        val view = floatingBallView ?: return
        val params = view.layoutParams as? WindowManager.LayoutParams ?: return
        val (screenWidth, screenHeight) = CueRuntime.screenBounds(this)
        val ballSize = dpToPx(FLOATING_BALL_SIZE_DP)
        val prefs = sharedPrefs
        params.x = (prefs?.getInt("ball_x", dpToPx(16)) ?: dpToPx(16))
            .coerceIn(0, (screenWidth - ballSize).coerceAtLeast(0))
        params.y = (prefs?.getInt("ball_y", dpToPx(200)) ?: dpToPx(200))
            .coerceIn(0, (screenHeight - ballSize).coerceAtLeast(0))
        try {
            windowManager.updateViewLayout(view, params)
        } catch (_: Exception) {
        }
    }

    private fun savePosition() {
        val view = floatingBallView ?: return
        val params = view.layoutParams as? WindowManager.LayoutParams ?: return
        sharedPrefs?.edit()?.putInt("ball_x", params.x)?.putInt("ball_y", params.y)?.apply()
    }

    private fun dpToPx(dp: Int): Int = (dp * resources.displayMetrics.density).toInt()

    override fun onDestroy() {
        super.onDestroy()
        Log.d("FloatingBallService", "onDestroy")
        if (::session.isInitialized) {
            session.removeListener(sessionListener)
            session.onFloatingBallServiceDestroyed()
        }
        val ball = floatingBallView
        val menu = expandedMenuView
        if (isExpanded) {
            isExpanded = false
            if (menu != null) {
                try {
                    windowManager.removeView(menu)
                } catch (_: Exception) {
                }
            }
        }
        if (ball != null) {
            try {
                windowManager.removeView(ball)
            } catch (_: Exception) {
            }
        }
        expandedMenuView = null
        floatingBallView = null
        stopForeground(true)
    }

    override fun onBind(intent: Intent?): IBinder? = null
}
