package com.deepclean.app.ui.widget

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.SweepGradient
import android.util.AttributeSet
import android.view.View
import android.view.animation.DecelerateInterpolator

/** 圆环进度：渐变底环 + 白色渐变进度弧，带缓动动画 */
class RingView @JvmOverloads constructor(
    context: Context, attrs: AttributeSet? = null, defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    private val density = resources.displayMetrics.density
    private val stroke = 11f * density

    private val trackPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = stroke
        strokeCap = Paint.Cap.ROUND
        color = Color.parseColor("#33FFFFFF")
    }

    private val arcPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = stroke
        strokeCap = Paint.Cap.ROUND
        color = Color.WHITE
    }

    private val rect = RectF()
    private var progress = 0f
    private var animator: ValueAnimator? = null
    private var shader: SweepGradient? = null

    fun setProgress(p: Float, animate: Boolean = true) {
        val target = p.coerceIn(0f, 1f)
        animator?.cancel()
        if (!animate) {
            progress = target
            invalidate()
            return
        }
        animator = ValueAnimator.ofFloat(progress, target).apply {
            duration = 950
            interpolator = DecelerateInterpolator(1.7f)
            addUpdateListener {
                progress = it.animatedValue as Float
                invalidate()
            }
            start()
        }
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        shader = SweepGradient(
            w / 2f, h / 2f,
            intArrayOf(0xFFFFFFFF.toInt(), 0xFFC9FFEE.toInt(), 0xFFFFFFFF.toInt()),
            floatArrayOf(0f, 0.55f, 1f)
        )
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val inset = stroke / 2f + 0.5f
        rect.set(inset, inset, width - inset, height - inset)
        canvas.drawArc(rect, 0f, 359.5f, false, trackPaint)
        if (progress > 0.002f) {
            arcPaint.shader = shader
            canvas.save()
            canvas.rotate(-90f, width / 2f, height / 2f)
            canvas.drawArc(rect, 0f, 360f * progress, false, arcPaint)
            canvas.restore()
        }
    }

    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        animator?.cancel()
    }
}
