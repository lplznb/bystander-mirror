package top.lplblog.bystander

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Color
import android.hardware.camera2.CameraMetadata
import android.hardware.camera2.CaptureRequest
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.util.Log
import android.util.Size
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.camera2.interop.Camera2Interop
import androidx.camera.core.Camera
import androidx.camera.core.CameraControl
import androidx.camera.core.CameraInfo
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.core.UseCaseGroup
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import kotlin.math.abs

/**
 * 路人镜 · 一面不翻转、不修饰、不缩放的镜子。
 *
 * 三条不许破的线（详见仓库 AGENTS.md / spec.md）：
 *  1. 预览默认非镜像（scaleX = -1f 抵消 CameraX 对前摄的默认镜像）
 *  2. 照片禁止任何手势缩放（全屏查看那张 ImageView 不挂任何触摸逻辑）
 *  3. 照片只在本次会话内，退出即删
 */
class MainActivity : ComponentActivity() {

    private companion object {
        const val TAG = "Bystander"
        const val MAX_SHOTS = 5
        const val PREF = "bystander"
        const val KEY_CROP = "crop"
        const val KEY_HINT = "hint"
        const val KEY_TIMER = "timer"
        const val SHOT_PREFIX = "shot_"
    }

    private lateinit var previewView: PreviewView
    private lateinit var shutter: View
    private lateinit var modeLabel: TextView
    private lateinit var hintLabel: TextView
    private lateinit var strip: LinearLayout
    private lateinit var stripScroll: HorizontalScrollView
    private lateinit var timerBtn: TextView
    private lateinit var viewerIndex: TextView
    private lateinit var permPanel: View
    private lateinit var permBody: TextView
    private lateinit var permBtn: TextView
    private lateinit var settingsScrim: View
    private lateinit var settingsCard: View
    private lateinit var cropRow: LinearLayout
    private lateinit var cropInline: LinearLayout
    private lateinit var hintToggle: TextView
    private lateinit var aboutScrim: View
    private lateinit var aboutScroll: View
    private lateinit var viewer: View
    private lateinit var fullImage: ImageView
    private lateinit var countdownLabel: TextView

    private val io: ExecutorService = Executors.newSingleThreadExecutor()

    private var camera: Camera? = null
    private var control: CameraControl? = null
    private var info: CameraInfo? = null

    /** 快门按下后由 analyzer 在下一帧消费，零常驻开销 */
    @Volatile
    private var captureRequested = false

    /** false = 他人视角（默认）；true = 镜像（用户熟悉的那一侧） */
    private var mirrorMode = false
    private var cropRatio = 1.0f
    private var showDistanceHint = true
    /** 理念面板弹出时刻，用于挡住同一手势的穿透关闭 */
    private var aboutShownAt = 0L
    /** 0 = 关；5 / 10 = 按快门后倒计时秒数 */
    private var timerSeconds = 0
    /** 全屏查看时正在看第几张 */
    private var viewingIndex = 0

    /** 长按临时镜像（peek）期间为 true，不改 mirrorMode 的持久状态 */
    private var peekActive = false
    private val peekHandler = Handler(Looper.getMainLooper())
    private var peekRunnable: Runnable? = null

    /** 延时拍摄倒计时 */
    private var countdownLeft = 0
    private var countdownJob: Runnable? = null
    private val countdownHandler = Handler(Looper.getMainLooper())

    private val shots = ArrayList<Shot>()

    private class Shot(val file: File, val bitmap: Bitmap)

    private val permLauncher =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            if (granted) {
                permPanel.visibility = View.GONE
                startCamera()
            } else {
                showPermissionFallback()
            }
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

        setContentView(R.layout.activity_main)
        bindViews()
        loadPrefs()
        refreshCropOptions()
        applyHintToggleText()
        applyTimerLabel()
        purgeStaleShots()
        applyMirror()
        wireUi()

        if (hasCameraPermission()) {
            startCamera()
        } else {
            permLauncher.launch(Manifest.permission.CAMERA)
        }
    }

    private fun bindViews() {
        previewView = findViewById(R.id.preview)
        previewView.scaleType = PreviewView.ScaleType.FIT_CENTER
        // 必须用 COMPATIBLE(TextureView)：PERFORMANCE(SurfaceView) 下对 View 施加的
        // scaleX 会被 SurfaceControl 吞掉，实测翻转不生效（2026-12-09 模拟器像素对比证实）。
        previewView.implementationMode = PreviewView.ImplementationMode.COMPATIBLE
        shutter = findViewById(R.id.shutter)
        modeLabel = findViewById(R.id.modeLabel)
        hintLabel = findViewById(R.id.hintLabel)
        strip = findViewById(R.id.strip)
        stripScroll = findViewById(R.id.stripScroll)
        timerBtn = findViewById(R.id.timerBtn)
        viewerIndex = findViewById(R.id.viewerIndex)
        permPanel = findViewById(R.id.permPanel)
        permBody = findViewById(R.id.permBody)
        permBtn = findViewById(R.id.permBtn)
        settingsScrim = findViewById(R.id.settingsScrim)
        settingsCard = findViewById(R.id.settingsCard)
        cropRow = findViewById(R.id.cropRow)
        cropInline = findViewById(R.id.cropInline)
        hintToggle = findViewById(R.id.hintToggle)
        aboutScrim = findViewById(R.id.aboutScrim)
        aboutScroll = findViewById(R.id.aboutScroll)
        viewer = findViewById(R.id.viewer)
        fullImage = findViewById(R.id.fullImage)
        countdownLabel = findViewById(R.id.countdownLabel)
    }

    private fun wireUi() {
        shutter.setOnClickListener {
            if (timerSeconds > 0) startCountdown(timerSeconds) else requestCapture()
        }
        // 长按快门 = 立刻按当前定时值（没设定时就 5 秒）倒计时，再长按取消
        shutter.setOnLongClickListener {
            if (countdownLeft > 0) cancelCountdown()
            else startCountdown(if (timerSeconds > 0) timerSeconds else 5)
            true
        }

        timerBtn.setOnClickListener { cycleTimer() }

        modeLabel.setOnClickListener {
            mirrorMode = !mirrorMode
            applyMirror()
        }

        wirePeekToMirror()
        wireViewerGestures()

        findViewById<View>(R.id.settingsBtn).setOnClickListener {
            settingsScrim.visibility = View.VISIBLE
        }

        // 点遮罩关面板；面板本体吞掉点击，防止穿透
        settingsScrim.setOnClickListener { settingsScrim.visibility = View.GONE }
        settingsCard.setOnClickListener { /* swallow */ }

        findViewById<View>(R.id.closeBtn).setOnClickListener {
            settingsScrim.visibility = View.GONE
        }

        hintToggle.setOnClickListener {
            showDistanceHint = !showDistanceHint
            savePrefs()
            applyHintToggleText()
        }

        findViewById<View>(R.id.aboutBtn).setOnClickListener { showAbout() }

        aboutScrim.setOnClickListener {
            if (SystemClock.elapsedRealtime() - aboutShownAt > 400) {
                aboutScrim.visibility = View.GONE
            }
        }
        findViewById<View>(R.id.aboutCard).setOnClickListener { /* swallow */ }
        findViewById<View>(R.id.aboutClose).setOnClickListener {
            aboutScrim.visibility = View.GONE
        }

        // viewer 的"单击关闭 / 左右滑切换"由 wireViewerGestures 统一接管
        findViewById<View>(R.id.viewerClose).setOnClickListener { viewer.visibility = View.GONE }

        permBtn.setOnClickListener {
            if (hasCameraPermission()) {
                permPanel.visibility = View.GONE
                startCamera()
            } else {
                openAppSettings()
            }
        }
    }

    // ---------------------------------------------------------------- 相机

    private fun startCamera() {
        val future = ProcessCameraProvider.getInstance(this)
        future.addListener({
            try {
                bindUseCases(future.get())
            } catch (t: Throwable) {
                Log.e(TAG, "相机初始化失败", t)
                showCameraFailure(t)
            }
        }, ContextCompat.getMainExecutor(this))
    }

    private fun bindUseCases(provider: ProcessCameraProvider) {
        provider.unbindAll()

        val previewUseCase = Preview.Builder().build().also {
            it.setSurfaceProvider(previewView.surfaceProvider)
        }

        val analysisBuilder = ImageAnalysis.Builder()
            .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
            .setOutputImageFormat(ImageAnalysis.OUTPUT_IMAGE_FORMAT_YUV_420_888)

        runCatching {
            analysisBuilder.setResolutionSelector(
                ResolutionSelector.Builder()
                    .setResolutionStrategy(
                        ResolutionStrategy(
                            Size(1440, 1080),
                            ResolutionStrategy.FALLBACK_RULE_CLOSEST_HIGHER_THEN_LOWER
                        )
                    )
                    .build()
            )
        }.onFailure { Log.w(TAG, "分辨率策略未生效", it) }

        // 关掉相机管线里应用层能关的后期处理。逐条独立 try：
        // 某个参数被 HAL 拒（很常见）不该连累后面几条。
        // ISP 层（华为/荣耀的肤色与人脸增强）在 Camera2 之下，应用层关不掉——已在「关于」写明。
        val ext = Camera2Interop.Extender(analysisBuilder)
        runCatching {
            ext.setCaptureRequestOption(
                CaptureRequest.NOISE_REDUCTION_MODE,
                CameraMetadata.NOISE_REDUCTION_MODE_OFF
            )
        }.onFailure { Log.w(TAG, "关降噪被拒", it) }
        runCatching {
            ext.setCaptureRequestOption(
                CaptureRequest.EDGE_MODE,
                CameraMetadata.EDGE_MODE_OFF
            )
        }.onFailure { Log.w(TAG, "关锐化被拒", it) }
        runCatching {
            ext.setCaptureRequestOption(
                CaptureRequest.CONTROL_VIDEO_STABILIZATION_MODE,
                CameraMetadata.CONTROL_VIDEO_STABILIZATION_MODE_OFF
            )
        }.onFailure { Log.w(TAG, "关电子防抖被拒", it) }
        runCatching {
            ext.setCaptureRequestOption(
                CaptureRequest.CONTROL_EFFECT_MODE,
                CameraMetadata.CONTROL_EFFECT_MODE_OFF
            )
        }.onFailure { Log.w(TAG, "关色彩效果被拒", it) }
        runCatching {
            ext.setCaptureRequestOption(
                CaptureRequest.LENS_OPTICAL_STABILIZATION_MODE,
                CameraMetadata.LENS_OPTICAL_STABILIZATION_MODE_OFF
            )
        }.onFailure { Log.w(TAG, "关光学防抖被拒", it) }

        val analysis = analysisBuilder.build()
        analysis.setAnalyzer(io) { image -> handleFrame(image) }

        val groupBuilder = UseCaseGroup.Builder()
            .addUseCase(previewUseCase)
            .addUseCase(analysis)

        // 绑定 viewPort → 预览与成像共用同一裁剪窗口，保证「所见即所拍」
        previewView.viewPort?.let { groupBuilder.setViewPort(it) }

        try {
            camera = provider.bindToLifecycle(
                this,
                CameraSelector.DEFAULT_FRONT_CAMERA,
                groupBuilder.build()
            )
        } catch (t: Throwable) {
            Log.e(TAG, "前置相机绑定失败", t)
            showCameraFailure(t)
            return
        }

        control = camera?.cameraControl
        info = camera?.cameraInfo

        applyMirror()
        applyCrop()
        maybeShowHint()
    }

    private fun requestCapture() {
        // 给一点点触觉/视觉反馈，但不做快门声、不做闪白——镜子不该有仪式感
        shutter.animate().scaleX(0.86f).scaleY(0.86f).setDuration(70).withEndAction {
            shutter.animate().scaleX(1f).scaleY(1f).setDuration(120).start()
        }.start()
        captureRequested = true
    }

    // ---------------------------------------------------------------- 延时拍摄

    private fun startCountdown(seconds: Int) {
        countdownLeft = seconds
        countdownLabel.visibility = View.VISIBLE
        tickCountdown()
    }

    private fun tickCountdown() {
        if (countdownLeft <= 0) {
            countdownLabel.visibility = View.GONE
            requestCapture()
            return
        }
        countdownLabel.text = countdownLeft.toString()
        countdownLabel.alpha = 1f
        countdownLabel.animate().alpha(0.55f).setDuration(140).start()
        countdownLeft--
        val job = Runnable { tickCountdown() }
        countdownJob = job
        countdownHandler.postDelayed(job, 1000)
    }

    private fun cancelCountdown() {
        countdownJob?.let { countdownHandler.removeCallbacks(it) }
        countdownJob = null
        countdownLeft = 0
        countdownLabel.visibility = View.GONE
    }

    private fun handleFrame(image: ImageProxy) {
        if (!captureRequested) {
            image.close()
            return
        }
        captureRequested = false

        val mirror = mirrorMode
        var bmp: Bitmap? = null
        var file: File? = null
        try {
            bmp = ImageIo.toBitmap(image, mirror)
            file = File(cacheDir, "$SHOT_PREFIX${SystemClock.elapsedRealtime()}.jpg")
            FileOutputStream(file).use { out ->
                bmp.compress(Bitmap.CompressFormat.JPEG, 96, out)
            }
            // 内存里只留显示用的缩略图尺寸，避免 5 张 1080p 撑爆内存
            val thumb = scaleDown(bmp, 720)
            if (thumb !== bmp) bmp.recycle()
            bmp = thumb
        } catch (t: Throwable) {
            Log.e(TAG, "取帧失败", t)
            file?.delete()
        } finally {
            image.close()
        }

        val f = file ?: return
        val b = bmp ?: return
        runOnUiThread { addShot(Shot(f, b)) }
    }

    private fun addShot(shot: Shot) {
        shots.add(shot)
        while (shots.size > MAX_SHOTS) {
            val oldest = shots.removeAt(0)
            oldest.file.delete()
            if (!oldest.bitmap.isRecycled) oldest.bitmap.recycle()
        }
        rebuildStrip()
    }

    private fun rebuildStrip() {
        strip.removeAllViews()
        val w = dp(38)
        val h = dp(51)
        shots.forEachIndexed { index, s ->
            val iv = ImageView(this)
            val lp = LinearLayout.LayoutParams(w, h)
            lp.marginEnd = dp(4)
            iv.layoutParams = lp
            iv.scaleType = ImageView.ScaleType.CENTER_CROP
            iv.setImageBitmap(s.bitmap)
            iv.background = ContextCompat.getDrawable(this, R.drawable.thumb_frame)
            iv.clipToOutline = true
            iv.setOnClickListener { openViewer(index) }
            strip.addView(iv)
        }
        // 新拍的一张在最右，自动滚到可见处
        stripScroll.post { stripScroll.fullScroll(View.FOCUS_RIGHT) }
    }

    // ---------------------------------------------------------------- 全屏查看

    /**
     * 全屏查看的手势：单击退出，左右滑切换。
     *
     * 不用 GestureDetector.onFling —— 实测 `input swipe` 这种"少 MOVE、固定时长"的事件流
     * 走不进 onFling，反而落进 onSingleTapConfirmed 把界面关了。这里直接按位移量 + 时长判，
     * 只认横向、且横向明显大于纵向，因此不可能误判成缩放。
     */
    private fun wireViewerGestures() {
        var downX = 0f
        var downY = 0f
        var downAt = 0L

        viewer.setOnTouchListener { _, e ->
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downX = e.x
                    downY = e.y
                    downAt = SystemClock.elapsedRealtime()
                }
                MotionEvent.ACTION_UP -> {
                    val dx = e.x - downX
                    val dy = e.y - downY
                    val dt = SystemClock.elapsedRealtime() - downAt
                    if (abs(dx) > dp(40) && abs(dx) > abs(dy) * 1.4f && dt < 700) {
                        stepViewer(if (dx > 0) -1 else 1)
                    } else if (abs(dx) < dp(14) && abs(dy) < dp(14) && dt < 400) {
                        viewer.visibility = View.GONE
                    }
                }
            }
            true
        }
    }

    private fun openViewer(index: Int) {
        if (shots.isEmpty()) return
        viewingIndex = index.coerceIn(0, shots.size - 1)
        viewer.visibility = View.VISIBLE
        renderViewer()
    }

    private fun stepViewer(delta: Int) {
        if (shots.size <= 1) return
        viewingIndex = (viewingIndex + delta + shots.size) % shots.size
        renderViewer()
    }

    private fun renderViewer() {
        val shot = shots.getOrNull(viewingIndex) ?: return
        fullImage.setImageBitmap(shot.bitmap)
        viewerIndex.text = "${viewingIndex + 1} / ${shots.size}"
    }

    // ---------------------------------------------------------------- 定时

    private fun cycleTimer() {
        timerSeconds = when (timerSeconds) {
            0 -> 5
            5 -> 10
            else -> 0
        }
        savePrefs()
        applyTimerLabel()
    }

    private fun applyTimerLabel() {
        timerBtn.text = when (timerSeconds) {
            5 -> getString(R.string.timer_5)
            10 -> getString(R.string.timer_10)
            else -> getString(R.string.timer_off)
        }
        timerBtn.alpha = if (timerSeconds == 0) 0.4f else 1f
    }

    // ---------------------------------------------------------------- 状态应用

    private fun applyMirror() {
        // CameraX 对前摄默认镜像；scaleX=-1 抵消它 → 他人视角（非镜像）
        applyMirrorVisual(if (peekActive) true else mirrorMode)
        modeLabel.text = getString(if (mirrorMode) R.string.mode_mirror else R.string.mode_others)
    }

    private fun applyMirrorVisual(mirror: Boolean) {
        previewView.scaleX = if (mirror) 1f else -1f
    }

    /**
     * 长按画面 → 临时切回镜像，松手回到他人视角。
     *
     * 解决的是「移反」：在非镜像画面里想让脸往左挪时，身体会本能地照镜像方向动，结果挪反。
     * 正确解法不是让他重建十几年的直觉，而是给一个熟悉的临时视角去摆位置：
     * 用镜像的手感对齐，用非镜像的眼睛验收。
     */
    private fun wirePeekToMirror() {
        previewView.setOnTouchListener { v, e ->
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    val r = Runnable {
                        if (!mirrorMode) {
                            peekActive = true
                            applyMirrorVisual(true)
                            v.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                        }
                    }
                    peekRunnable = r
                    peekHandler.postDelayed(r, 320)
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    peekRunnable?.let { peekHandler.removeCallbacks(it) }
                    peekRunnable = null
                    if (peekActive) {
                        peekActive = false
                        applyMirrorVisual(mirrorMode)
                    }
                }
            }
            true
        }
    }

    private fun applyCrop() {
        val ctl = control ?: return
        val state = info?.zoomState?.value ?: return
        val target = cropRatio.coerceIn(state.minZoomRatio, state.maxZoomRatio)
        runCatching { ctl.setZoomRatio(target) }
            .onFailure { Log.w(TAG, "setZoomRatio 被拒绝", it) }
    }

    private fun maybeShowHint() {
        if (!showDistanceHint) return
        hintLabel.animate()
            .alpha(1f)
            .setStartDelay(500)
            .setDuration(520)
            .withEndAction {
                hintLabel.animate()
                    .alpha(0f)
                    .setStartDelay(6500)
                    .setDuration(900)
                    .start()
            }
            .start()
    }

    private fun applyHintToggleText() {
        hintToggle.text = getString(
            if (showDistanceHint) R.string.settings_hint_on else R.string.settings_hint_off
        )
    }

    // ---------------------------------------------------------------- 设置面板

    private fun buildCropOptions(
        container: LinearLayout,
        textSize: Float,
        padH: Int,
        gap: Int,
        plain: Boolean
    ) {
        container.removeAllViews()
        val options = listOf(
            1.0f to R.string.crop_1_0,
            1.3f to R.string.crop_1_3,
            1.6f to R.string.crop_1_6
        )
        options.forEach { (ratio, labelRes) ->
            val selected = abs(cropRatio - ratio) < 0.01f
            val tv = TextView(this)
            tv.text = getString(labelRes)
            tv.textSize = textSize
            tv.gravity = Gravity.CENTER
            val lp = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                dp(48)
            )
            lp.marginEnd = dp(gap)
            tv.layoutParams = lp
            if (plain) {
                // 主界面：纯文字，无框。选中亮白，未选 35% 白
                tv.setPadding(dp(padH), 0, dp(padH), 0)
                tv.setTextColor(if (selected) Color.WHITE else 0x59FFFFFF)
            } else {
                tv.setPadding(dp(padH), 0, dp(padH), 0)
                tv.background = ContextCompat.getDrawable(this, R.drawable.ghost_button)
                tv.setTextColor(if (selected) Color.WHITE else 0x99FFFFFF.toInt())
                tv.alpha = if (selected) 1f else 0.55f
            }
            tv.setOnClickListener {
                cropRatio = ratio
                savePrefs()
                refreshCropOptions()
                applyCrop()
            }
            container.addView(tv)
        }
    }

    /** 主界面那一组和设置面板那一组是同一个状态的两个视图，改一处必须同时刷 */
    private fun refreshCropOptions() {
        buildCropOptions(cropRow, 12.5f, 16, 8, plain = false)
        buildCropOptions(cropInline, 13f, 13, 2, plain = true)
    }

    /** 自定义理念面板：不用系统 AlertDialog（不可控、与暗色视觉冲突） */
    private fun showAbout() {
        val maxH = (resources.displayMetrics.heightPixels * 0.62f).toInt()
        aboutScroll.layoutParams = aboutScroll.layoutParams.apply { height = maxH }
        settingsScrim.visibility = View.GONE
        aboutScrim.visibility = View.VISIBLE
        // 防"同一个手势把刚弹出来的面板又点掉"：0.4 秒内不吃背景点击
        aboutShownAt = SystemClock.elapsedRealtime()
    }

    // ---------------------------------------------------------------- 权限

    private fun hasCameraPermission(): Boolean =
        ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) ==
            PackageManager.PERMISSION_GRANTED

    private fun showPermissionFallback() {
        permPanel.visibility = View.VISIBLE
        permBody.setText(R.string.perm_denied)
        permBtn.setText(android.R.string.ok)
    }

    private fun openAppSettings() {
        runCatching {
            startActivity(
                Intent(
                    Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                    Uri.parse("package:$packageName")
                )
            )
        }
    }

    private fun showCameraFailure(t: Throwable) {
        permPanel.visibility = View.VISIBLE
        permBody.text = "相机起不来：${t.javaClass.simpleName}\n${t.message ?: ""}"
        permBtn.setText(android.R.string.ok)
    }

    // ---------------------------------------------------------------- 生命周期

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) goImmersive()
    }

    private fun goImmersive() {
        WindowCompat.setDecorFitsSystemWindows(window, false)
        val c = WindowInsetsControllerCompat(window, window.decorView)
        c.hide(WindowInsetsCompat.Type.systemBars())
        c.systemBarsBehavior =
            WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
    }

    override fun onDestroy() {
        super.onDestroy()
        cancelCountdown()
        shots.forEach {
            it.file.delete()
            if (!it.bitmap.isRecycled) it.bitmap.recycle()
        }
        shots.clear()
        io.shutdown()
    }

    // ---------------------------------------------------------------- 工具

    private fun loadPrefs() {
        val p = getSharedPreferences(PREF, MODE_PRIVATE)
        cropRatio = p.getFloat(KEY_CROP, 1.0f)
        showDistanceHint = p.getBoolean(KEY_HINT, true)
        timerSeconds = p.getInt(KEY_TIMER, 0)
    }

    private fun savePrefs() {
        getSharedPreferences(PREF, MODE_PRIVATE).edit()
            .putFloat(KEY_CROP, cropRatio)
            .putBoolean(KEY_HINT, showDistanceHint)
            .putInt(KEY_TIMER, timerSeconds)
            .apply()
    }

    /** 上次异常退出可能留下临时照片，进 App 先清干净 */
    private fun purgeStaleShots() {
        runCatching {
            cacheDir.listFiles()?.forEach { f ->
                if (f.name.startsWith(SHOT_PREFIX)) f.delete()
            }
        }
    }

    private fun scaleDown(src: Bitmap, maxSide: Int): Bitmap {
        val longest = maxOf(src.width, src.height)
        if (longest <= maxSide) return src
        val scale = maxSide.toFloat() / longest
        return Bitmap.createScaledBitmap(
            src,
            (src.width * scale).toInt().coerceAtLeast(1),
            (src.height * scale).toInt().coerceAtLeast(1),
            true
        )
    }

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()
}
