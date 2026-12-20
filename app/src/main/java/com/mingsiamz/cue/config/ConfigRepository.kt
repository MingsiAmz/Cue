package com.mingsiamz.cue.config

import android.content.Context
import android.content.SharedPreferences
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

class ConfigRepository(private val context: Context) {

    private val prefs: SharedPreferences = context.getSharedPreferences("cue_config", Context.MODE_PRIVATE)
    private val gson = Gson()

    private val KEY_DETECTOR_CONFIG = "detector_config"
    private val KEY_CLICK_TARGET = "click_target"

    // Blocking getters for Service usage
    fun getDetectorConfig(): DetectorConfig {
        val json = prefs.getString(KEY_DETECTOR_CONFIG, null)
        return if (json != null) {
            gson.fromJson(json, DetectorConfig::class.java)
        } else {
            DetectorConfig.DEFAULT
        }
    }

    fun getClickTarget(): ClickTarget {
        val json = prefs.getString(KEY_CLICK_TARGET, null)
        return if (json != null) {
            gson.fromJson(json, ClickTarget::class.java)
        } else {
            ClickTarget()
        }
    }

    // Reactive callbacks - simple listener pattern
    private var detectorConfigListeners = mutableListOf<(DetectorConfig) -> Unit>()
    private var clickTargetListeners = mutableListOf<(ClickTarget) -> Unit>()

    fun observeDetectorConfig(listener: (DetectorConfig) -> Unit) {
        detectorConfigListeners.add(listener)
        listener(getDetectorConfig())
    }

    fun observeClickTarget(listener: (ClickTarget) -> Unit) {
        clickTargetListeners.add(listener)
        listener(getClickTarget())
    }

    fun removeDetectorConfigListener(listener: (DetectorConfig) -> Unit) {
        detectorConfigListeners.remove(listener)
    }

    fun removeClickTargetListener(listener: (ClickTarget) -> Unit) {
        clickTargetListeners.remove(listener)
    }

    private fun notifyDetectorConfig(config: DetectorConfig) {
        for (listener in detectorConfigListeners) {
            listener(config)
        }
    }

    private fun notifyClickTarget(target: ClickTarget) {
        for (listener in clickTargetListeners) {
            listener(target)
        }
    }

    // Setters
    fun saveDetectorConfig(config: DetectorConfig) {
        prefs.edit().apply {
            putString(KEY_DETECTOR_CONFIG, gson.toJson(config))
            apply()
        }
        notifyDetectorConfig(config)
    }

    fun saveClickTarget(target: ClickTarget) {
        prefs.edit().apply {
            putString(KEY_CLICK_TARGET, gson.toJson(target))
            apply()
        }
        notifyClickTarget(target)
    }

    fun saveRoi(left: Int, top: Int, right: Int, bottom: Int) {
        val config = getDetectorConfig().apply {
            roiLeft = left
            roiTop = top
            roiRight = right
            roiBottom = bottom
        }
        saveDetectorConfig(config)
    }

    fun saveHsvRange(range: HSVRange) {
        val config = getDetectorConfig().apply {
            hsvRange = range
        }
        saveDetectorConfig(config)
    }

    fun saveCooldownMs(cooldownMs: Long) {
        val config = getDetectorConfig().apply {
            this.cooldownMs = cooldownMs
        }
        saveDetectorConfig(config)
    }

    fun saveClickTarget(x: Float, y: Float) {
        saveClickTarget(ClickTarget(x, y))
    }

    fun resetAll() {
        prefs.edit().apply {
            clear()
            apply()
        }
        notifyDetectorConfig(DetectorConfig.DEFAULT)
        notifyClickTarget(ClickTarget())
    }
}