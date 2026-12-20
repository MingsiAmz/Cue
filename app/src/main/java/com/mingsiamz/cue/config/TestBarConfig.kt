package com.mingsiamz.cue.config

import android.os.Parcel
import android.os.Parcelable
import com.google.gson.annotations.SerializedName

/**
 * Visual and timing settings of the horizontal test bar. These values belong to a calibration
 * profile and are deliberately stored separately from the detector's ROI / HSV range so that
 * saving test bar settings can never overwrite calibration data.
 */
data class TestBarConfig(
    @SerializedName("barWidthDp") val barWidthDp: Int = 800,
    @SerializedName("barHeightDp") val barHeightDp: Int = 40,
    @SerializedName("indicatorWidthDp") val indicatorWidthDp: Int = 8,
    @SerializedName("indicatorHeightDp") val indicatorHeightDp: Int = 60,
    @SerializedName("sweepDurationMs") val sweepDurationMs: Long = 2000L,
    @SerializedName("targetZoneStartRatio") val targetZoneStartRatio: Float = 0.45f,
    @SerializedName("targetZoneEndRatio") val targetZoneEndRatio: Float = 0.55f,
    @SerializedName("targetZoneColor") val targetZoneColor: Int = 0xFFFF5722.toInt(),
    @SerializedName("barBackgroundColor") val barBackgroundColor: Int = 0xFFFFFFFF.toInt(),
    @SerializedName("indicatorColor") val indicatorColor: Int = 0xFF2196F3.toInt(),
    @SerializedName("clickIntervalMs") val clickIntervalMs: Long = 500L
) : Parcelable {

    constructor(parcel: Parcel) : this(
        barWidthDp = parcel.readInt(),
        barHeightDp = parcel.readInt(),
        indicatorWidthDp = parcel.readInt(),
        indicatorHeightDp = parcel.readInt(),
        sweepDurationMs = parcel.readLong(),
        targetZoneStartRatio = parcel.readFloat(),
        targetZoneEndRatio = parcel.readFloat(),
        targetZoneColor = parcel.readInt(),
        barBackgroundColor = parcel.readInt(),
        indicatorColor = parcel.readInt(),
        clickIntervalMs = parcel.readLong()
    )

    override fun writeToParcel(dest: Parcel, flags: Int) {
        dest.writeInt(barWidthDp)
        dest.writeInt(barHeightDp)
        dest.writeInt(indicatorWidthDp)
        dest.writeInt(indicatorHeightDp)
        dest.writeLong(sweepDurationMs)
        dest.writeFloat(targetZoneStartRatio)
        dest.writeFloat(targetZoneEndRatio)
        dest.writeInt(targetZoneColor)
        dest.writeInt(barBackgroundColor)
        dest.writeInt(indicatorColor)
        dest.writeLong(clickIntervalMs)
    }

    override fun describeContents(): Int = 0

    companion object {
        val DEFAULT = TestBarConfig()

        @Suppress("UNUSED_PARAMETER")
        val CREATOR: Parcelable.Creator<TestBarConfig> = object : Parcelable.Creator<TestBarConfig> {
            override fun createFromParcel(parcel: Parcel): TestBarConfig = TestBarConfig(parcel)
            override fun newArray(size: Int): Array<TestBarConfig?> = arrayOfNulls(size)
        }
    }
}
