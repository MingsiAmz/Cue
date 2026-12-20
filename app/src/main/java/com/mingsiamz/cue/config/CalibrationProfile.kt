package com.mingsiamz.cue.config

import android.os.Parcel
import android.os.Parcelable
import com.google.gson.annotations.SerializedName
import java.util.UUID

/**
 * Calibration profile containing all detector and click settings with a user-defined name.
 * Stored as a list in SharedPreferences via CalibrationProfileRepository.
 */
data class CalibrationProfile(
    @SerializedName("id") val id: String = UUID.randomUUID().toString(),
    @SerializedName("name") var name: String = "默认配置",
    @SerializedName("detectorConfig") var detectorConfig: DetectorConfig = DetectorConfig.DEFAULT,
    @SerializedName("clickTarget") var clickTarget: ClickTarget = ClickTarget(),
    @SerializedName("createdAt") val createdAt: Long = System.currentTimeMillis(),
    @SerializedName("updatedAt") var updatedAt: Long = System.currentTimeMillis(),
    @SerializedName("testBarConfig") var testBarConfig: TestBarConfig = TestBarConfig.DEFAULT,
    @SerializedName("schemaVersion") var schemaVersion: Int = CURRENT_SCHEMA_VERSION
) : Parcelable {

    constructor(parcel: Parcel) : this(
        id = parcel.readString() ?: UUID.randomUUID().toString(),
        name = parcel.readString() ?: "默认配置",
        detectorConfig = parcel.readParcelable(DetectorConfig::class.java.classLoader) ?: DetectorConfig.DEFAULT,
        clickTarget = parcel.readParcelable(ClickTarget::class.java.classLoader) ?: ClickTarget(),
        createdAt = parcel.readLong(),
        updatedAt = parcel.readLong(),
        testBarConfig = parcel.readParcelable(TestBarConfig::class.java.classLoader) ?: TestBarConfig.DEFAULT,
        schemaVersion = parcel.readInt()
    )

    override fun writeToParcel(dest: Parcel, flags: Int) {
        dest.writeString(id)
        dest.writeString(name)
        dest.writeParcelable(detectorConfig, flags)
        dest.writeParcelable(clickTarget, flags)
        dest.writeLong(createdAt)
        dest.writeLong(updatedAt)
        dest.writeParcelable(testBarConfig, flags)
        dest.writeInt(schemaVersion)
    }

    override fun describeContents(): Int = 0

    companion object {
        const val CURRENT_SCHEMA_VERSION = 2

        @Suppress("UNUSED_PARAMETER")
        val CREATOR: Parcelable.Creator<CalibrationProfile> = object : Parcelable.Creator<CalibrationProfile> {
            override fun createFromParcel(parcel: Parcel): CalibrationProfile {
                return CalibrationProfile(parcel)
            }

            override fun newArray(size: Int): Array<CalibrationProfile?> {
                return arrayOfNulls(size)
            }
        }

        fun createDefault(name: String = "默认配置"): CalibrationProfile {
            return CalibrationProfile(name = name, testBarConfig = TestBarConfig.DEFAULT)
        }
    }

    fun copyWithName(newName: String): CalibrationProfile {
        return copy(name = newName, updatedAt = System.currentTimeMillis())
    }

    fun copyWithConfig(detectorConfig: DetectorConfig, clickTarget: ClickTarget): CalibrationProfile {
        return copy(detectorConfig = detectorConfig, clickTarget = clickTarget, updatedAt = System.currentTimeMillis())
    }
}
