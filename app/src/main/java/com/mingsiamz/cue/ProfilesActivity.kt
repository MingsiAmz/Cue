package com.mingsiamz.cue

import android.content.Intent
import android.os.Bundle
import android.text.TextUtils
import android.util.Log
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.TextView
import android.widget.Toast
import androidx.core.content.ContextCompat
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.widget.AppCompatButton
import androidx.appcompat.widget.AppCompatTextView
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.button.MaterialButton
import com.google.android.material.card.MaterialCardView
import com.mingsiamz.cue.config.CalibrationProfile
import com.mingsiamz.cue.config.CalibrationProfileRepository
import com.mingsiamz.cue.config.ConfigRepository
import java.text.SimpleDateFormat
import java.util.Locale

/**
 * Profiles Activity - Manage calibration profiles (list, create, edit, delete, activate).
 */
class ProfilesActivity : AppCompatActivity() {

    private lateinit var profileRepository: CalibrationProfileRepository
    private lateinit var configRepository: ConfigRepository
    private var adapter: ProfileAdapter? = null
    private val sdf = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault())

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_profiles)
        Log.d("ProfilesActivity", "onCreate")

        profileRepository = CalibrationProfileRepository(this)
        configRepository = ConfigRepository(this)

        setupUI()
        setupRecyclerView()
        loadProfiles()
    }

    private fun setupUI() {
        findViewById<MaterialButton>(R.id.btn_back).setOnClickListener { finish() }
        findViewById<MaterialButton>(R.id.btn_new_profile).setOnClickListener { showCreateProfileDialog() }
    }

    private fun setupRecyclerView() {
        val recyclerView = findViewById<RecyclerView>(R.id.recycler_profiles)
        recyclerView.layoutManager = LinearLayoutManager(this)
        adapter = ProfileAdapter()
        recyclerView.adapter = adapter
    }

    private fun loadProfiles() {
        val profiles = profileRepository.getProfiles()
        val activeId = profileRepository.getActiveProfileId()
        adapter?.submitList(profiles, activeId)
        updateEmptyState(profiles.isEmpty())
    }

    private fun updateEmptyState(isEmpty: Boolean) {
        findViewById<View>(R.id.empty_state).visibility = if (isEmpty) View.VISIBLE else View.GONE
        findViewById<RecyclerView>(R.id.recycler_profiles).visibility = if (isEmpty) View.GONE else View.VISIBLE
    }

    private fun showCreateProfileDialog() {
        val input = EditText(this).apply {
            hint = getString(R.string.profile_name_hint)
        }

        AlertDialog.Builder(this)
            .setTitle("新建标定配置")
            .setView(input)
            .setPositiveButton("创建") { _, _ ->
                val name = input.text.toString().trim()
                if (name.isNotEmpty()) {
                    createNewProfile(name)
                } else {
                    showToast("请输入配置名称")
                }
            }
            .setNegativeButton("取消", null)
            .show()
    }

    private fun createNewProfile(name: String) {
        // Check for duplicate
        val profiles = profileRepository.getProfiles()
        if (profiles.any { it.name == name }) {
            showToast(getString(R.string.profile_name_exists))
            return
        }

        // Create profile with current active config as base
        val activeProfile = profileRepository.getActiveProfile()
        val newProfile = if (activeProfile != null) {
            CalibrationProfile.createDefault(name).copyWithConfig(
                activeProfile.detectorConfig,
                activeProfile.clickTarget
            )
        } else {
            CalibrationProfile.createDefault(name)
        }

        profileRepository.addProfile(newProfile)
        profileRepository.setActiveProfileId(newProfile.id)
        loadProfiles()
        showToast("新配置已创建并激活")
    }

    private fun showProfileOptions(profile: CalibrationProfile) {
        val isActive = profile.id == profileRepository.getActiveProfileId()
        
        val options = mutableListOf<String>()
        if (!isActive) options.add("激活此配置")
        options.add("编辑标定")
        options.add("重命名")
        options.add("复制")
        options.add("删除")

        AlertDialog.Builder(this)
            .setTitle(profile.name)
            .setItems(options.toTypedArray()) { _, which ->
                val selectedOption = options[which]
                when (selectedOption) {
                    "激活此配置" -> activateProfile(profile)
                    "编辑标定" -> editProfileCalibration(profile)
                    "重命名" -> renameProfile(profile)
                    "复制" -> duplicateProfile(profile)
                    "删除" -> confirmDeleteProfile(profile)
                }
            }
            .show()
    }

    private fun activateProfile(profile: CalibrationProfile) {
        profileRepository.setActiveProfileId(profile.id)
        loadProfiles()
        showToast("已激活: ${profile.name}")
    }

    private fun editProfileCalibration(profile: CalibrationProfile) {
        val intent = Intent(this, CalibrationActivity::class.java).apply {
            putExtra("profile_id", profile.id)
            flags = Intent.FLAG_ACTIVITY_NEW_TASK
        }
        startActivity(intent)
    }

    private fun renameProfile(profile: CalibrationProfile) {
        val input = EditText(this).apply {
            setText(profile.name)
            selectAll()
            hint = getString(R.string.profile_name_hint)
        }

        AlertDialog.Builder(this)
            .setTitle("重命名配置")
            .setView(input)
            .setPositiveButton("确定") { _, _ ->
                val newName = input.text.toString().trim()
                if (newName.isNotEmpty()) {
                    // Check for duplicate
                    val profiles = profileRepository.getProfiles()
                    if (profiles.any { it.name == newName && it.id != profile.id }) {
                        showToast(getString(R.string.profile_name_exists))
                    } else {
                        val updatedProfile = profile.copyWithName(newName)
                        profileRepository.updateProfile(updatedProfile)
                        loadProfiles()
                        showToast("已重命名")
                    }
                } else {
                    showToast("请输入配置名称")
                }
            }
            .setNegativeButton("取消", null)
            .show()
    }

    private fun duplicateProfile(profile: CalibrationProfile) {
        val baseName = profile.name
        var newName = "${baseName} 副本"
        var counter = 2
        val profiles = profileRepository.getProfiles()
        while (profiles.any { it.name == newName }) {
            newName = "${baseName} 副本 $counter"
            counter++
        }

        val newProfile = CalibrationProfile.createDefault(newName).copyWithConfig(
            profile.detectorConfig,
            profile.clickTarget
        )
        profileRepository.addProfile(newProfile)
        loadProfiles()
        showToast("已复制为: $newName")
    }

    private fun confirmDeleteProfile(profile: CalibrationProfile) {
        AlertDialog.Builder(this)
            .setTitle("删除配置")
            .setMessage("确定要删除 \"${profile.name}\" 吗？此操作不可撤销。")
            .setPositiveButton("删除") { _, _ ->
                deleteProfile(profile)
            }
            .setNegativeButton("取消", null)
            .show()
    }

    private fun deleteProfile(profile: CalibrationProfile) {
        val wasActive = profile.id == profileRepository.getActiveProfileId()
        profileRepository.deleteProfile(profile.id)
        loadProfiles()
        if (wasActive) {
            showToast("已删除激活配置，已自动切换到其他配置")
        } else {
            showToast("已删除: ${profile.name}")
        }
    }

    private fun showToast(message: String) {
        Toast.makeText(this, message, Toast.LENGTH_SHORT).show()
    }

    // ==================== RecyclerView Adapter ====================

    inner class ProfileAdapter : RecyclerView.Adapter<ProfileViewHolder>() {
        private var profiles: List<CalibrationProfile> = emptyList()
        private var activeProfileId: String? = null

        fun submitList(newProfiles: List<CalibrationProfile>, activeId: String?) {
            profiles = newProfiles
            activeProfileId = activeId
            notifyDataSetChanged()
        }

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ProfileViewHolder {
            val view = LayoutInflater.from(parent.context)
                .inflate(R.layout.item_profile, parent, false)
            return ProfileViewHolder(view)
        }

        override fun onBindViewHolder(holder: ProfileViewHolder, position: Int) {
            val profile = profiles[position]
            val isActive = profile.id == activeProfileId
            holder.bind(profile, isActive)
        }

        override fun getItemCount(): Int = profiles.size
    }

    inner class ProfileViewHolder(itemView: View) : RecyclerView.ViewHolder(itemView) {
        private val tvName: TextView = itemView.findViewById(R.id.tv_profile_name)
        private val tvStatus: TextView = itemView.findViewById(R.id.tv_profile_status)
        private val tvDetails: TextView = itemView.findViewById(R.id.tv_profile_details)
        private val card: MaterialCardView = itemView.findViewById(R.id.card_profile)
        private val btnActivate: AppCompatButton = itemView.findViewById(R.id.btn_activate)
        private val btnEdit: AppCompatButton = itemView.findViewById(R.id.btn_edit)
        private val btnMore: AppCompatButton = itemView.findViewById(R.id.btn_more)

        fun bind(profile: CalibrationProfile, isActive: Boolean) {
            tvName.text = profile.name
            
            if (isActive) {
                tvStatus.text = getString(R.string.profile_active)
                tvStatus.setTextColor(ContextCompat.getColor(itemView.context, R.color.success))
                btnActivate.visibility = View.GONE
                card.setCardBackgroundColor(ContextCompat.getColor(itemView.context, R.color.success_light))
            } else {
                tvStatus.text = ""
                btnActivate.visibility = View.VISIBLE
                card.setCardBackgroundColor(ContextCompat.getColor(itemView.context, R.color.surface))
            }

            val config = profile.detectorConfig
            val hasRoi = config.hasValidRoi()
            val hasHsv = config.hsvRange.hMax > config.hsvRange.hMin
            val hasClick = profile.clickTarget.hasValidTarget()
            
            val details = mutableListOf<String>()
            if (hasRoi) details.add("ROI: ${config.roiLeft},${config.roiTop}-${config.roiRight},${config.roiBottom}")
            if (hasHsv) details.add("HSV: ${config.hsvRange.hMin.toInt()}-${config.hsvRange.hMax.toInt()}")
            if (hasClick) details.add("点击: ${profile.clickTarget.x.toInt()},${profile.clickTarget.y.toInt()}")
            details.add("创建: ${sdf.format(profile.createdAt)}")
            details.add("更新: ${sdf.format(profile.updatedAt)}")
            
            tvDetails.text = TextUtils.join(" · ", details)

            // Click listeners
            btnActivate.setOnClickListener { activateProfile(profile) }
            btnEdit.setOnClickListener { editProfileCalibration(profile) }
            btnMore.setOnClickListener { showProfileOptions(profile) }
            
            card.setOnClickListener { showProfileOptions(profile) }
        }
    }
}
