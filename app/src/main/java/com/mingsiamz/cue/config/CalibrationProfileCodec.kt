package com.mingsiamz.cue.config

import com.google.gson.Gson
import com.google.gson.JsonObject
import com.google.gson.JsonParser

/**
 * Pure (Android-free) JSON codec for calibration profiles.
 *
 * Records are read field-by-field with defaults for anything missing. Gson bypasses Kotlin
 * constructors, so a missing nested object would otherwise become null and crash at the non-null
 * boundary. This is also the upgrade path for profiles written before test bar settings,
 * sensitivity mode or schemaVersion existed.
 */
object CalibrationProfileCodec {
    private val gson = Gson()

    fun encode(profiles: List<CalibrationProfile>): String = gson.toJson(profiles)

    fun decode(raw: String?): List<CalibrationProfile> {
        if (raw.isNullOrBlank()) return emptyList()
        return try {
            val array = JsonParser.parseString(raw).asJsonArray
            array.mapNotNull { element ->
                if (!element.isJsonObject) return@mapNotNull null
                runCatching { normalize(element.asJsonObject) }.getOrNull()
            }
        } catch (_: Exception) {
            emptyList()
        }
    }

    private fun normalize(source: JsonObject): CalibrationProfile {
        val obj = source.deepCopy()

        val detector: JsonObject = obj.get("detectorConfig")
            ?.takeIf { it.isJsonObject }?.asJsonObject?.deepCopy() ?: JsonObject()
        val defaultDetector = gson.toJsonTree(DetectorConfig.DEFAULT).asJsonObject
        defaultDetector.entrySet().forEach { (key, value) ->
            if (!detector.has(key) || detector.get(key).isJsonNull) detector.add(key, value)
        }
        val legacyDefault = gson.toJsonTree(DetectorConfig.DEFAULT).asJsonObject
        if (detector.get("sensitivityMode")?.isJsonPrimitive != true) {
            detector.addProperty("sensitivityMode", DetectorConfig.MODE_LEVEL)
        }
        if (detector.get("cooldownMs")?.isJsonPrimitive != true) {
            detector.add("cooldownMs", legacyDefault.get("cooldownMs"))
        }
        if (detector.get("hsvRange")?.isJsonObject != true) {
            detector.add("hsvRange", legacyDefault.get("hsvRange"))
        } else {
            val hsv = detector.getAsJsonObject("hsvRange")
            val defaultHsv = legacyDefault.getAsJsonObject("hsvRange")
            defaultHsv.entrySet().forEach { (key, value) ->
                if (!hsv.has(key) || hsv.get(key).isJsonNull) hsv.add(key, value)
            }
        }
        obj.add("detectorConfig", detector)

        if (obj.get("clickTarget")?.isJsonObject != true) {
            obj.add("clickTarget", gson.toJsonTree(ClickTarget()))
        } else {
            val target = obj.getAsJsonObject("clickTarget")
            val defaultTarget = gson.toJsonTree(ClickTarget()).asJsonObject
            defaultTarget.entrySet().forEach { (key, value) ->
                if (!target.has(key) || target.get(key).isJsonNull) target.add(key, value)
            }
        }

        if (obj.get("testBarConfig")?.isJsonObject != true) {
            obj.add("testBarConfig", gson.toJsonTree(TestBarConfig.DEFAULT))
        } else {
            val bar = obj.getAsJsonObject("testBarConfig")
            val defaultBar = gson.toJsonTree(TestBarConfig.DEFAULT).asJsonObject
            defaultBar.entrySet().forEach { (key, value) ->
                if (!bar.has(key) || bar.get(key).isJsonNull) bar.add(key, value)
            }
        }

        if (obj.get("id")?.takeIf { it.isJsonPrimitive }?.asString.isNullOrBlank()) {
            obj.addProperty("id", java.util.UUID.randomUUID().toString())
        }
        if (obj.get("name")?.takeIf { it.isJsonPrimitive }?.asString.isNullOrBlank()) {
            obj.addProperty("name", "默认配置")
        }
        val now = System.currentTimeMillis()
        if (obj.get("createdAt")?.isJsonPrimitive != true) obj.addProperty("createdAt", now)
        if (obj.get("updatedAt")?.isJsonPrimitive != true) obj.addProperty("updatedAt", now)
        obj.addProperty("schemaVersion", CalibrationProfile.CURRENT_SCHEMA_VERSION)

        val profile = gson.fromJson(obj, CalibrationProfile::class.java)
        return profile.copy(
            schemaVersion = CalibrationProfile.CURRENT_SCHEMA_VERSION,
            detectorConfig = profile.detectorConfig ?: DetectorConfig.DEFAULT,
            clickTarget = profile.clickTarget ?: ClickTarget(),
            testBarConfig = profile.testBarConfig ?: TestBarConfig.DEFAULT
        )
    }
}
