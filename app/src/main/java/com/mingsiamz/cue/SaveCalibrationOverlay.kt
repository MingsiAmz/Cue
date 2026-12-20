package com.mingsiamz.cue

import android.app.Activity
import android.app.Dialog
import android.content.Context
import android.content.DialogInterface
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.text.InputType
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import com.mingsiamz.cue.config.CalibrationProfile
import com.mingsiamz.cue.session.CalibrationDraft

/**
 * Shared save dialog for calibration data. Works both above the calibration overlay
 * (application context, TYPE_APPLICATION_OVERLAY) and from an Activity (e.g. the test bar).
 */
object SaveCalibrationOverlay {
    private const val NEW_TARGET = "__new_profile__"

    private var dialog: Dialog? = null
    private var confirmDialog: Dialog? = null

    fun show(
        context: Context,
        draft: CalibrationDraft,
        preferredProfileId: String?,
        preferredName: String?,
        allowBack: Boolean,
        onCancel: () -> Unit,
        onBack: () -> Unit,
        onSaved: (String) -> Unit
    ) {
        dismiss(context)
        val session = CueRuntime.requireSession()
        val appContext = context
        val density = appContext.resources.displayMetrics.density
        fun dp(value: Int): Int = (value * density + 0.5f).toInt()

        var newNameDraft: String = preferredName?.trim().orEmpty()
        var selectedProfileId: String? = preferredProfileId?.takeIf { id -> session.profiles.any { it.id == id } }

        val root = LinearLayout(appContext).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(18), dp(20), dp(14))
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(16).toFloat()
                setColor(Color.WHITE)
            }
        }

        fun label(text: String, sizeSp: Float, bold: Boolean = false, color: Int = 0xFF1B1B1F.toInt()): TextView {
            return TextView(appContext).apply {
                this.text = text
                textSize = sizeSp
                setTextColor(color)
                if (bold) setTypeface(typeface, Typeface.BOLD)
                setLineSpacing(0f, 1.1f)
            }
        }

        root.addView(label("保存标定状态", 20f, bold = true))
        root.addView(label("选择覆盖已有标定状态，或输入名称新建标定状态。", 13f, color = 0xFF5F6368.toInt()).apply {
            setPadding(0, dp(4), 0, dp(12))
        })

        root.addView(label("名称", 13f, bold = true, color = 0xFF3C4043.toInt()).apply {
            setPadding(0, 0, 0, dp(4))
        })
        val nameInput = EditText(appContext).apply {
            hint = "输入标定状态名称"
            textSize = 16f
            inputType = InputType.TYPE_CLASS_TEXT
            imeOptions = EditorInfo.IME_ACTION_DONE
            maxLines = 1
            setSingleLine(true)
            setTextColor(0xFF1B1B1F.toInt())
            setHintTextColor(0xFF9AA0A6.toInt())
            setPadding(dp(12), dp(10), dp(12), dp(10))
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(8).toFloat()
                setColor(0xFFF1F3F4.toInt())
            }
        }
        root.addView(nameInput, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))

        root.addView(label("保存到", 13f, bold = true, color = 0xFF3C4043.toInt()).apply {
            setPadding(0, dp(12), 0, dp(4))
        })

        val radioGroup = RadioGroup(appContext).apply { orientation = RadioGroup.VERTICAL }
        val scroll = ScrollView(appContext).apply { isVerticalScrollBarEnabled = false }
        scroll.addView(radioGroup, android.widget.FrameLayout.LayoutParams(
            android.widget.FrameLayout.LayoutParams.MATCH_PARENT,
            android.widget.FrameLayout.LayoutParams.WRAP_CONTENT
        ))
        root.addView(scroll, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(150)))

        val radioIds = mutableMapOf<Int, String>()
        fun addRadio(target: String, labelText: String, checked: Boolean) {
            val radio = RadioButton(appContext).apply {
                id = View.generateViewId()
                text = labelText
                textSize = 15f
                setTextColor(0xFF1B1B1F.toInt())
                buttonTintList = android.content.res.ColorStateList.valueOf(0xFF1976D2.toInt())
                setPadding(0, dp(2), 0, dp(2))
                isChecked = checked
            }
            radioGroup.addView(radio, RadioGroup.LayoutParams(RadioGroup.LayoutParams.MATCH_PARENT, RadioGroup.LayoutParams.WRAP_CONTENT))
            radioIds[radio.id] = target
        }

        session.profiles.forEach { profile ->
            val labelText = if (profile.id == session.activeProfileId) "${profile.name}  ·  当前" else profile.name
            addRadio(profile.id, labelText, checked = selectedProfileId == profile.id)
        }
        addRadio(NEW_TARGET, "＋ 新建标定状态", checked = selectedProfileId == null)

        fun refreshNameField() {
            val existing = selectedProfileId?.let { id -> session.profiles.firstOrNull { it.id == id } }
            if (existing != null) {
                nameInput.isEnabled = false
                nameInput.alpha = 0.65f
                nameInput.setText(existing.name)
            } else {
                nameInput.isEnabled = true
                nameInput.alpha = 1f
                if (nameInput.text.toString() != newNameDraft) nameInput.setText(newNameDraft)
            }
        }

        radioGroup.setOnCheckedChangeListener { _, checkedId ->
            val target = radioIds[checkedId] ?: return@setOnCheckedChangeListener
            val previousWasNew = selectedProfileId == null
            if (previousWasNew && target != NEW_TARGET) {
                newNameDraft = nameInput.text.toString()
            }
            selectedProfileId = if (target == NEW_TARGET) null else target
            refreshNameField()
            if (selectedProfileId == null) {
                nameInput.requestFocus()
                nameInput.setSelection(nameInput.text.length)
            }
        }

        val errorText = label("", 13f, color = 0xFFD93025.toInt()).apply {
            visibility = View.GONE
            setPadding(0, dp(8), 0, 0)
        }
        root.addView(errorText)

        val buttonRow = LinearLayout(appContext).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.END
            setPadding(0, dp(10), 0, 0)
        }
        fun actionButton(text: String, primary: Boolean): TextView {
            return TextView(appContext).apply {
                this.text = text
                textSize = 15f
                gravity = Gravity.CENTER
                setTextColor(Color.WHITE)
                setPadding(dp(18), dp(10), dp(18), dp(10))
                background = GradientDrawable().apply {
                    shape = GradientDrawable.RECTANGLE
                    cornerRadius = dp(8).toFloat()
                    setColor(if (primary) 0xFF1976D2.toInt() else 0xFF5F6368.toInt())
                }
                isClickable = true
                isFocusable = true
            }
        }

        val cancelButton = actionButton("取消", false)
        val saveButton = actionButton("保存", true)
        buttonRow.addView(cancelButton)
        buttonRow.addView(saveButton, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
            marginStart = dp(10)
        })
        root.addView(buttonRow)

        val overlayDialog = Dialog(appContext, android.R.style.Theme_Material_Light_Dialog_Alert)
        dialog = overlayDialog
        overlayDialog.setContentView(root)
        overlayDialog.setCancelable(true)
        overlayDialog.setCanceledOnTouchOutside(true)
        val window = overlayDialog.window
        if (window != null) {
            if (appContext !is Activity) {
                window.setType(WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY)
            }
            window.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            window.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
            window.setDimAmount(0.45f)
            window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE or WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE)
        }
        overlayDialog.setOnCancelListener {
            // Back or tap outside: do not leave state half-transitioned.
            val backAction = allowBack
            dialog = null
            overlayDialog.dismiss()
            if (backAction) onBack() else onCancel()
        }
        overlayDialog.setOnKeyListener { _, keyCode, event ->
            if (keyCode == KeyEvent.KEYCODE_BACK && event.action == KeyEvent.ACTION_UP) {
                overlayDialog.cancel()
                true
            } else false
        }

        fun closeSilently() {
            confirmDialog?.dismiss()
            confirmDialog = null
            if (dialog === overlayDialog) dialog = null
            overlayDialog.setOnCancelListener(null)
            overlayDialog.dismiss()
        }

        fun showError(message: String) {
            errorText.text = message
            errorText.visibility = View.VISIBLE
        }

        fun commitNew() {
            val result = CueRuntime.requireSession().saveCalibrationAsNew(nameInput.text.toString(), draft)
            if (result.success) {
                closeSilently()
                onSaved(result.message ?: "已保存标定状态")
            } else {
                showError(result.message ?: "保存失败")
            }
        }

        fun commitExisting(profile: CalibrationProfile) {
            val result = CueRuntime.requireSession().overwriteCalibration(profile.id, draft)
            if (result.success) {
                closeSilently()
                onSaved(result.message ?: "已保存标定状态")
            } else {
                showError(result.message ?: "保存失败")
            }
        }

        fun showOverwriteConfirm(profile: CalibrationProfile) {
            confirmDialog?.dismiss()
            val confirmRoot = LinearLayout(appContext).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(22), dp(18), dp(22), dp(14))
                background = GradientDrawable().apply {
                    shape = GradientDrawable.RECTANGLE
                    cornerRadius = dp(16).toFloat()
                    setColor(Color.WHITE)
                }
            }
            confirmRoot.addView(label("覆盖「${profile.name}」？", 18f, bold = true))
            confirmRoot.addView(label("只更新该状态的检测区域、目标颜色与点击位置，保留名称和其他设置。", 14f, color = 0xFF5F6368.toInt()).apply {
                setPadding(0, dp(8), 0, dp(12))
            })
            val confirmButtons = LinearLayout(appContext).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.END
            }
            val backButton = actionButton("返回", false)
            val confirmButton = actionButton("确认覆盖", true)
            confirmButtons.addView(backButton)
            confirmButtons.addView(confirmButton, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                marginStart = dp(10)
            })
            confirmRoot.addView(confirmButtons)

            val confirm = Dialog(appContext, android.R.style.Theme_Material_Light_Dialog_Alert)
            confirmDialog = confirm
            confirm.setContentView(confirmRoot)
            confirm.setCancelable(true)
            val cw = confirm.window
            if (cw != null) {
                if (appContext !is Activity) cw.setType(WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY)
                cw.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
                cw.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
                cw.setDimAmount(0.35f)
            }
            backButton.setOnClickListener { confirm.dismiss() }
            confirmButton.setOnClickListener {
                if (confirmDialog === confirm) confirmDialog = null
                confirm.dismiss()
                commitExisting(profile)
            }
            confirm.setOnCancelListener { if (confirmDialog === confirm) confirmDialog = null }
            try {
                confirm.show()
                cw?.setLayout(minOf(CueRuntime.screenBounds(appContext).first - dp(48), dp(380)), WindowManager.LayoutParams.WRAP_CONTENT)
                cw?.setGravity(Gravity.CENTER)
            } catch (_: Exception) {
                confirmDialog = null
                showError("无法显示确认窗口")
            }
        }

        cancelButton.setOnClickListener {
            closeSilently()
            onCancel()
        }
        saveButton.setOnClickListener {
            errorText.visibility = View.GONE
            val targetId = selectedProfileId
            if (targetId == null) {
                commitNew()
            } else {
                val profile = CueRuntime.requireSession().profiles.firstOrNull { it.id == targetId }
                if (profile == null) {
                    showError("标定状态不存在")
                } else {
                    // Never overwrite silently: ask for explicit confirmation first.
                    showOverwriteConfirm(profile)
                }
            }
        }

        refreshNameField()
        try {
            overlayDialog.show()
            window?.setLayout(minOf(CueRuntime.screenBounds(appContext).first - dp(32), dp(420)), WindowManager.LayoutParams.WRAP_CONTENT)
            window?.setGravity(Gravity.CENTER)
            if (nameInput.isEnabled) {
                nameInput.requestFocus()
                nameInput.setSelection(nameInput.text.length)
                window?.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE)
            }
        } catch (_: Exception) {
            dialog = null
            Toast.makeText(appContext, "无法显示保存窗口，请确认已授予悬浮窗权限", Toast.LENGTH_SHORT).show()
            onCancel()
        }
    }

    /** Closes any visible shared save dialog without invoking its callbacks. */
    fun dismiss(context: Context) {
        confirmDialog?.setOnCancelListener(null)
        confirmDialog?.setOnDismissListener(null)
        confirmDialog?.dismiss()
        confirmDialog = null
        dialog?.setOnCancelListener(null)
        dialog?.dismiss()
        dialog = null
    }
}
