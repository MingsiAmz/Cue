package com.mingsiamz.cue

import android.graphics.Color
import android.os.Bundle
import android.util.Log
import android.view.View
import android.view.animation.AccelerateDecelerateInterpolator
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.widget.AppCompatButton
import androidx.appcompat.widget.AppCompatTextView
import com.google.android.material.button.MaterialButton
import com.mingsiamz.cue.config.DetectorConfig
import com.mingsiamz.cue.config.HSVRange
import com.mingsiamz.cue.session.CueSession
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.max

class TestGameActivity : AppCompatActivity() {

    private var session: CueSession? = null
    private var blocks: MutableList<View> = mutableListOf()
    private var indicator: View? = null
    private var currentBlockIndex = 0
    private var isAnimating = false
    private var animationJob: kotlinx.coroutines.Job? = null
    private var targetProgress = 0f
    private var blockCount = 3
    private var detectionCount = 0
    private var detectorConfig: DetectorConfig? = null
    private val sessionListener: (CueSession) -> Unit = { updated ->
        detectorConfig = updated.activeProfile?.detectorConfig ?: DetectorConfig.DEFAULT
        updateBlockColors()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Log.d("TestGameActivity", "onCreate called")
        setContentView(R.layout.activity_test_game)
        Log.d("TestGameActivity", "setContentView done")

        CueRuntime.init(applicationContext)
        session = CueRuntime.requireSession()
        detectorConfig = session?.activeProfile?.detectorConfig ?: DetectorConfig.DEFAULT
        session?.addListener(sessionListener)

        val btnBack = findViewById<MaterialButton>(R.id.btn_back)
        btnBack.setOnClickListener { finish() }

        val btnAddBlock = findViewById<MaterialButton>(R.id.btn_add_block)
        btnAddBlock.setOnClickListener { addBlock() }

        val btnRemoveBlock = findViewById<MaterialButton>(R.id.btn_remove_block)
        btnRemoveBlock.setOnClickListener { removeBlock() }

        val btnStartAnim = findViewById<MaterialButton>(R.id.btn_start_anim)
        btnStartAnim.setOnClickListener { startAnimation() }

        val btnStopAnim = findViewById<MaterialButton>(R.id.btn_stop_anim)
        btnStopAnim.setOnClickListener { stopAnimation() }

        val btnSimulateDetection = findViewById<MaterialButton>(R.id.btn_simulate_detection)
        btnSimulateDetection.setOnClickListener { simulateDetection() }

        val container = findViewById<LinearLayout>(R.id.blocks_container)
        container.setOnClickListener { v ->
            if (v is LinearLayout) {
                for (i in blocks.indices) {
                    if (blocks[i] == v) {
                        Log.d("TestGame", "Block $i clicked")
                        break
                    }
                }
            }
        }

        setupInitialBlocks()
        updateDetectionCounter()
    }

    private fun setupInitialBlocks() {
        val container = findViewById<LinearLayout>(R.id.blocks_container)
        container.removeAllViews()
        blocks.clear()

        val config = detectorConfig ?: DetectorConfig(
            hsvRange = HSVRange(),
            cooldownMs = 1000
        )

        for (i in 0 until blockCount) {
            val block = createBlock(i, config.hsvRange)
            container.addView(block)
            blocks.add(block)
        }
    }

    private fun createBlock(index: Int, hsvRange: HSVRange): View {
        val block = View(this).apply {
            val params = LinearLayout.LayoutParams(
                120, 120
            ).apply {
                setMargins(16, 16, 16, 16)
            }
            layoutParams = params
            setBackgroundResource(R.drawable.block_bg)
            setTag(index)
            setOnClickListener { onBlockClicked(index) }
            updateBlockColor(this, index, hsvRange)
        }
        return block
    }

    private fun updateBlockColor(block: View, index: Int, hsvRange: HSVRange) {
        val hue = (hsvRange.hMin + (hsvRange.hMax - hsvRange.hMin) * index / max(1, blockCount - 1)).toInt()
        val color = android.graphics.Color.HSVToColor(floatArrayOf(hue.toFloat(), 0.7f, 0.9f))
        block.setBackgroundColor(color)
    }

    private fun updateBlockColors() {
        val config = detectorConfig ?: return
        for (i in blocks.indices) {
            updateBlockColor(blocks[i], i, config.hsvRange)
        }
    }

    private fun onBlockClicked(index: Int) {
        Log.d("TestGame", "Block $index clicked manually")
    }

    private fun addBlock() {
        if (blockCount >= 10) return
        blockCount++
        val config = detectorConfig ?: DetectorConfig(
            hsvRange = HSVRange(),
            cooldownMs = 1000
        )
        val container = findViewById<LinearLayout>(R.id.blocks_container)
        val block = createBlock(blockCount - 1, config.hsvRange)
        container.addView(block)
        blocks.add(block)
    }

    private fun removeBlock() {
        if (blockCount <= 1) return
        val container = findViewById<LinearLayout>(R.id.blocks_container)
        val lastBlock = blocks.removeAt(blocks.size - 1)
        container.removeView(lastBlock)
        blockCount--
    }

    private fun startAnimation() {
        if (isAnimating) return
        isAnimating = true
        currentBlockIndex = 0

        val indicatorContainer = findViewById<FrameLayout>(R.id.indicator_container)
        indicatorContainer.removeAllViews()

        indicator = View(this).apply {
            layoutParams = FrameLayout.LayoutParams(40, 40).apply {
                gravity = android.view.Gravity.CENTER
            }
            setBackgroundResource(R.drawable.indicator_bg)
        }
        indicatorContainer.addView(indicator!!)

        animationJob = CoroutineScope(Dispatchers.Main).launch {
            while (isAnimating) {
                val container = findViewById<LinearLayout>(R.id.blocks_container)
                if (container.childCount > 0) {
                    val targetBlock = container.getChildAt(currentBlockIndex % container.childCount)
                    val targetX = targetBlock.x + targetBlock.width / 2f
                    val targetY = targetBlock.y + targetBlock.height / 2f

                    indicator!!.animate()
                        .x(targetX - indicator!!.width / 2f)
                        .y(targetY - indicator!!.height / 2f)
                        .setDuration(800)
                        .setInterpolator(AccelerateDecelerateInterpolator())
                        .start()

                    currentBlockIndex++
                }
                delay(1000)
            }
        }
    }

    private fun stopAnimation() {
        isAnimating = false
        animationJob?.cancel()
        animationJob = null
        indicator?.animate()?.cancel()
        indicator = null
        val indicatorContainer = findViewById<FrameLayout>(R.id.indicator_container)
        indicatorContainer.removeAllViews()
    }

    private fun simulateDetection() {
        detectionCount++
        updateDetectionCounter()

        val tvStatus = findViewById<TextView>(R.id.tv_tap_status)
        tvStatus.text = "模拟检测触发! 总计: $detectionCount"

        val container = findViewById<LinearLayout>(R.id.blocks_container)
        if (container.childCount > 0) {
            val randomIndex = (Math.random() * container.childCount).toInt()
            val block = container.getChildAt(randomIndex)
            block.animate()
                .scaleX(1.3f)
                .scaleY(1.3f)
                .setDuration(100)
                .withEndAction {
                    block.animate().scaleX(1f).scaleY(1f).setDuration(100).start()
                }
                .start()
        }
    }

    private fun updateDetectionCounter() {
        val tvCounter = findViewById<TextView>(R.id.tv_detection_counter)
        tvCounter.text = "检测次数: $detectionCount"
    }

    override fun onDestroy() {
        super.onDestroy()
        stopAnimation()
        session?.removeListener(sessionListener)
    }
}
