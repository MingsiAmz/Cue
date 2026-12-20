package com.mingsiamz.cue

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.pm.ServiceInfo
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.SharedPreferences
import android.graphics.PixelFormat
import android.os.Build
import android.os.IBinder
import android.util.Log
import android.view.Gravity
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.ImageView
import android.widget.TextView
import android.widget.Toast
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import androidx.localbroadcastmanager.content.LocalBroadcastManager
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.card.MaterialCardView
import com.mingsiamz.cue.config.CalibrationProfile
import com.mingsiamz.cue.config.CalibrationProfileRepository
import com.mingsiamz.cue.config.ConfigRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/**
 * Floating Ball Service - A floating overlay button that provides quick access to main features.
 * Runs as a foreground service to stay alive.
 */
class FloatingBallService : Service() {

    private lateinit var windowManager: WindowManager
    private var floatingBallView: View? = null
    private var expandedMenuView: View? = null
    private var isExpanded = false
    private var isDragging = false
    private var initialX = 0f
    private var initialY = 0f
    private var initialTouchX = 0f
    private var initialTouchY = 0f
    
    private var menuLayoutParams: WindowManager.LayoutParams? = null
    
    private lateinit var configRepository: ConfigRepository
    private lateinit var profileRepository: CalibrationProfileRepository
    
    private var isCaptureRunning = false
    private var isProfileListExpanded = false
    private var floatingProfileAdapter: FloatingProfileAdapter? = null
    
    private val prefsName = "floating_ball_prefs"
    private var sharedPrefs: SharedPreferences? = null
    
    private val captureStatusReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            val action = intent?.action
            when (action) {
                CaptureService.ACTION_CAPTURE_STARTED -> {
                    isCaptureRunning = true
                    updateCaptureStatus(true)
                }
                CaptureService.ACTION_CAPTURE_STOPPED -> {
                    isCaptureRunning = false
                    updateCaptureStatus(false)
                }
            }
        }
    }

    companion object {
        const val ACTION_TOGGLE_FLOATING_BALL = "com.mingsiamz.cue.action.TOGGLE_FLOATING_BALL"
        const val ACTION_SHOW_FLOATING_BALL = "com.mingsiamz.cue.action.SHOW_FLOATING_BALL"
        const val ACTION_HIDE_FLOATING_BALL = "com.mingsiamz.cue.action.HIDE_FLOATING_BALL"
        const val EXTRA_CAPTURE_STATUS = "capture_running"
        
        private const val FLOATING_BALL_SIZE_DP = 56
        private const val MENU_WIDTH_DP = 200
        private const val MENU_ITEM_HEIGHT_DP = 48
        private const val NOTIFICATION_ID = 1001
        private const val CHANNEL_ID = "floating_ball_channel"
    }

    override fun onCreate() {
        super.onCreate()
        Log.d("FloatingBallService", "onCreate")
        
        windowManager = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        configRepository = ConfigRepository(this)
        profileRepository = CalibrationProfileRepository(this)
        sharedPrefs = getSharedPreferences(prefsName, Context.MODE_PRIVATE)
        
        createNotificationChannel()
        startForegroundService()
        createFloatingBall()
        createExpandedMenu()
        loadPosition()
        registerBroadcastReceivers()
    }

    private fun startForegroundService() {
        val notification = buildNotification()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "悬浮球服务",
                NotificationManager.IMPORTANCE_LOW
            )
            channel.description = "Cue 悬浮球快速控制面板"
            val manager = getSystemService(NotificationManager::class.java)
            manager.createNotificationChannel(channel)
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

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("Cue 悬浮球")
            .setContentText("点击打开主界面")
            .setSmallIcon(R.drawable.ic_cue_logo)
            .setContentIntent(pendingIntent)
            .setOngoing(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .build()
    }

    private fun registerBroadcastReceivers() {
        val filter = IntentFilter().apply {
            addAction(CaptureService.ACTION_CAPTURE_STARTED)
            addAction(CaptureService.ACTION_CAPTURE_STOPPED)
        }
        LocalBroadcastManager.getInstance(this).registerReceiver(captureStatusReceiver, filter)
        
        // Also register for system broadcasts
        val systemFilter = IntentFilter().apply {
            addAction(CaptureService.ACTION_CAPTURE_STARTED)
            addAction(CaptureService.ACTION_CAPTURE_STOPPED)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            registerReceiver(captureStatusReceiver, systemFilter, RECEIVER_NOT_EXPORTED)
        } else {
            registerReceiver(captureStatusReceiver, systemFilter)
        }
    }

    private fun createFloatingBall() {
        val params = WindowManager.LayoutParams(
            dpToPx(FLOATING_BALL_SIZE_DP),
            dpToPx(FLOATING_BALL_SIZE_DP),
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
            } else {
                WindowManager.LayoutParams.TYPE_PHONE
            },
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH,
            PixelFormat.TRANSLUCENT
        )
        
        params.gravity = Gravity.START or Gravity.TOP
        params.x = sharedPrefs?.getInt("ball_x", dpToPx(16)) ?: dpToPx(16)
        params.y = sharedPrefs?.getInt("ball_y", dpToPx(200)) ?: dpToPx(200)
        
        floatingBallView = LayoutInflater.from(this).inflate(R.layout.floating_ball, null)
        windowManager.addView(floatingBallView, params)
        
        // Setup touch listener for dragging and clicking
        floatingBallView?.setOnTouchListener { v, event ->
            handleFloatingBallTouch(v, event)
            true
        }
        
        // Update profile name display
        updateProfileNameDisplay()
        
        // Initial status update
        updateCaptureStatus(isCaptureRunning)
    }

    private fun createExpandedMenu() {
        val params = WindowManager.LayoutParams(
            dpToPx(MENU_WIDTH_DP),
            WindowManager.LayoutParams.WRAP_CONTENT,
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
            } else {
                WindowManager.LayoutParams.TYPE_PHONE
            },
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
            PixelFormat.TRANSLUCENT
        )
        
        params.gravity = Gravity.START or Gravity.TOP
        params.x = (sharedPrefs?.getInt("ball_x", dpToPx(16)) ?: dpToPx(16)) + dpToPx(FLOATING_BALL_SIZE_DP) + dpToPx(8)
        params.y = sharedPrefs?.getInt("ball_y", dpToPx(200)) ?: dpToPx(200)
        
        // Store menu layout params for later use
        menuLayoutParams = params
        
        // Use ContextThemeWrapper with Material3 theme to properly inflate MaterialCardView
        val themedContext = androidx.appcompat.view.ContextThemeWrapper(this, R.style.Theme_Cue)
        expandedMenuView = LayoutInflater.from(themedContext).inflate(R.layout.floating_ball_menu, null)
        // Set layout params on the view
        expandedMenuView?.layoutParams = params
        // Don't add to window yet - only when expanded
        
        setupMenuButtons()
    }

    private fun setupMenuButtons() {
        expandedMenuView?.let { menuView ->
            // Profile header - toggle quick profile list
            val profileHeader = menuView.findViewById<View>(R.id.menu_profile_header)
            val profileList = menuView.findViewById<View>(R.id.menu_profile_list)
            val profileArrow = menuView.findViewById<ImageView>(R.id.menu_profile_arrow)
            profileHeader.setOnClickListener {
                isProfileListExpanded = !isProfileListExpanded
                profileList.visibility = if (isProfileListExpanded) View.VISIBLE else View.GONE
                profileArrow.animate().rotation(if (isProfileListExpanded) 180f else 0f).setDuration(200).start()
                if (isProfileListExpanded) {
                    loadFloatingProfileList()
                }
            }
            
            // Capture toggle
            val btnCapture = menuView.findViewById<MaterialCardView>(R.id.menu_capture)
            val tvCaptureText = menuView.findViewById<TextView>(R.id.menu_capture_text)
            val ivCaptureIcon = menuView.findViewById<ImageView>(R.id.menu_capture_icon)
            btnCapture.setOnClickListener {
                toggleCapture()
                collapseMenu()
            }
            
            // Test Bar Control (Start/Stop animation)
            val btnTestBarControl = menuView.findViewById<MaterialCardView>(R.id.menu_test_bar_control)
            val tvTestBarText = menuView.findViewById<TextView>(R.id.menu_test_bar_text)
            val ivTestBarIcon = menuView.findViewById<ImageView>(R.id.menu_test_bar_icon)
            btnTestBarControl.setOnClickListener {
                toggleTestBarAnimation()
                collapseMenu()
            }
            
            // Save Current State as Profile
            val btnSaveProfile = menuView.findViewById<MaterialCardView>(R.id.menu_save_profile)
            btnSaveProfile.setOnClickListener {
                saveCurrentStateAsProfile()
                collapseMenu()
            }
            
            // Calibration
            val btnCalibrate = menuView.findViewById<MaterialCardView>(R.id.menu_calibrate)
            btnCalibrate.setOnClickListener {
                startCalibration()
                collapseMenu()
            }
            
            // Profiles (Full Management)
            val btnProfiles = menuView.findViewById<MaterialCardView>(R.id.menu_profiles)
            btnProfiles.setOnClickListener {
                showProfiles()
                collapseMenu()
            }
            
            // Settings
            val btnSettings = menuView.findViewById<MaterialCardView>(R.id.menu_settings)
            btnSettings.setOnClickListener {
                openSettings()
                collapseMenu()
            }
            
            // Close
            val btnClose = menuView.findViewById<MaterialCardView>(R.id.menu_close)
            btnClose.setOnClickListener {
                collapseMenu()
            }
        }
    }

    private fun updateProfileNameDisplay() {
        floatingBallView?.let { view ->
            val tvProfileName = view.findViewById<TextView>(R.id.floating_ball_profile_name)
            val activeProfile = profileRepository.getActiveProfile()
            if (activeProfile != null) {
                tvProfileName.text = activeProfile.name
                tvProfileName.visibility = View.VISIBLE
            } else {
                tvProfileName.visibility = View.GONE
            }
        }
    }

    private fun loadFloatingProfileList() {
        expandedMenuView?.let { menuView ->
            val recyclerView = menuView.findViewById<RecyclerView>(R.id.menu_profile_recycler)
            recyclerView.layoutManager = LinearLayoutManager(this)
            val profiles = profileRepository.getProfiles()
            val activeId = profileRepository.getActiveProfileId()
            floatingProfileAdapter = FloatingProfileAdapter(profiles, activeId) { profile ->
                profileRepository.setActiveProfileId(profile.id)
                updateProfileNameDisplay()
                loadFloatingProfileList()
                updateMenuActiveProfileName()
                showToast("已切换到: ${profile.name}")
            }
            recyclerView.adapter = floatingProfileAdapter
        }
    }

    private fun updateMenuActiveProfileName() {
        expandedMenuView?.let { menuView ->
            val tvActiveProfile = menuView.findViewById<TextView>(R.id.menu_active_profile_name)
            val activeProfile = profileRepository.getActiveProfile()
            tvActiveProfile.text = "当前: ${activeProfile?.name ?: "默认配置"}"
        }
    }

    private fun toggleTestBarAnimation() {
        // Send broadcast to TestBarActivity to toggle animation (system broadcast for cross-process)
        val intent = Intent("com.mingsiamz.cue.action.TOGGLE_TEST_BAR_ANIMATION")
        intent.setPackage(packageName)
        sendBroadcast(intent)
    }

    private fun saveCurrentStateAsProfile() {
        // Send broadcast to TestBarActivity to save current state (system broadcast for cross-process)
        val intent = Intent("com.mingsiamz.cue.action.SAVE_TEST_BAR_STATE")
        intent.setPackage(packageName)
        sendBroadcast(intent)
        showToast("已请求保存当前测试条状态")
    }

    private fun showToast(message: String) {
        Toast.makeText(this, message, Toast.LENGTH_SHORT).show()
    }

    // ==================== Floating Profile Adapter ====================

    // ViewHolder for floating profile list (defined as separate class to avoid inner class issues)
    class FloatingProfileViewHolder(view: View) : RecyclerView.ViewHolder(view) {
        val tvName: TextView = view.findViewById(R.id.tv_profile_name)
        val ivActive: ImageView = view.findViewById(R.id.iv_profile_active)
        val card: MaterialCardView = view.findViewById(R.id.card_profile)
    }

    inner class FloatingProfileAdapter(
        private var profiles: List<CalibrationProfile>,
        private val activeProfileId: String?,
        private val onProfileClick: (CalibrationProfile) -> Unit
    ) : RecyclerView.Adapter<FloatingProfileViewHolder>() {

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): FloatingProfileViewHolder {
            val view = LayoutInflater.from(parent.context)
                .inflate(R.layout.item_floating_profile, parent, false)
            return FloatingProfileViewHolder(view)
        }

        override fun onBindViewHolder(holder: FloatingProfileViewHolder, position: Int) {
            val profile = profiles[position]
            val isActive = profile.id == activeProfileId
            holder.tvName.text = profile.name
            holder.ivActive.visibility = if (isActive) View.VISIBLE else View.GONE
            holder.card.setCardBackgroundColor(
                ContextCompat.getColor(this@FloatingBallService, if (isActive) R.color.success_light else R.color.surface)
            )
            holder.itemView.setOnClickListener { onProfileClick(profile) }
        }

        override fun getItemCount(): Int = profiles.size

        fun updateProfiles(newProfiles: List<CalibrationProfile>, newActiveId: String?) {
            profiles = newProfiles
            notifyDataSetChanged()
        }
    }

    private fun handleFloatingBallTouch(v: View, event: MotionEvent): Boolean {
        when (event.action) {
            MotionEvent.ACTION_DOWN -> {
                initialX = v.x
                initialY = v.y
                initialTouchX = event.rawX
                initialTouchY = event.rawY
                isDragging = false
                
                // Show visual feedback
                v.animate().scaleX(1.1f).scaleY(1.1f).setDuration(100).start()
            }
            
            MotionEvent.ACTION_MOVE -> {
                val dx = event.rawX - initialTouchX
                val dy = event.rawY - initialTouchY
                
                if (Math.abs(dx) > 10 || Math.abs(dy) > 10) {
                    isDragging = true
                    updateFloatingBallPosition(initialX + dx, initialY + dy)
                    updateMenuPosition()
                }
            }
            
            MotionEvent.ACTION_UP -> {
                // Reset scale
                v.animate().scaleX(1f).scaleY(1f).setDuration(100).start()
                
                if (!isDragging) {
                    // Tap - toggle menu
                    toggleMenu()
                } else {
                    // Save position after drag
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
        floatingBallView?.let { view ->
            val params = view.layoutParams as WindowManager.LayoutParams
            
            // Constrain to screen bounds
            val screenWidth = windowManager.currentWindowMetrics.bounds.width()
            val screenHeight = windowManager.currentWindowMetrics.bounds.height()
            val ballSize = dpToPx(FLOATING_BALL_SIZE_DP)
            
            params.x = x.coerceIn(0f, (screenWidth - ballSize).toFloat()).toInt()
            params.y = y.coerceIn(0f, (screenHeight - ballSize - dpToPx(100)).toFloat()).toInt() // Leave space for status bar
            
            windowManager.updateViewLayout(view, params)
        }
    }

    private fun updateMenuPosition() {
        // Ensure menuLayoutParams is initialized
        if (menuLayoutParams == null) return
        
        expandedMenuView?.let { menuView ->
            floatingBallView?.let { ballView ->
                val params = menuLayoutParams!!
                val ballParams = ballView.layoutParams as WindowManager.LayoutParams
                params.x = ballParams.x + dpToPx(FLOATING_BALL_SIZE_DP) + dpToPx(8)
                params.y = ballParams.y
                try {
                    if (isExpanded) {
                        windowManager.updateViewLayout(menuView, params)
                    }
                } catch (e: Exception) {
                    // Menu not attached yet
                }
            }
        }
    }

    private fun toggleMenu() {
        if (isExpanded) {
            collapseMenu()
        } else {
            expandMenu()
        }
    }

    private fun expandMenu() {
        if (isExpanded || expandedMenuView == null || menuLayoutParams == null) return
        
        isExpanded = true
        // Menu position is already updated via menuLayoutParams in updateMenuPosition during drag
        
        // Update capture button text based on status
        expandedMenuView?.let { menuView ->
            val tvCaptureText = menuView.findViewById<TextView>(R.id.menu_capture_text)
            val ivCaptureIcon = menuView.findViewById<ImageView>(R.id.menu_capture_icon)
            tvCaptureText.text = if (isCaptureRunning) "停止捕获" else "开始捕获"
            ivCaptureIcon.setImageResource(if (isCaptureRunning) R.drawable.ic_stop else R.drawable.ic_play_arrow)
            
            // Update active profile name
            updateMenuActiveProfileName()
            
            // Update test bar control button
            val tvTestBarText = menuView.findViewById<TextView>(R.id.menu_test_bar_text)
            val ivTestBarIcon = menuView.findViewById<ImageView>(R.id.menu_test_bar_icon)
            // Note: We can't easily know if test bar is running from here, so use default
            tvTestBarText.text = "开始扫描"
            ivTestBarIcon.setImageResource(R.drawable.ic_play_arrow)
            
            windowManager.addView(menuView, menuLayoutParams!!)
            menuView.animate()
                ?.alpha(1f)
                ?.translationX(0f)
                ?.setDuration(200)
                ?.start()
        }
        
        // Animate floating ball
        floatingBallView?.animate()
            ?.rotation(45f)
            ?.setDuration(200)
            ?.start()
    }

    private fun collapseMenu() {
        if (!isExpanded || expandedMenuView == null) return
        
        isExpanded = false
        
        expandedMenuView?.animate()
            ?.alpha(0f)
            ?.translationX(-dpToPx(20).toFloat())
            ?.setDuration(200)
            ?.withEndAction {
                try {
                    windowManager.removeView(expandedMenuView!!)
                } catch (e: Exception) {
                    // Already removed
                }
            }
            ?.start()
        
        // Animate floating ball
        floatingBallView?.animate()
            ?.rotation(0f)
            ?.setDuration(200)
            ?.start()
    }

    private fun toggleCapture() {
        val intent = Intent(this, MainActivity::class.java).apply {
            action = if (isCaptureRunning) "STOP_CAPTURE" else "START_CAPTURE"
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
        }
        startActivity(intent)
    }

    private fun startCalibration() {
        val intent = Intent(this, CalibrationActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK
        }
        startActivity(intent)
    }

    private fun startTestBar() {
        val intent = Intent(this, TestBarActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK
        }
        startActivity(intent)
    }

    private fun showProfiles() {
        val intent = Intent(this, ProfilesActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK
        }
        startActivity(intent)
    }

    private fun openSettings() {
        val intent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
        }
        startActivity(intent)
    }

    fun updateCaptureStatus(running: Boolean) {
        isCaptureRunning = running
        // Update floating ball appearance
        floatingBallView?.let { view ->
            val iv = view.findViewById<ImageView>(R.id.floating_ball_icon)
            val pulseView = view.findViewById<View>(R.id.floating_ball_pulse)
            iv.setColorFilter(ContextCompat.getColor(this, if (running) R.color.success else R.color.primary))
            pulseView.visibility = if (running) View.VISIBLE else View.GONE
            
            if (running) {
                // Start pulse animation
                pulseView.animate()
                    .scaleX(1.5f)
                    .scaleY(1.5f)
                    .alpha(0f)
                    .setDuration(1000)
                    .setListener(object : android.animation.AnimatorListenerAdapter() {
                        override fun onAnimationEnd(animation: android.animation.Animator) {
                            pulseView.scaleX = 1f
                            pulseView.scaleY = 1f
                            pulseView.alpha = 1f
                            if (isCaptureRunning) {
                                pulseView.animate()
                                    .scaleX(1.5f)
                                    .scaleY(1.5f)
                                    .alpha(0f)
                                    .setDuration(1000)
                                    .setListener(this)
                                    .start()
                            }
                        }
                    })
                    .start()
            }
        }
        
        // Update menu if expanded
        if (isExpanded) {
            expandedMenuView?.let { menuView ->
                val tvCaptureText = menuView.findViewById<TextView>(R.id.menu_capture_text)
                val ivCaptureIcon = menuView.findViewById<ImageView>(R.id.menu_capture_icon)
                tvCaptureText.text = if (running) "停止捕获" else "开始捕获"
                ivCaptureIcon.setImageResource(if (running) R.drawable.ic_stop else R.drawable.ic_play_arrow)
            }
        }
    }

    private fun loadPosition() {
        sharedPrefs?.let { prefs ->
            val x = prefs.getInt("ball_x", dpToPx(16))
            val y = prefs.getInt("ball_y", dpToPx(200))
            floatingBallView?.let { view ->
                val params = view.layoutParams as WindowManager.LayoutParams
                params.x = x
                params.y = y
                windowManager.updateViewLayout(view, params)
            }
        }
    }

    private fun savePosition() {
        floatingBallView?.let { view ->
            val params = view.layoutParams as WindowManager.LayoutParams
            sharedPrefs?.edit()?.apply {
                putInt("ball_x", params.x)
                putInt("ball_y", params.y)
                apply()
            }
        }
    }

    private fun dpToPx(dp: Int): Int {
        return (dp * resources.displayMetrics.density).toInt()
    }

    override fun onDestroy() {
        super.onDestroy()
        Log.d("FloatingBallService", "onDestroy")
        
        try {
            LocalBroadcastManager.getInstance(this).unregisterReceiver(captureStatusReceiver)
        } catch (e: Exception) {
            // Already unregistered
        }
        
        try {
            unregisterReceiver(captureStatusReceiver)
        } catch (e: Exception) {
            // Already unregistered
        }
        
        floatingBallView?.let { view ->
            try {
                windowManager.removeView(view)
            } catch (e: Exception) {
                // Already removed
            }
        }
        
        expandedMenuView?.let { view ->
            try {
                windowManager.removeView(view)
            } catch (e: Exception) {
                // Already removed
            }
        }
        
        stopForeground(true)
    }

    override fun onBind(intent: Intent?): IBinder? = null
}
