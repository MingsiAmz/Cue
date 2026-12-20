package com.mingsiamz.cue.config

import android.content.Context
import android.content.SharedPreferences
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Repository for managing multiple named calibration profiles.
 * Uses SharedPreferences with Gson for persistence.
 */
class CalibrationProfileRepository(private val context: Context) {

    private val prefs: SharedPreferences = context.getSharedPreferences("cue_profiles", Context.MODE_PRIVATE)
    private val gson = Gson()
    private val profileListType = object : TypeToken<List<CalibrationProfile>>() {}.type

    private val KEY_PROFILES = "calibration_profiles"
    private val KEY_ACTIVE_PROFILE_ID = "active_profile_id"

    // Reactive callbacks
    private var profileListListeners = mutableListOf<(List<CalibrationProfile>) -> Unit>()
    private var activeProfileListeners = mutableListOf<(CalibrationProfile?) -> Unit>()

    init {
        // Ensure at least one default profile exists
        if (getProfiles().isEmpty()) {
            val defaultProfile = CalibrationProfile.createDefault("默认配置")
            saveProfiles(listOf(defaultProfile))
            setActiveProfileId(defaultProfile.id)
        }
    }

    // ==================== Profile List Operations ====================

    fun getProfiles(): List<CalibrationProfile> {
        val json = prefs.getString(KEY_PROFILES, null)
        return if (json != null) {
            gson.fromJson(json, profileListType)
        } else {
            emptyList()
        }
    }

    fun saveProfiles(profiles: List<CalibrationProfile>) {
        prefs.edit().apply {
            putString(KEY_PROFILES, gson.toJson(profiles))
            apply()
        }
        notifyProfileListChanged(profiles)
    }

    fun addProfile(profile: CalibrationProfile): CalibrationProfile {
        val profiles = getProfiles().toMutableList()
        profiles.add(profile)
        saveProfiles(profiles)
        return profile
    }

    fun updateProfile(profile: CalibrationProfile): Boolean {
        val profiles = getProfiles().toMutableList()
        val index = profiles.indexOfFirst { it.id == profile.id }
        if (index >= 0) {
            profiles[index] = profile.copy(updatedAt = System.currentTimeMillis())
            saveProfiles(profiles)
            // If this is the active profile, notify active profile listeners
            if (getActiveProfileId() == profile.id) {
                notifyActiveProfileChanged(profile)
            }
            return true
        }
        return false
    }

    fun deleteProfile(profileId: String): Boolean {
        val profiles = getProfiles().toMutableList()
        val initialSize = profiles.size
        profiles.removeAll { it.id == profileId }
        if (profiles.size < initialSize) {
            saveProfiles(profiles)
            // If deleted profile was active, switch to first available
            if (getActiveProfileId() == profileId) {
                val newActive = profiles.firstOrNull()
                if (newActive != null) {
                    setActiveProfileId(newActive.id)
                } else {
                    // No profiles left, create default
                    val defaultProfile = CalibrationProfile.createDefault("默认配置")
                    saveProfiles(listOf(defaultProfile))
                    setActiveProfileId(defaultProfile.id)
                }
            }
            return true
        }
        return false
    }

    fun getProfileById(profileId: String): CalibrationProfile? {
        return getProfiles().firstOrNull { it.id == profileId }
    }

    // ==================== Active Profile Operations ====================

    fun getActiveProfileId(): String? {
        return prefs.getString(KEY_ACTIVE_PROFILE_ID, null)
    }

    fun setActiveProfileId(profileId: String) {
        prefs.edit().apply {
            putString(KEY_ACTIVE_PROFILE_ID, profileId)
            apply()
        }
        val profile = getProfileById(profileId)
        notifyActiveProfileChanged(profile)
    }

    fun getActiveProfile(): CalibrationProfile? {
        val activeId = getActiveProfileId()
        return if (activeId != null) getProfileById(activeId) else getProfiles().firstOrNull()
    }

    // ==================== Reactive Callbacks ====================

    fun observeProfiles(listener: (List<CalibrationProfile>) -> Unit) {
        profileListListeners.add(listener)
        listener(getProfiles())
    }

    fun removeProfileListListener(listener: (List<CalibrationProfile>) -> Unit) {
        profileListListeners.remove(listener)
    }

    fun observeActiveProfile(listener: (CalibrationProfile?) -> Unit) {
        activeProfileListeners.add(listener)
        listener(getActiveProfile())
    }

    fun removeActiveProfileListener(listener: (CalibrationProfile?) -> Unit) {
        activeProfileListeners.remove(listener)
    }

    private fun notifyProfileListChanged(profiles: List<CalibrationProfile>) {
        for (listener in profileListListeners) {
            listener(profiles)
        }
    }

    private fun notifyActiveProfileChanged(profile: CalibrationProfile?) {
        for (listener in activeProfileListeners) {
            listener(profile)
        }
    }

    // ==================== Convenience Methods for Backward Compatibility ====================

    /** @deprecated Use getActiveProfile() and updateProfile() instead */
    @Deprecated("Use profile-based API", ReplaceWith("getActiveProfile()?.detectorConfig ?: DetectorConfig.DEFAULT"))
    fun getDetectorConfig(): DetectorConfig {
        return getActiveProfile()?.detectorConfig ?: DetectorConfig.DEFAULT
    }

    /** @deprecated Use getActiveProfile() and updateProfile() instead */
    @Deprecated("Use profile-based API", ReplaceWith("getActiveProfile()?.clickTarget ?: ClickTarget()"))
    fun getClickTarget(): ClickTarget {
        return getActiveProfile()?.clickTarget ?: ClickTarget()
    }

    /** @deprecated Use profile-based API */
    @Deprecated("Use profile-based API", ReplaceWith("getActiveProfile()?.let { p -> updateProfile(p.copyWithConfig(config, clickTarget)) }"))
    fun saveDetectorConfig(config: DetectorConfig) {
        getActiveProfile()?.let { profile ->
            updateProfile(profile.copyWithConfig(config, profile.clickTarget))
        }
    }

    /** @deprecated Use profile-based API */
    @Deprecated("Use profile-based API", ReplaceWith("getActiveProfile()?.let { p -> updateProfile(p.copyWithConfig(p.detectorConfig, target)) }"))
    fun saveClickTarget(target: ClickTarget) {
        getActiveProfile()?.let { profile ->
            updateProfile(profile.copyWithConfig(profile.detectorConfig, target))
        }
    }

    /** @deprecated Use profile-based API */
    @Deprecated("Use profile-based API")
    fun saveClickTarget(x: Float, y: Float) {
        saveClickTarget(ClickTarget(x, y))
    }

    /** @deprecated Use profile-based API */
    @Deprecated("Use profile-based API")
    fun saveRoi(left: Int, top: Int, right: Int, bottom: Int) {
        getActiveProfile()?.let { profile ->
            val config = profile.detectorConfig.apply {
                roiLeft = left
                roiTop = top
                roiRight = right
                roiBottom = bottom
            }
            updateProfile(profile.copyWithConfig(config, profile.clickTarget))
        }
    }

    /** @deprecated Use profile-based API */
    @Deprecated("Use profile-based API")
    fun saveHsvRange(range: HSVRange) {
        getActiveProfile()?.let { profile ->
            val config = profile.detectorConfig.apply {
                hsvRange = range
            }
            updateProfile(profile.copyWithConfig(config, profile.clickTarget))
        }
    }

    /** @deprecated Use profile-based API */
    @Deprecated("Use profile-based API")
    fun saveCooldownMs(cooldownMs: Long) {
        getActiveProfile()?.let { profile ->
            val config = profile.detectorConfig.apply {
                this.cooldownMs = cooldownMs
            }
            updateProfile(profile.copyWithConfig(config, profile.clickTarget))
        }
    }

    /** @deprecated Use profile-based API */
    @Deprecated("Use profile-based API")
    fun resetAll() {
        val defaultProfile = CalibrationProfile.createDefault("默认配置")
        saveProfiles(listOf(defaultProfile))
        setActiveProfileId(defaultProfile.id)
    }
}
