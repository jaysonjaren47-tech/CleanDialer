package com.jason.cleandialer

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.util.AttributeSet
import android.view.View
import android.view.animation.LinearInterpolator
import kotlin.math.abs
import kotlin.math.sin

/** Small animated sound-wave bars shown on the right side of the call pill, like the iPhone's. */
class WaveView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
) : View(context, attrs) {

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF34C759.toInt() }
    private val rect = RectF()
    private var phase = 0f
    private var animator: ValueAnimator? = null

    /** Number of bars. The small call pill uses fewer so they stay readable. */
    var bars: Int = 17
        set(value) {
            field = value.coerceAtLeast(3)
            invalidate()
        }

    /** When false the bars sit flat (used while the call is only ringing out). */
    var animating: Boolean = true
        set(value) {
            field = value
            invalidate()
        }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        animator = ValueAnimator.ofFloat(0f, (Math.PI * 2).toFloat()).apply {
            duration = 1400
            repeatCount = ValueAnimator.INFINITE
            interpolator = LinearInterpolator()
            addUpdateListener {
                phase = it.animatedValue as Float
                invalidate()
            }
            start()
        }
    }

    override fun onDetachedFromWindow() {
        animator?.cancel()
        animator = null
        super.onDetachedFromWindow()
    }

    override fun onDraw(canvas: Canvas) {
        val gap = width / bars.toFloat()
        val barWidth = gap * 0.5f
        val mid = height / 2f
        for (i in 0 until bars) {
            // Taller in the middle, softer toward the edges, each bar moving a little out of step.
            val envelope = 1f - abs(i - bars / 2f) / (bars / 2f) * 0.75f
            val swing = abs(sin(phase + i * 0.9f))
            // Follow the voice once the microphone hears something, otherwise keep the plain animation.
            val wobble = if (!animating) 0.2f else if (CallAudio.live) 0.12f + CallAudio.level * (0.5f + 0.38f * swing) else 0.35f + 0.65f * swing
            val h = (height * 0.9f * envelope * wobble).coerceAtLeast(barWidth)
            val x = i * gap + (gap - barWidth) / 2f
            rect.set(x, mid - h / 2f, x + barWidth, mid + h / 2f)
            canvas.drawRoundRect(rect, barWidth / 2f, barWidth / 2f, paint)
        }
    }
}
