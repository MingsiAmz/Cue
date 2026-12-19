package com.mingsiamz.cue

import android.graphics.Bitmap
import android.graphics.Color

class Detector {

    var roiLeft: Int = 0
    var roiTop: Int = 0
    var roiRight: Int = 0
    var roiBottom: Int = 0

    var hMin: Float = 0f
    var hMax: Float = 360f
    var sMin: Float = 0f
    var sMax: Float = 1f
    var vMin: Float = 0f
    var vMax: Float = 1f

    var cooldownMs: Long = 1000

    private var lastTriggerTime: Long = 0
    private var wasTriggered: Boolean = false

    fun detect(bitmap: Bitmap): TriggerResult {
        val width = bitmap.width
        val height = bitmap.height

        val left = if (roiRight > roiLeft) roiLeft else 0
        val top = if (roiBottom > roiTop) roiTop else 0
        val right = if (roiRight > roiLeft) roiRight else width
        val bottom = if (roiBottom > roiTop) roiBottom else height

        val cols = right - left
        val rows = bottom - top
        if (cols <= 0 || rows <= 0) {
            return TriggerResult(triggered = false, cx = -1, cy = -1)
        }

        val colCounts = IntArray(cols)
        var totalMatch = 0

        for (y in top until bottom) {
            for (x in left until right) {
                if (colorMatch(bitmap.getPixel(x, y))) {
                    colCounts[x - left]++
                    totalMatch++
                }
            }
        }

        var bestCol = -1
        var bestCount = -1
        for (i in colCounts.indices) {
            if (colCounts[i] > bestCount) {
                bestCount = colCounts[i]
                bestCol = i
            }
        }

        if (bestCol < 0 || bestCount == 0) {
            val now = System.currentTimeMillis()
            if (now - lastTriggerTime > cooldownMs) {
                wasTriggered = false
            }
            return TriggerResult(triggered = false, cx = -1, cy = -1)
        }

        var bestRow = top + rows / 2
        for (y in top until bottom) {
            if (colorMatch(bitmap.getPixel(left + bestCol, y))) {
                bestRow = y
                break
            }
        }

        val triggered = totalMatch > 0
        val now = System.currentTimeMillis()
        val justTriggered = triggered && !wasTriggered && (now - lastTriggerTime > cooldownMs)

        if (justTriggered) {
            lastTriggerTime = now
            wasTriggered = true
        } else if (!triggered) {
            wasTriggered = false
        }

        return TriggerResult(
            triggered = justTriggered,
            cx = left + bestCol,
            cy = bestRow
        )
    }

    private fun colorMatch(color: Int): Boolean {
        val hsv = FloatArray(3)
        Color.colorToHSV(color, hsv)
        return hsv[0] >= hMin && hsv[0] <= hMax &&
               hsv[1] >= sMin && hsv[1] <= sMax &&
               hsv[2] >= vMin && hsv[2] <= vMax
    }

    fun reset() {
        lastTriggerTime = 0
        wasTriggered = false
    }
}

data class TriggerResult(
    val triggered: Boolean,
    val cx: Int,
    val cy: Int
)
