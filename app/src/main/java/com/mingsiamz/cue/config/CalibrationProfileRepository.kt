package com.mingsiamz.cue.config

import android.content.Context
import android.content.SharedPreferences

/**
 * Android SharedPreferences adapter for calibration profiles. The actual snapshot format and
 * legacy-field normalisation live in the pure CalibrationProfileCodec so they are unit-testable.
 */
class CalibrationProfileRepository(context: Context) {

    private val prefs: SharedPreferences =
        context.applicationContext.getSharedPreferences("cue_profiles", Context.MODE_PRIVATE)

    fun loadProfiles(): List<CalibrationProfile> =
        CalibrationProfileCodec.decode(prefs.getString(KEY_PROFILES, null))

    fun loadActiveProfileId(): String? = prefs.getString(KEY_ACTIVE_PROFILE_ID, null)

    fun save(profiles: List<CalibrationProfile>, activeProfileId: String?) {
        prefs.edit()
            .putString(KEY_PROFILES, CalibrationProfileCodec.encode(profiles))
            .putString(KEY_ACTIVE_PROFILE_ID, activeProfileId)
            .apply()
    }

    companion object {
        const val KEY_PROFILES = "calibration_profiles"
        const val KEY_ACTIVE_PROFILE_ID = "active_profile_id"
    }
}
