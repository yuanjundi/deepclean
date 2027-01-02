package com.deepclean.app.ui.widget

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.Shader
import android.graphics.SweepGradient
import android.util.AttributeSet
import android.view.View
import android.view.animation.LinearInterpolator
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

/**
 * 清理过程动画：
 *  - 呼吸光晕 + 扩散波纹（由内向外清扫）
 *  - 双层渐变「彗星」光环反向旋转
 *  - 外圈刻度缓慢转动
 *  - 中央品牌渐变核心 + 旋转的四角星（清理闪光）
 *  - 环绕轨道粒子
 *
 * 动画周期 3s，所有运动在周期内走整数圈/整数脉冲，循环时首尾无缝。
 * 仅在可见且附着在窗口时运行，页面不可见/销毁立即停止，避免耗电。
 */
class CleanAnimView @JvmOverloads constructor(
    context: Context, attrs: AttributeSet? = null, defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    private val dp = resources.displayMetrics.density

    private val brand = Color.parseColor("#10B592")
    private val brandDark = Color.parseColor("#0A8F80")
    private val brand2 = Color.parseColor("#0EA5C2")
    private val brandLight = Color.parseColor("#8CF7DE")

    private val trackColor = Color.parseColor("#1A10B592")
    private val edgeColor = Color.parseColor("#1410B592")

    private val trackPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
    }
    private val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    private val corePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    private val coreHaloPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = Color.argb(30, 0x10, 0xB5, 0x92)
    }
    private val cometPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeWidth = 5.2f * dp
    }
    private val cometSubPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeWidth = 2.6f * dp
        alpha = 210
    }
    private val headPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = Color.WHITE
    }
    private val headGlowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = Color.argb(90, 0xBF, 0xFF, 0xEE)
    }
    private val tickPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        color = brand
    }
    private val wavePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeWidth = 1.8f * dp
        color = brand
    }
    private val sparklePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = Color.WHITE
    }
    private val particlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }

    private val shaderMatrix = Matrix()
    private val sparklePath = Path()
    private val sparkleSmallPath = Path()

    private var mainSweep: SweepGradient? = null
    private var subSweep: SweepGradient? = null
    private val mainStops = floatArrayOf(0f, 0.44f, 0.72f, 0.93f, 1f)
    private val mainColors = intArrayOf(
        0x0010B592, 0x0010B592, 0x4D0EA5C2, 0xFF10B592.toInt(), 0xFF9AFCE4.toInt()
    )
    private val subStops = floatArrayOf(0f, 0.58f, 0.86f, 1f)
    private val subColors = intArrayOf(0x000EA5C2, 0x000EA5C2, 0x660EA5C2, 0xFF0EA5C2.toInt())

    /** 轨道粒子：半径系数、角速度（圈/周期）、大小(dp)、相位(0..1)、颜色 */
    private val particles = arrayOf(
        floatArrayOf(0.70f, 1f, 2.2f, 0.05f, 0f),
        floatArrayOf(0.94f, -1f, 1.6f, 0.42f, 1f),
        floatArrayOf(0.55f, 2f, 1.4f, 0.70f, 1f),
        floatArrayOf(0.99f, 1f, 1.3f, 0.83f, 0f),
        floatArrayOf(0.48f, -2f, 1.8f, 0.26f, 0f),
        floatArrayOf(0.78f, -1f, 1.2f, 0.61f, 1f)
    )

    private var phase = 0f
    private var animator: ValueAnimator? = null
    private var cx = 0f
    private var cy = 0f
    private var radius = 0f

    init {
        setWillNotDraw(false)
    }

    private fun start() {
        if (animator?.isRunning == true) return
        animator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 3000L
            interpolator = LinearInterpolator()
            repeatCount = ValueAnimator.INFINITE
            repeatMode = ValueAnimator.RESTART
            addUpdateListener {
                phase = it.animatedValue as Float
                invalidate()
            }
            start()
        }
    }

    private fun stop() {
        animator?.cancel()
        animator = null
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        if (visibility == VISIBLE) start()
    }

    override fun onDetachedFromWindow() {
        stop()
        super.onDetachedFromWindow()
    }

    override fun onVisibilityChanged(changedView: View, visibility: Int) {
        super.onVisibilityChanged(changedView, visibility)
        if (visibility == VISIBLE && isAttachedToWindow) start() else stop()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        cx = w / 2f
        cy = h / 2f
        radius = min(w, h) / 2f - 5f * dp
        if (radius <= 1f) return

        // 外圈：渐变底环
        trackPaint.shader = null
        trackPaint.strokeWidth = 1.2f * dp
        trackPaint.color = edgeColor

        // 柔光
        glowPaint.shader = RadialGradient(
            cx, cy, radius * 0.98f,
            intArrayOf(
                Color.argb(56, 0x10, 0xB5, 0x92),
                Color.argb(30, 0x0E, 0xA5, 0xC2),
                Color.argb(0, 0x0E, 0xA5, 0xC2)
            ),
            floatArrayOf(0.15f, 0.62f, 1f),
            Shader.TileMode.CLAMP
        )

        // 中央渐变球
        corePaint.shader = RadialGradient(
            cx - radius * 0.10f, cy - radius * 0.12f, radius * 0.56f,
            intArrayOf(Color.parseColor("#46DDB6"), brand, brandDark),
            floatArrayOf(0f, 0.55f, 1f),
            Shader.TileMode.CLAMP
        )

        mainSweep = SweepGradient(cx, cy, mainColors, mainStops)
        subSweep = SweepGradient(cx, cy, subColors, subStops)
    }

    /** 生成 n 角星（n=4 → 四角闪光） */
    private fun buildStar(path: Path, x: Float, y: Float, outer: Float, inner: Float, rotationDeg: Float) {
        path.reset()
        val points = 8
        for (i in 0 until points) {
            val r = if (i % 2 == 0) outer else inner
            val a = Math.toRadians((rotationDeg + i * 45f - 90f).toDouble())
            val px = x + (r * cos(a)).toFloat()
            val py = y + (r * sin(a)).toFloat()
            if (i == 0) path.moveTo(px, py) else path.lineTo(px, py)
        }
        path.close()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (radius <= 1f) return

        val t = phase
        val twoPi = (2.0 * PI).toFloat()
        val pulse = 0.5f + 0.5f * sin(twoPi * 3f * t)            // 3 次呼吸 / 周期
        val breath = 1f + 0.035f * sin(twoPi * 2f * t + 0.8f)

        // 1) 柔光呼吸
        glowPaint.alpha = (150 + 105 * pulse).toInt().coerceIn(0, 255)
        canvas.drawCircle(cx, cy, radius * 0.98f, glowPaint)

        // 2) 外圈 + 刻度（整体缓慢转一圈）
        canvas.drawCircle(cx, cy, radius, trackPaint)
        canvas.save()
        canvas.rotate(t * 360f, cx, cy)
        tickPaint.strokeWidth = 1.5f * dp
        tickPaint.alpha = 70
        val tickOuter = radius * 0.985f
        for (i in 0 until 48) {
            val a = Math.toRadians((i * 7.5).toDouble())
            val long = i % 4 == 0
            val len = if (long) 4.2f * dp else 2.0f * dp
            val c = cos(a).toFloat()
            val s = sin(a).toFloat()
            canvas.drawLine(
                cx + c * (tickOuter - len), cy + s * (tickOuter - len),
                cx + c * tickOuter, cy + s * tickOuter,
                tickPaint
            )
        }
        canvas.restore()

        // 3) 扩散清扫波纹（2 道，相位错开半周期）
        for (k in 0 until 2) {
            val p = (t + k * 0.5f) % 1f
            val wr = radius * (0.44f + 0.56f * p)
            wavePaint.alpha = ((1f - p) * (1f - p) * 95f).toInt().coerceIn(0, 255)
            canvas.drawCircle(cx, cy, wr, wavePaint)
        }

        // 4) 主彗星光环（顺时针）
        val mainDeg = t * 1080f // 3 圈 / 周期
        val mainR = radius * 0.84f
        mainSweep?.let { sh ->
            shaderMatrix.setRotate(mainDeg, cx, cy)
            sh.setLocalMatrix(shaderMatrix)
            cometPaint.shader = sh
            canvas.drawCircle(cx, cy, mainR, cometPaint)
        }
        drawHead(canvas, mainR, mainDeg, 3.4f * dp)

        // 5) 副彗星光环（逆时针，内层青蓝）
        val subDeg = -t * 720f // -2 圈 / 周期
        val subR = radius * 0.66f
        subSweep?.let { sh ->
            shaderMatrix.setRotate(subDeg, cx, cy)
            sh.setLocalMatrix(shaderMatrix)
            cometSubPaint.shader = sh
            canvas.drawCircle(cx, cy, subR, cometSubPaint)
        }
        drawHead(canvas, subR, subDeg, 2.0f * dp)

        // 6) 轨道粒子
        for (p in particles) {
            val orbit = p[0] * radius
            val turns = p[1]
            val size = p[2] * dp
            val start = p[3]
            val isCyan = p[4] > 0.5f
            val ang = twoPi * (turns * t + start)
            val px = cx + orbit * cos(ang)
            val py = cy + orbit * sin(ang)
            val twinkle = 0.55f + 0.45f * sin(twoPi * 2f * t + start * 9f)
            particlePaint.color = if (isCyan) brand2 else brand
            particlePaint.alpha = (200 * twinkle).toInt().coerceIn(0, 255)
            canvas.drawCircle(px, py, size, particlePaint)
            particlePaint.alpha = (50 * twinkle).toInt().coerceIn(0, 255)
            canvas.drawCircle(px, py, size * 2.4f, particlePaint)
        }

        // 7) 中央渐变球 + 光晕圈
        val coreR = radius * 0.43f * breath
        coreHaloPaint.alpha = (26 + 22 * pulse).toInt().coerceIn(0, 255)
        canvas.drawCircle(cx, cy, coreR * 1.16f, coreHaloPaint)
        canvas.drawCircle(cx, cy, coreR, corePaint)

        // 8) 旋转的四角星（清理闪光）
        val bigRot = t * 360f * 0.5f + 12f * sin(twoPi * t)
        buildStar(sparklePath, cx, cy, coreR * 0.56f, coreR * 0.17f, bigRot)
        sparklePaint.alpha = 245
        canvas.drawPath(sparklePath, sparklePaint)
        val smallRot = -t * 360f + 60f
        buildStar(
            sparkleSmallPath,
            cx + coreR * 0.52f, cy - coreR * 0.56f,
            coreR * 0.24f, coreR * 0.075f, smallRot
        )
        canvas.drawPath(sparkleSmallPath, sparklePaint)
    }

    private fun drawHead(canvas: Canvas, r: Float, deg: Float, size: Float) {
        val rad = Math.toRadians(deg.toDouble())
        val hx = cx + (r * cos(rad)).toFloat()
        val hy = cy + (r * sin(rad)).toFloat()
        headGlowPaint.alpha = 85
        canvas.drawCircle(hx, hy, size * 2.6f, headGlowPaint)
        canvas.drawCircle(hx, hy, size, headPaint)
    }
}
