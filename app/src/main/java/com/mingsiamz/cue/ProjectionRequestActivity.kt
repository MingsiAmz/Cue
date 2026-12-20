package com.mingsiamz.cue

import android.app.Activity
import android.content.Intent
import android.media.projection.MediaProjectionConfig
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import com.mingsiamz.cue.session.AuthPurpose

/**
 * Invisible trampoline that asks the system for a fresh MediaProjection token without
 * bringing the main Cue UI to the foreground. Used from the floating ball.
 */
class ProjectionRequestActivity : ComponentActivity() {
    private var purposeName: String? = null
    private var delivered = false

    private val launcher = registerForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.StartActivityForResult()
    ) { result ->
        deliver(result.resultCode == RESULT_OK, result.resultCode, result.data)
        finish()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Restore the purpose before handling recreation, otherwise deliver(false)
        // would return early and leave CueSession stuck in AUTHORIZING/calibration.
        purposeName = intent.getStringExtra(EXTRA_PURPOSE)
        if (savedInstanceState != null) {
            // A configuration change / process recreation cannot resume a system consent
            // flow reliably; cancel it instead of leaving the session waiting.
            deliver(false, RESULT_CANCELED, null)
            finish()
            return
        }
        val purpose = runCatching { AuthPurpose.valueOf(purposeName.orEmpty()) }.getOrNull()
        if (purpose == null) {
            finish()
            return
        }
        val manager = getSystemService(MediaProjectionManager::class.java)
        try {
            val captureIntent = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                manager.createScreenCaptureIntent(MediaProjectionConfig.createConfigForDefaultDisplay())
            } else {
                manager.createScreenCaptureIntent()
            }
            launcher.launch(captureIntent)
        } catch (_: Exception) {
            deliver(false, RESULT_CANCELED, null)
            finish()
        }
    }

    private fun deliver(granted: Boolean, resultCode: Int, data: Intent?) {
        if (delivered) return
        delivered = true
        val name = purposeName ?: return
        CueRuntime.onProjectionAuthorizationResult(name, granted, resultCode, data)
    }

    override fun onDestroy() {
        if (!delivered && isFinishing && !isChangingConfigurations) {
            // User left without completing consent.
            deliver(false, RESULT_CANCELED, null)
        }
        super.onDestroy()
    }

    companion object {
        const val EXTRA_PURPOSE = "purpose"
    }
}
