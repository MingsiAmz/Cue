package com.mingsiamz.cue.config

import android.graphics.Rect
import android.os.Parcel
import android.os.Parcelable
import com.google.gson.annotations.SerializedName
import kotlin.math.max
import kotlin.math.min

/**
 * HSV color range for color detection.
 * Uses mutable properties for compatibility with existing code, but implements Parcelable.
 */
data class HSVRange(
    @SerializedName("hMin") var hMin: Float = 0f,
    @SerializedName("hMax") var hMax: Float = 360f,
    @SerializedName("sMin") var sMin: Float = 0f,
    @SerializedName("sMax") var sMax: Float = 1f,
    @SerializedName("vMin") var vMin: Float = 0f,
    @SerializedName("vMax") var vMax: Float = 1f
) : Parcelable {

    fun contains(h: Float, s: Float, v: Float): Boolean {
        return h >= hMin && h <= hMax && s >= sMin && s <= sMax && v >= vMin && v <= vMax
    }

    companion object {
        fun fromColor(h: Float, s: Float, v: Float, hTol: Float = 10f, sTol: Float = 0.15f, vTol: Float = 0.15f): HSVRange {
            return HSVRange(
                hMin = max(0f, h - hTol),
                hMax = min(360f, h + hTol),
                sMin = max(0f, s - sTol),
                sMax = min(1f, s + sTol),
                vMin = max(0f, v - vTol),
                vMax = min(1f, v + vTol)
            )
        }

        @Suppress("UNUSED_PARAMETER")
        val CREATOR: Parcelable.Creator<HSVRange> = object : Parcelable.Creator<HSVRange> {
            override fun createFromParcel(parcel: Parcel): HSVRange {
                return HSVRange(
                    hMin = parcel.readFloat(),
                    hMax = parcel.readFloat(),
                    sMin = parcel.readFloat(),
                    sMax = parcel.readFloat(),
                    vMin = parcel.readFloat(),
                    vMax = parcel.readFloat()
                )
            }

            override fun newArray(size: Int): Array<HSVRange?> {
                return arrayOfNulls(size)
            }
        }
    }

    override fun writeToParcel(dest: Parcel, flags: Int) {
        dest.writeFloat(hMin)
        dest.writeFloat(hMax)
        dest.writeFloat(sMin)
        dest.writeFloat(sMax)
        dest.writeFloat(vMin)
        dest.writeFloat(vMax)
    }

    override fun describeContents(): Int = 0
}

/**
 * Detector configuration including ROI, HSV range, and cooldown.
 */
data class DetectorConfig(
    @SerializedName("roiLeft") var roiLeft: Int = 0,
    @SerializedName("roiTop") var roiTop: Int = 0,
    @SerializedName("roiRight") var roiRight: Int = 0,
    @SerializedName("roiBottom") var roiBottom: Int = 0,
    @SerializedName("hsvRange") var hsvRange: HSVRange = HSVRange(),
    @SerializedName("cooldownMs") var cooldownMs: Long = 1000,
    @SerializedName("sensitivityMode") var sensitivityMode: Int = MODE_LEVEL
) : Parcelable {

    fun roi(): Rect? {
        return if (roiRight > roiLeft && roiBottom > roiTop) {
            Rect(roiLeft, roiTop, roiRight, roiBottom)
        } else null
    }

    fun hasValidRoi(): Boolean = roiRight > roiLeft && roiBottom > roiTop

    companion object {
        const val MODE_EDGE = 0
        const val MODE_LEVEL = 1

        val DEFAULT = DetectorConfig()

        @Suppress("UNUSED_PARAMETER")
        val CREATOR: Parcelable.Creator<DetectorConfig> = object : Parcelable.Creator<DetectorConfig> {
            override fun createFromParcel(parcel: Parcel): DetectorConfig {
                return DetectorConfig(
                    roiLeft = parcel.readInt(),
                    roiTop = parcel.readInt(),
                    roiRight = parcel.readInt(),
                    roiBottom = parcel.readInt(),
                    hsvRange = parcel.readParcelable(HSVRange::class.java.classLoader) ?: HSVRange(),
                    cooldownMs = parcel.readLong(),
                    sensitivityMode = parcel.readInt()
                )
            }

            override fun newArray(size: Int): Array<DetectorConfig?> {
                return arrayOfNulls(size)
            }
        }
    }

    override fun writeToParcel(dest: Parcel, flags: Int) {
        dest.writeInt(roiLeft)
        dest.writeInt(roiTop)
        dest.writeInt(roiRight)
        dest.writeInt(roiBottom)
        dest.writeParcelable(hsvRange, flags)
        dest.writeLong(cooldownMs)
        dest.writeInt(sensitivityMode)
    }

    override fun describeContents(): Int = 0
}

/**
 * Click target coordinates.
 */
data class ClickTarget(
    @SerializedName("x") var x: Float = 0f,
    @SerializedName("y") var y: Float = 0f
) : Parcelable {

    fun hasValidTarget(): Boolean = x > 0 && y > 0

    companion object {
        @Suppress("UNUSED_PARAMETER")
        val CREATOR: Parcelable.Creator<ClickTarget> = object : Parcelable.Creator<ClickTarget> {
            override fun createFromParcel(parcel: Parcel): ClickTarget {
                return ClickTarget(
                    x = parcel.readFloat(),
                    y = parcel.readFloat()
                )
            }

            override fun newArray(size: Int): Array<ClickTarget?> {
                return arrayOfNulls(size)
            }
        }
    }

    override fun writeToParcel(dest: Parcel, flags: Int) {
        dest.writeFloat(x)
        dest.writeFloat(y)
    }

    override fun describeContents(): Int = 0
}
