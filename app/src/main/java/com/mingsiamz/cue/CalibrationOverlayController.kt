package com.mingsiamz.cue

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.os.SystemClock
import android.view.Gravity
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.view.inputmethod.InputMethodManager
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import com.mingsiamz.cue.config.ClickTarget
import com.mingsiamz.cue.config.HSVRange
import com.mingsiamz.cue.session.CalibrationDraft
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Full-screen calibration overlay drawn above the current app from a frozen screenshot.
 * Steps: drag ROI -> sample target color inside ROI -> tap the click target -> save.
 */
object CalibrationOverlayController {
    private var host: Host? = null

    fun show(context: Context, bitmap: Bitmap) {
        dismiss(context)
        try {
            val newHost = Host(context, bitmap)
            newHost.attach()
            host = newHost
        } catch (e: Exception) {
            bitmap.recycle()
            host = null
            CueRuntime.cancelCalibrationFromOverlay("无法显示标定覆盖层，请确认已授予悬浮窗权限")
        }
    }

    fun dismiss(context: Context) {
        val current = host ?: return
        host = null
        current.dispose()
    }

    private class Host(private val context: Context, private val frame: Bitmap) {
        private val density = context.resources.displayMetrics.density
        private val windowManager = context.getSystemService(Context.WINDOW_SERVICE) as WindowManager
        private val screenWidth = CueRuntime.screenBounds(context).first
        private val screenHeight = CueRuntime.screenBounds(context).second

        private enum class Step { ROI, HSV, TARGET }
        private var step = Step.ROI

        private var roiLeft = 0f
        private var roiTop = 0f
        private var roiRight = 0f
        private var roiBottom = 0f
        private var dragStartX = 0f
        private var dragStartY = 0f
        private var dragEndX = 0f
        private var dragEndY = 0f
        private var dragging = false

        private var hsvRange: HSVRange? = null
        private var sampledColor: Int = Color.TRANSPARENT
        private var sampleX = 0f
        private var sampleY = 0f

        private var targetX = 0f
        private var targetY = 0f
        private var targetSet = false

        private lateinit var root: FrameLayout
        private lateinit var canvasView: CalibrationCanvas
        private lateinit var titleView: TextView
        private lateinit var hintView: TextView
        private lateinit var prevButton: TextView
        private lateinit var nextButton: TextView
        private lateinit var swatchView: View
        private var attached = false

        private fun dp(value: Int): Int = (value * density + 0.5f).toInt()

        fun attach() {
            root = FrameLayout(context).apply {
                isFocusableInTouchMode = true
                isFocusable = true
                setBackgroundColor(Color.TRANSPARENT)
            }
            canvasView = CalibrationCanvas(context)
            root.addView(
                canvasView,
                FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT)
            )

            // Top bar.
            val topBar = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(14), dp(36), dp(14), dp(12))
                background = GradientDrawable().apply {
                    shape = GradientDrawable.RECTANGLE
                    setColor(0x99000000.toInt())
                }
            }
            titleView = TextView(context).apply {
                setTextColor(Color.WHITE)
                textSize = 16f
                setTypeface(typeface, Typeface.BOLD)
                maxLines = 2
            }
            topBar.addView(titleView, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            val cancelView = TextView(context).apply {
                text = "取消"
                setTextColor(Color.WHITE)
                textSize = 15f
                setPadding(dp(14), dp(10), dp(8), dp(10))
                isClickable = true
                setOnClickListener { CueRuntime.cancelCalibrationFromOverlay("已取消标定") }
            }
            topBar.addView(cancelView)
            root.addView(
                topBar,
                FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.TOP)
            )

            // Bottom instruction and navigation bar.
            val bottomBar = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(16), dp(12), dp(16), dp(34))
                background = GradientDrawable().apply {
                    shape = GradientDrawable.RECTANGLE
                    setColor(0xCC000000.toInt())
                }
            }
            val hintRow = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            hintView = TextView(context).apply {
                setTextColor(Color.WHITE)
                textSize = 14f
                setLineSpacing(0f, 1.15f)
            }
            hintRow.addView(hintView, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            swatchView = View(context).apply {
                background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(Color.GRAY)
                    setStroke(dp(2), Color.WHITE)
                }
            }
            hintRow.addView(
                swatchView,
                LinearLayout.LayoutParams(dp(28), dp(28)).apply { marginStart = dp(10) }
            )
            bottomBar.addView(hintRow)

            val buttonRow = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.END
                setPadding(0, dp(10), 0, 0)
            }
            prevButton = makeButton("上一步", false)
            nextButton = makeButton("下一步", true)
            buttonRow.addView(prevButton)
            buttonRow.addView(
                nextButton,
                LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                    marginStart = dp(10)
                }
            )
            bottomBar.addView(buttonRow)
            root.addView(
                bottomBar,
                FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM)
            )

            prevButton.setOnClickListener { goPrevious() }
            nextButton.setOnClickListener { goNext() }
            root.setOnKeyListener { _, keyCode, event ->
                if (keyCode == KeyEvent.KEYCODE_BACK && event.action == KeyEvent.ACTION_UP) {
                    if (step == Step.ROI) {
                        CueRuntime.cancelCalibrationFromOverlay("已取消标定")
                    } else {
                        goPrevious()
                    }
                    true
                } else {
                    false
                }
            }

            val params = WindowManager.LayoutParams(
                screenWidth,
                screenHeight,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                    WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
                    WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED,
                PixelFormat.TRANSLUCENT
            ).apply {
                gravity = Gravity.TOP or Gravity.START
                x = 0
                y = 0
                title = "CueCalibrationOverlay"
            }
            windowManager.addView(root, params)
            attached = true
            root.requestFocus()
            updateUi()
        }

        private fun makeButton(text: String, primary: Boolean): TextView {
            return TextView(context).apply {
                this.text = text
                textSize = 15f
                gravity = Gravity.CENTER
                setTextColor(Color.WHITE)
                setPadding(dp(18), dp(12), dp(18), dp(12))
                background = GradientDrawable().apply {
                    shape = GradientDrawable.RECTANGLE
                    cornerRadius = dp(8).toFloat()
                    setColor(if (primary) 0xFF1976D2.toInt() else 0xFF5F6368.toInt())
                }
                isClickable = true
                isFocusable = true
            }
        }

        private fun hasValidRoi(): Boolean =
            roiRight - roiLeft >= dp(8) && roiBottom - roiTop >= dp(8)

        private fun updateUi() {
            prevButton.visibility = if (step == Step.ROI) View.INVISIBLE else View.VISIBLE
            prevButton.isEnabled = step != Step.ROI
            swatchView.visibility = if (step == Step.ROI || sampledColor == Color.TRANSPARENT) View.GONE else View.VISIBLE
            if (sampledColor != Color.TRANSPARENT) {
                (swatchView.background as? GradientDrawable)?.setColor(sampledColor)
            }
            when (step) {
                Step.ROI -> {
                    titleView.text = "标定 1/3 · 选择检测区域"
                    hintView.text = if (hasValidRoi()) {
                        "检测区域已选择，可重新拖动调整；确认后点击下一步。"
                    } else {
                        "在截图上按住并拖动，框出要识别目标颜色的检测区域。"
                    }
                    nextButton.text = "下一步：选择颜色"
                    setNextEnabled(hasValidRoi() && !dragging)
                }
                Step.HSV -> {
                    titleView.text = "标定 2/3 · 采样目标颜色"
                    val range = hsvRange
                    hintView.text = if (range == null) {
                        "在框选的检测区域内点击要识别的目标颜色。"
                    } else {
                        "已采样：H ${range.hMin.roundToInt()}°–${range.hMax.roundToInt()}°，S ${"%.2f".format(range.sMin)}–${"%.2f".format(range.sMax)}，V ${"%.2f".format(range.vMin)}–${"%.2f".format(range.vMax)}。可在选区内重新点击。"
                    }
                    nextButton.text = "下一步：选择点击位置"
                    setNextEnabled(range != null)
                }
                Step.TARGET -> {
                    titleView.text = "标定 3/3 · 选择点击位置"
                    hintView.text = if (targetSet) {
                        "点击位置已选择，可再次点击调整；确认后点击保存。"
                    } else {
                        "在屏幕上点击检测触发后要模拟点击的位置。"
                    }
                    nextButton.text = "确认并保存"
                    setNextEnabled(targetSet)
                }
            }
        }

        private fun setNextEnabled(enabled: Boolean) {
            nextButton.isEnabled = enabled
            nextButton.alpha = if (enabled) 1f else 0.45f
        }

        private fun goPrevious() {
            when (step) {
                Step.ROI -> return
                Step.HSV -> {
                    step = Step.ROI
                    dragging = false
                }
                Step.TARGET -> step = Step.HSV
            }
            canvasView.invalidate()
            updateUi()
        }

        private fun goNext() {
            when (step) {
                Step.ROI -> {
                    if (!hasValidRoi() || dragging) return
                    step = Step.HSV
                }
                Step.HSV -> {
                    if (hsvRange == null) return
                    step = Step.TARGET
                }
                Step.TARGET -> {
                    if (!targetSet) return
                    openSaveDialog()
                    return
                }
            }
            canvasView.invalidate()
            updateUi()
        }

        private fun openSaveDialog() {
            val range = hsvRange ?: return
            val draft = CalibrationDraft(
                roiLeft = roiLeft.roundToInt(),
                roiTop = roiTop.roundToInt(),
                roiRight = roiRight.roundToInt(),
                roiBottom = roiBottom.roundToInt(),
                hsvRange = range,
                clickTarget = ClickTarget(targetX, targetY)
            )
            val session = CueRuntime.requireSession()
            SaveCalibrationOverlay.show(
                context = context,
                draft = draft,
                preferredProfileId = session.calibrationPreferredProfileId,
                preferredName = session.calibrationPreferredName,
                allowBack = true,
                onCancel = { CueRuntime.cancelCalibrationFromOverlay("已取消标定") },
                onBack = { CueRuntime.cancelCalibrationFromOverlay("已取消标定") },
                onSaved = { message -> CueRuntime.finishCalibrationAfterSave(message) }
            )
        }

        fun dispose() {
            if (!attached) {
                if (!frame.isRecycled) frame.recycle()
                return
            }
            attached = false
            try {
                windowManager.removeView(root)
            } catch (_: Exception) {
            }
            if (!frame.isRecycled) frame.recycle()
        }

        private fun toFrameX(viewX: Float): Float =
            (viewX * frame.width / canvasView.width.coerceAtLeast(1)).coerceIn(0f, (frame.width - 1).toFloat())

        private fun toFrameY(viewY: Float): Float =
            (viewY * frame.height / canvasView.height.coerceAtLeast(1)).coerceIn(0f, (frame.height - 1).toFloat())

        private fun toViewX(frameX: Float): Float = frameX * canvasView.width / frame.width
        private fun toViewY(frameY: Float): Float = frameY * canvasView.height / frame.height

        private fun onRoiTouch(event: MotionEvent): Boolean {
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    dragStartX = toFrameX(event.x)
                    dragStartY = toFrameY(event.y)
                    dragEndX = dragStartX
                    dragEndY = dragStartY
                    dragging = true
                    canvasView.invalidate()
                    updateUi()
                }
                MotionEvent.ACTION_MOVE -> {
                    if (dragging) {
                        dragEndX = toFrameX(event.x)
                        dragEndY = toFrameY(event.y)
                        canvasView.invalidate()
                    }
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    if (dragging) {
                        dragEndX = toFrameX(event.x)
                        dragEndY = toFrameY(event.y)
                        dragging = false
                        val newLeft = min(dragStartX, dragEndX)
                        val newRight = max(dragStartX, dragEndX)
                        val newTop = min(dragStartY, dragEndY)
                        val newBottom = max(dragStartY, dragEndY)
                        val changed = newLeft != roiLeft || newRight != roiRight || newTop != roiTop || newBottom != roiBottom
                        roiLeft = newLeft
                        roiTop = newTop
                        roiRight = newRight
                        roiBottom = newBottom
                        if (changed) {
                            hsvRange = null
                            sampledColor = Color.TRANSPARENT
                            targetSet = false
                        }
                        if (!hasValidRoi()) {
                            roiLeft = 0f; roiTop = 0f; roiRight = 0f; roiBottom = 0f
                        }
                        canvasView.invalidate()
                        updateUi()
                    }
                }
            }
            return true
        }

        private fun onHsvTouch(event: MotionEvent): Boolean {
            if (event.actionMasked == MotionEvent.ACTION_UP) {
                val x = toFrameX(event.x)
                val y = toFrameY(event.y)
                if (x < roiLeft || x >= roiRight || y < roiTop || y >= roiBottom) return true
                val px = x.toInt().coerceIn(0, frame.width - 1)
                val py = y.toInt().coerceIn(0, frame.height - 1)
                val color = frame.getPixel(px, py)
                val hsv = FloatArray(3)
                Color.colorToHSV(color, hsv)
                if (hsv[1] <= 0.01f) {
                    // Pure white/black/gray has no meaningful hue; still allow sampling
                    // but tell the user why the preview looks flat.
                    hintView.text = "提示：该颜色接近灰白，可能难以与其他内容区分。"
                }
                sampledColor = color
                sampleX = px.toFloat()
                sampleY = py.toFloat()
                hsvRange = HSVRange.fromColor(hsv[0], hsv[1], hsv[2])
                canvasView.invalidate()
                updateUi()
                if (hsv[1] <= 0.01f) {
                    hintView.text = "提示：该颜色接近灰白，可能难以与其他内容区分。"
                }
            }
            return true
        }

        private fun onTargetTouch(event: MotionEvent): Boolean {
            if (event.actionMasked == MotionEvent.ACTION_UP) {
                targetX = toFrameX(event.x).coerceAtLeast(1f)
                targetY = toFrameY(event.y).coerceAtLeast(1f)
                targetSet = true
                canvasView.invalidate()
                updateUi()
            }
            return true
        }

        private inner class CalibrationCanvas(ctx: Context) : View(ctx) {
            private val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE
                strokeWidth = dp(2).toFloat()
                color = 0xFF00E5FF.toInt()
            }
            private val dimPaint = Paint().apply { color = 0x66000000 }
            private val markerFillPaint = Paint(Paint.ANTI_ALIAS_FLAG)
            private val markerStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE
                strokeWidth = dp(3).toFloat()
                color = Color.WHITE
            }
            private val targetPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE
                strokeWidth = dp(3).toFloat()
                color = 0xFFFF1744.toInt()
            }

            override fun onDraw(canvas: Canvas) {
                super.onDraw(canvas)
                if (frame.isRecycled || width <= 0 || height <= 0) return
                val dst = RectF(0f, 0f, width.toFloat(), height.toFloat())
                canvas.drawBitmap(frame, null, dst, null)

                when (step) {
                    Step.ROI -> {
                        val (l, t, r, b) = if (dragging) {
                            val a = min(dragStartX, dragEndX); val c = max(dragStartX, dragEndX)
                            val d = min(dragStartY, dragEndY); val e = max(dragStartY, dragEndY)
                            listOf(toViewX(a), toViewY(d), toViewX(c), toViewY(e))
                        } else {
                            listOf(toViewX(roiLeft), toViewY(roiTop), toViewX(roiRight), toViewY(roiBottom))
                        }
                        if (r > l && b > t) {
                            drawDimOutside(canvas, l, t, r, b)
                            canvas.drawRect(l, t, r, b, borderPaint)
                        } else {
                            canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), dimPaint)
                        }
                    }
                    Step.HSV -> {
                        val l = toViewX(roiLeft); val t = toViewY(roiTop)
                        val r = toViewX(roiRight); val b = toViewY(roiBottom)
                        if (r > l && b > t) {
                            drawDimOutside(canvas, l, t, r, b)
                            canvas.drawRect(l, t, r, b, borderPaint)
                        }
                        if (sampledColor != Color.TRANSPARENT) {
                            val cx = toViewX(sampleX); val cy = toViewY(sampleY)
                            markerFillPaint.color = sampledColor
                            canvas.drawCircle(cx, cy, dp(9).toFloat(), markerFillPaint)
                            canvas.drawCircle(cx, cy, dp(12).toFloat(), markerStrokePaint)
                        }
                    }
                    Step.TARGET -> {
                        val l = toViewX(roiLeft); val t = toViewY(roiTop)
                        val r = toViewX(roiRight); val b = toViewY(roiBottom)
                        if (r > l && b > t) {
                            borderPaint.alpha = 170
                            canvas.drawRect(l, t, r, b, borderPaint)
                            borderPaint.alpha = 255
                        }
                        if (targetSet) {
                            val cx = toViewX(targetX); val cy = toViewY(targetY)
                            val radius = dp(18).toFloat()
                            canvas.drawCircle(cx, cy, radius + dp(3), markerStrokePaint)
                            canvas.drawCircle(cx, cy, radius, targetPaint)
                            canvas.drawLine(cx - dp(28), cy, cx + dp(28), cy, targetPaint)
                            canvas.drawLine(cx, cy - dp(28), cx, cy + dp(28), targetPaint)
                            markerFillPaint.color = 0xFFFF1744.toInt()
                            canvas.drawCircle(cx, cy, dp(4).toFloat(), markerFillPaint)
                        }
                    }
                }
            }

            private fun drawDimOutside(c: Canvas, l: Float, t: Float, r: Float, b: Float) {
                val w = width.toFloat(); val h = height.toFloat()
                if (t > 0) c.drawRect(0f, 0f, w, t, dimPaint)
                if (b < h) c.drawRect(0f, b, w, h, dimPaint)
                if (l > 0) c.drawRect(0f, t, l, b, dimPaint)
                if (r < w) c.drawRect(r, t, w, b, dimPaint)
            }

            override fun onTouchEvent(event: MotionEvent): Boolean {
                return when (step) {
                    Step.ROI -> onRoiTouch(event)
                    Step.HSV -> onHsvTouch(event)
                    Step.TARGET -> onTargetTouch(event)
                }
            }
        }
    }
}
