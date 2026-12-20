package com.mingsiamz.cue

import android.graphics.Bitmap
import android.graphics.Color
import com.mingsiamz.cue.config.DetectorConfig
import com.mingsiamz.cue.config.HSVRange
import com.mingsiamz.cue.session.TriggerRule
import kotlin.math.roundToInt

/**
 * Android bitmap adapter around the shared TriggerRule. The ROI is stored in absolute
 * screen coordinates; captured frames can be smaller, so coordinates are mapped into the
 * frame before scanning.
 */
class Detector(
    private var screenWidth: Int = 0,
    private var screenHeight: Int = 0
) {
    private var config: DetectorConfig = DetectorConfig.DEFAULT
    private val rule = TriggerRule()
    private val hsv = FloatArray(3)

    fun configure(newConfig: DetectorConfig, newScreenWidth: Int, newScreenHeight: Int) {
        val changed = config != newConfig || screenWidth != newScreenWidth || screenHeight != newScreenHeight
        config = newConfig
        screenWidth = newScreenWidth
        screenHeight = newScreenHeight
        if (changed) rule.reset()
    }

    fun reset() {
        rule.reset()
    }

    fun detect(bitmap: Bitmap, nowMs: Long): TriggerResult {
        val rect = mappedRoi(bitmap) ?: return TriggerResult(false, -1, -1)
        if (!hasMatch(bitmap, rect.left, rect.top, rect.right, rect.bottom, config.hsvRange)) {
            rule.evaluate(false, nowMs, config.cooldownMs, config.sensitivityMode)
            return TriggerResult(false, -1, -1)
        }
        val triggered = rule.evaluate(true, nowMs, config.cooldownMs, config.sensitivityMode)
        val cx = (rect.left + rect.right) / 2
        val cy = (rect.top + rect.bottom) / 2
        return TriggerResult(triggered, cx, cy)
    }

    /**
     * Pure "is the target color currently inside the ROI" check, independent of trigger
     * arming/cooldown. Used by diagnostic paths and tests.
     */
    fun hasAnyMatch(bitmap: Bitmap): Boolean {
        val rect = mappedRoi(bitmap) ?: return false
        return hasMatch(bitmap, rect.left, rect.top, rect.right, rect.bottom, config.hsvRange)
    }

    private fun mappedRoi(bitmap: Bitmap): android.graphics.Rect? {
        if (!config.hasValidRoi() || bitmap.width <= 0 || bitmap.height <= 0) return null
        val srcW = if (screenWidth > 0) screenWidth else bitmap.width
        val srcH = if (screenHeight > 0) screenHeight else bitmap.height
        val sx = bitmap.width.toFloat() / srcW.toFloat()
        val sy = bitmap.height.toFloat() / srcH.toFloat()
        val left = (config.roiLeft * sx).roundToInt().coerceIn(0, bitmap.width)
        val top = (config.roiTop * sy).roundToInt().coerceIn(0, bitmap.height)
        val right = (config.roiRight * sx).roundToInt().coerceIn(0, bitmap.width)
        val bottom = (config.roiBottom * sy).roundToInt().coerceIn(0, bitmap.height)
        if (right <= left || bottom <= top) return null
        return android.graphics.Rect(left, top, right, bottom)
    }

    private fun hasMatch(bitmap: Bitmap, left: Int, top: Int, right: Int, bottom: Int, range: HSVRange): Boolean {
        val width = right - left
        val height = bottom - top
        if (width <= 0 || height <= 0) return false
        val row = IntArray(width)
        for (y in top until bottom) {
            bitmap.getPixels(row, 0, width, left, y, width, 1)
            for (x in 0 until width) {
                Color.colorToHSV(row[x], hsv)
                if (range.contains(hsv[0], hsv[1], hsv[2])) return true
            }
        }
        return false
    }
}

data class TriggerResult(
    val triggered: Boolean,
    val cx: Int,
    val cy: Int
)
