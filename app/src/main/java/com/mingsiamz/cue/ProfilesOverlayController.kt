package com.mingsiamz.cue

import android.app.Activity
import android.app.Dialog
import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import com.mingsiamz.cue.config.CalibrationProfile
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Dedicated "标定状态" overlay panel opened from the floating ball menu. It manages
 * profiles in place without jumping to an in-app page that could be covered by the target
 * app. All operations go through CueSession so validation and persistence stay shared.
 */
object ProfilesOverlayController {
    private var panel: Dialog? = null
    private var tempDialog: Dialog? = null

    fun show(context: Context) {
        dismiss(context)
        val density = context.resources.displayMetrics.density
        fun dp(value: Int): Int = (value * density + 0.5f).toInt()

        val root = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(16), dp(18), dp(12))
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(16).toFloat()
                setColor(Color.WHITE)
            }
        }

        val titleRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        titleRow.addView(TextView(context).apply {
            text = "标定状态"
            textSize = 20f
            setTextColor(0xFF1B1B1F.toInt())
            setTypeface(typeface, Typeface.BOLD)
        }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        val closeText = TextView(context).apply {
            text = "关闭"
            textSize = 15f
            setTextColor(0xFF1976D2.toInt())
            setPadding(dp(12), dp(8), dp(4), dp(8))
            isClickable = true
            setOnClickListener { dismiss(context) }
        }
        titleRow.addView(closeText)
        root.addView(titleRow)
        root.addView(TextView(context).apply {
            text = "点击「设为当前」切换状态；每个状态独立保存标定与测试条参数。"
            textSize = 13f
            setTextColor(0xFF5F6368.toInt())
            setPadding(0, dp(4), 0, dp(8))
        })

        val list = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        val scroll = ScrollView(context).apply {
            isVerticalScrollBarEnabled = false
            addView(list, android.widget.FrameLayout.LayoutParams(
                android.widget.FrameLayout.LayoutParams.MATCH_PARENT,
                android.widget.FrameLayout.LayoutParams.WRAP_CONTENT
            ))
        }
        val screenHeight = CueRuntime.screenBounds(context).second
        root.addView(
            scroll,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                minOf(dp(380), (screenHeight * 0.46f).toInt())
            )
        )

        val footer = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(10), 0, 0)
        }
        val countText = TextView(context).apply {
            textSize = 13f
            setTextColor(0xFF5F6368.toInt())
        }
        footer.addView(countText, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        footer.addView(actionButton(context, "保存当前标定", false).apply {
            setOnClickListener {
                CueRuntime.showSaveCurrentProfileDialog()
            }
        }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
            marginStart = dp(4)
        })
        footer.addView(actionButton(context, "＋ 新建", true).apply {
            setOnClickListener { showNewNameDialog(context) }
        }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
            marginStart = dp(4)
        })
        root.addView(footer)

        fun button(text: String, primary: Boolean, enabled: Boolean = true): TextView {
            return actionButton(context, text, primary, enabled)
        }

        fun rebuild() {
            list.removeAllViews()
            val profiles = CueRuntime.requireSession().profiles
            countText.text = "共 ${profiles.size} 个状态"
            val activeId = CueRuntime.requireSession().activeProfileId
            profiles.forEach { profile ->
                val card = LinearLayout(context).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(dp(12), dp(10), dp(12), dp(10))
                    background = GradientDrawable().apply {
                        shape = GradientDrawable.RECTANGLE
                        cornerRadius = dp(10).toFloat()
                        setColor(0xFFF1F3F4.toInt())
                    }
                }
                fun selectProfile() {
                    if (profile.id == activeId) return
                    val result = CueRuntime.requireSession().setActiveProfile(profile.id)
                    if (result.success) {
                        CueRuntime.showToast(context, "已切换到「${profile.name}」")
                        rebuild()
                    } else {
                        CueRuntime.showToast(context, result.message ?: "切换失败")
                    }
                }
                card.isClickable = true
                card.setOnClickListener { selectProfile() }
                val nameRow = LinearLayout(context).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                }
                val nameText = TextView(context).apply {
                    text = profile.name
                    textSize = 16f
                    setTextColor(0xFF1B1B1F.toInt())
                    setTypeface(typeface, Typeface.BOLD)
                }
                nameRow.addView(nameText, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
                if (profile.id == activeId) {
                    nameRow.addView(TextView(context).apply {
                        text = "当前"
                        textSize = 12f
                        setTextColor(Color.WHITE)
                        setPadding(dp(8), dp(2), dp(8), dp(2))
                        background = GradientDrawable().apply {
                            shape = GradientDrawable.RECTANGLE
                            cornerRadius = dp(6).toFloat()
                            setColor(0xFF1976D2.toInt())
                        }
                    })
                }
                card.addView(nameRow)

                val cfg = profile.detectorConfig
                val calibrated = cfg.hasValidRoi() && profile.clickTarget.hasValidTarget()
                val updated = SimpleDateFormat("MM-dd HH:mm", Locale.getDefault()).format(Date(profile.updatedAt))
                val statusText = if (calibrated) {
                    "已标定 · 点击 (${profile.clickTarget.x.toInt()}, ${profile.clickTarget.y.toInt()}) · 更新 $updated"
                } else {
                    "未完成标定 · 更新 $updated"
                }
                card.addView(TextView(context).apply {
                    text = statusText
                    textSize = 12f
                    setTextColor(0xFF5F6368.toInt())
                    setPadding(0, dp(2), 0, dp(8))
                })

                val actions = LinearLayout(context).apply {
                    orientation = LinearLayout.HORIZONTAL
                }
                val selectBtn = button(if (profile.id == activeId) "当前" else "设为当前", false, profile.id != activeId)
                val renameBtn = button("重命名", false)
                val overwriteBtn = button("重新标定", false)
                val deleteBtn = button("删除", false, true)
                (deleteBtn.background as? GradientDrawable)?.setColor(0xFFB3261E.toInt())
                selectBtn.setOnClickListener { selectProfile() }
                renameBtn.setOnClickListener { showRenameDialogFor(context, profile) { rebuild() } }
                overwriteBtn.setOnClickListener { CueRuntime.startProfileOverwriteCalibration(profile.id) }
                deleteBtn.setOnClickListener { showDeleteConfirm(context, profile) { rebuild() } }

                fun addAction(view: TextView, weight: Float = 1f) {
                    actions.addView(
                        view,
                        LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, weight).apply {
                            marginStart = dp(4)
                        }
                    )
                }
                addAction(selectBtn)
                addAction(renameBtn)
                addAction(overwriteBtn)
                addAction(deleteBtn)
                card.addView(actions)
                list.addView(
                    card,
                    LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                        bottomMargin = dp(8)
                    }
                )
            }
        }

        val dialog = Dialog(context, android.R.style.Theme_Material_Light_Dialog_Alert)
        panel = dialog
        dialog.setContentView(root)
        dialog.setCancelable(true)
        dialog.setCanceledOnTouchOutside(true)
        val window = dialog.window
        if (window != null) {
            if (context !is Activity) {
                window.setType(WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY)
            }
            window.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            window.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
            window.setDimAmount(0.4f)
        }
        val session = CueRuntime.requireSession()
        val sessionListener: (com.mingsiamz.cue.session.CueSession) -> Unit = {
            if (panel === dialog) rebuild()
        }
        session.addListener(sessionListener)
        dialog.setOnDismissListener {
            session.removeListener(sessionListener)
            if (panel === dialog) panel = null
        }
        rebuild()
        try {
            dialog.show()
            window?.setLayout(
                minOf(CueRuntime.screenBounds(context).first - dp(28), dp(460)),
                WindowManager.LayoutParams.WRAP_CONTENT
            )
            window?.setGravity(Gravity.CENTER)
        } catch (_: Exception) {
            session.removeListener(sessionListener)
            panel = null
            Toast.makeText(context, "无法显示标定状态面板，请确认已授予悬浮窗权限", Toast.LENGTH_SHORT).show()
        }
    }

    private fun actionButton(context: Context, text: String, primary: Boolean, enabled: Boolean = true): TextView {
        val density = context.resources.displayMetrics.density
        fun dp(v: Int) = (v * density + 0.5f).toInt()
        return TextView(context).apply {
            this.text = text
            textSize = 13f
            gravity = Gravity.CENTER
            setTextColor(Color.WHITE)
            setPadding(dp(10), dp(8), dp(10), dp(8))
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(7).toFloat()
                setColor(if (primary) 0xFF1976D2.toInt() else 0xFF5F6368.toInt())
            }
            isEnabled = enabled
            isClickable = enabled
            alpha = if (enabled) 1f else 0.5f
        }
    }

    private fun baseDialog(context: Context, content: LinearLayout): Dialog {
        val dialog = Dialog(context, android.R.style.Theme_Material_Light_Dialog_Alert)
        dialog.setContentView(content)
        dialog.setCancelable(true)
        val window = dialog.window
        if (window != null) {
            if (context !is Activity) window.setType(WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY)
            window.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            window.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
            window.setDimAmount(0.4f)
            window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE or WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE)
        }
        return dialog
    }

    private fun panelRoot(context: Context): LinearLayout {
        val density = context.resources.displayMetrics.density
        val dp = { v: Int -> (v * density + 0.5f).toInt() }
        return LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(18), dp(20), dp(14))
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(16).toFloat()
                setColor(Color.WHITE)
            }
        }
    }

    private fun showDialogSafely(context: Context, dialog: Dialog, widthDp: Int = 380) {
        tempDialog?.dismiss()
        tempDialog = dialog
        dialog.setOnCancelListener {
            if (tempDialog === dialog) tempDialog = null
        }
        try {
            dialog.show()
            val density = context.resources.displayMetrics.density
            dialog.window?.setLayout(
                minOf(CueRuntime.screenBounds(context).first - (48 * density).toInt(), (widthDp * density).toInt()),
                WindowManager.LayoutParams.WRAP_CONTENT
            )
            dialog.window?.setGravity(Gravity.CENTER)
        } catch (_: Exception) {
            tempDialog = null
            Toast.makeText(context, "无法显示窗口，请确认已授予悬浮窗权限", Toast.LENGTH_SHORT).show()
        }
    }

    private fun showNewNameDialog(context: Context) {
        val root = panelRoot(context)
        val density = context.resources.displayMetrics.density
        val dp = { v: Int -> (v * density + 0.5f).toInt() }
        val title = TextView(context).apply {
            text = "新建标定状态"
            textSize = 18f
            setTextColor(0xFF1B1B1F.toInt())
            setTypeface(typeface, Typeface.BOLD)
        }
        root.addView(title)
        val hintText = TextView(context).apply {
            text = "先设置名称；保存标定后才会创建这个状态。取消标定不会留下空白状态。"
            textSize = 13f
            setTextColor(0xFF5F6368.toInt())
            setPadding(0, dp(6), 0, dp(10))
        }
        root.addView(hintText)
        val input = EditText(context).apply {
            this.hint = "输入新的标定状态名称"
            inputType = InputType.TYPE_CLASS_TEXT
            setSingleLine(true)
            textSize = 16f
            setTextColor(0xFF1B1B1F.toInt())
            setHintTextColor(0xFF9AA0A6.toInt())
            setPadding(dp(12), dp(10), dp(12), dp(10))
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(8).toFloat()
                setColor(0xFFF1F3F4.toInt())
            }
        }
        root.addView(input)
        val error = TextView(context).apply {
            textSize = 13f
            setTextColor(0xFFD93025.toInt())
            setPadding(0, dp(8), 0, 0)
            visibility = View.GONE
        }
        root.addView(error)
        val row = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.END
            setPadding(0, dp(10), 0, 0)
        }
        val cancel = actionButton(context, "取消", false)
        val next = actionButton(context, "开始标定", true)
        row.addView(cancel)
        row.addView(next, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { marginStart = dp(10) })
        root.addView(row)
        val dialog = baseDialog(context, root)
        cancel.setOnClickListener { dialog.dismiss() }
        next.setOnClickListener {
            val name = input.text.toString().trim()
            val session = CueRuntime.requireSession()
            val err = when {
                name.isEmpty() -> "请输入标定状态名称"
                session.nameExists(name) -> "标定状态名称已存在"
                else -> null
            }
            if (err != null) {
                error.text = err
                error.visibility = View.VISIBLE
            } else {
                if (tempDialog === dialog) tempDialog = null
                dialog.dismiss()
                CueRuntime.startNewProfileCalibration(name)
            }
        }
        showDialogSafely(context, dialog)
        input.requestFocus()
    }

    private fun showRenameDialogFor(context: Context, profile: CalibrationProfile, onChanged: () -> Unit) {
        val root = panelRoot(context)
        val density = context.resources.displayMetrics.density
        val dp = { v: Int -> (v * density + 0.5f).toInt() }
        root.addView(TextView(context).apply {
            text = "重命名标定状态"
            textSize = 18f
            setTextColor(0xFF1B1B1F.toInt())
            setTypeface(typeface, Typeface.BOLD)
        })
        val input = EditText(context).apply {
            setText(profile.name)
            inputType = InputType.TYPE_CLASS_TEXT
            setSingleLine(true)
            textSize = 16f
            setTextColor(0xFF1B1B1F.toInt())
            setPadding(dp(12), dp(10), dp(12), dp(10))
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(8).toFloat()
                setColor(0xFFF1F3F4.toInt())
            }
        }
        root.addView(input, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(10) })
        val error = TextView(context).apply {
            textSize = 13f
            setTextColor(0xFFD93025.toInt())
            setPadding(0, dp(8), 0, 0)
            visibility = View.GONE
        }
        root.addView(error)
        val row = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.END
            setPadding(0, dp(10), 0, 0)
        }
        val cancel = actionButton(context, "取消", false)
        val ok = actionButton(context, "确定", true)
        row.addView(cancel)
        row.addView(ok, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { marginStart = dp(10) })
        root.addView(row)
        val dialog = baseDialog(context, root)
        cancel.setOnClickListener { dialog.dismiss() }
        ok.setOnClickListener {
            val result = CueRuntime.requireSession().renameProfile(profile.id, input.text.toString())
            if (result.success) {
                if (tempDialog === dialog) tempDialog = null
                dialog.dismiss()
                CueRuntime.showToast(context, result.message ?: "已重命名")
                onChanged()
            } else {
                error.text = result.message ?: "重命名失败"
                error.visibility = View.VISIBLE
            }
        }
        showDialogSafely(context, dialog)
        input.requestFocus()
        input.setSelection(input.text.length)
    }

    private fun showDeleteConfirm(context: Context, profile: CalibrationProfile, onChanged: () -> Unit) {
        val root = panelRoot(context)
        val density = context.resources.displayMetrics.density
        val dp = { v: Int -> (v * density + 0.5f).toInt() }
        root.addView(TextView(context).apply {
            text = "删除「${profile.name}」？"
            textSize = 18f
            setTextColor(0xFF1B1B1F.toInt())
            setTypeface(typeface, Typeface.BOLD)
        })
        root.addView(TextView(context).apply {
            text = "删除后无法恢复。若删除的是当前状态，会自动切换到其他状态；最后一个状态被删除时会创建默认配置。"
            textSize = 14f
            setTextColor(0xFF5F6368.toInt())
            setPadding(0, dp(8), 0, dp(10))
        })
        val row = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.END
        }
        val cancel = actionButton(context, "取消", false)
        val delete = actionButton(context, "确认删除", false).apply {
            (background as? GradientDrawable)?.setColor(0xFFB3261E.toInt())
        }
        row.addView(cancel)
        row.addView(delete, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { marginStart = dp(10) })
        root.addView(row)
        val dialog = baseDialog(context, root)
        cancel.setOnClickListener { dialog.dismiss() }
        delete.setOnClickListener {
            val result = CueRuntime.requireSession().deleteProfile(profile.id)
            if (result.success) {
                if (tempDialog === dialog) tempDialog = null
                dialog.dismiss()
                CueRuntime.showToast(context, result.message ?: "已删除")
                onChanged()
            } else {
                CueRuntime.showToast(context, result.message ?: "删除失败")
            }
        }
        showDialogSafely(context, dialog)
    }

    /** Closes the panel and any child confirmation/input dialog. */
    fun dismiss(context: Context) {
        tempDialog?.dismiss()
        tempDialog = null
        panel?.setOnCancelListener(null)
        panel?.dismiss()
        panel = null
    }
}
