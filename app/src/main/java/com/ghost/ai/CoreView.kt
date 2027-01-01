package com.ghost.ai

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.os.SystemClock
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.View
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.min
import kotlin.math.sin

/**
 * The rendered metal dial. The body and the glass highlight are pre-rendered bitmaps; only the
 * ring of fine ticks between them is drawn live, so it stays cheap in a floating window.
 */
class CoreView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : View(context, attrs) {

    enum class Mode { OFF, IDLE, LISTENING, THINKING, ACTING, SPEAKING, ERROR }

    var mode: Mode = Mode.OFF
        set(value) {
            if (field == value) return
            field = value
            invalidate()
        }

    /** Lets the glass highlight follow a finger. Only for the large dial in the app. */
    var tiltEnabled = false

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val tickPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeCap = Paint.Cap.ROUND }
    private val box = RectF()
    private val gold = context.getColor(R.color.gold)
    private val red = context.getColor(R.color.danger)
    private var level = 0f
    private var target = 0f
    private var tilt = 0f

    /** Voice level in the range 0..1. */
    fun setLevel(value: Float) {
        target = value.coerceIn(0f, 1f)
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (!tiltEnabled) return super.onTouchEvent(event)
        tilt = when (event.actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_MOVE ->
                ((event.x / width - 0.5f) * 50f - (event.y / height - 0.5f) * 30f).coerceIn(-35f, 35f)
            else -> 0f
        }
        invalidate()
        return true
    }

    override fun onDraw(canvas: Canvas) {
        val size = min(width, height).toFloat()
        if (size <= 0f) return
        val cx = width / 2f
        val cy = height / 2f
        box.set(cx - size / 2f, cy - size / 2f, cx + size / 2f, cy + size / 2f)
        canvas.drawBitmap(body(context), null, box, paint)
        drawTicks(canvas, cx, cy, size * 0.44f)
        canvas.save()
        canvas.rotate(tilt, cx, cy)
        canvas.drawBitmap(glass(context), null, box, paint)
        canvas.restore()

        // Redraw only as often as the current state needs.
        when (mode) {
            Mode.OFF, Mode.ERROR -> Unit
            Mode.IDLE -> postInvalidateDelayed(1000L - System.currentTimeMillis() % 1000L)
            else -> postInvalidateOnAnimation()
        }
    }

    private fun drawTicks(canvas: Canvas, cx: Float, cy: Float, radius: Float) {
        val t = SystemClock.uptimeMillis() / 1000f
        level += (target - level) * 0.22f
        target *= 0.95f
        val count = 72
        tickPaint.strokeWidth = radius * 0.012f
        tickPaint.color = if (mode == Mode.ERROR) red else gold
        val second = ((System.currentTimeMillis() / 1000L) % 60L) / 60f

        for (i in 0 until count) {
            val p = i / count.toFloat()
            var length = 0.035f
            var alpha = 0.22f
            when (mode) {
                Mode.OFF -> alpha = 0.14f
                Mode.IDLE -> if (abs(wrap(p - second)) < 0.5f / count) alpha = 1f
                Mode.LISTENING, Mode.SPEAKING -> {
                    val wave = abs(sin(i * 0.53f + t * 5.3f) * cos(i * 0.19f - t * 3.1f))
                    length += 0.12f * level * wave + 0.012f * wave
                    alpha = 0.45f + 0.55f * min(1f, level * 1.4f) * wave
                }
                Mode.THINKING -> {
                    val glow = comet(p, t * 0.6f)
                    alpha = 0.18f + 0.82f * glow
                    length += 0.07f * glow
                }
                Mode.ACTING -> {
                    val glow = maxOf(comet(p, t), comet(p, t + 0.5f))
                    alpha = 0.18f + 0.82f * glow
                    length += 0.07f * glow
                }
                Mode.ERROR -> alpha = 0.8f
            }
            val angle = (p * 2 * PI - PI / 2).toFloat()
            val inner = radius * 0.50f
            val outer = radius * (0.50f + length)
            tickPaint.alpha = (alpha * 255).toInt().coerceIn(0, 255)
            canvas.drawLine(
                cx + cos(angle) * inner, cy + sin(angle) * inner,
                cx + cos(angle) * outer, cy + sin(angle) * outer,
                tickPaint
            )
        }
    }

    private fun wrap(d: Float): Float = d - Math.round(d)

    /** Bright at the head, fading behind it. */
    private fun comet(p: Float, head: Float): Float {
        val behind = ((head - p) % 1f + 1f) % 1f
        return exp(-behind * 9f)
    }

    private companion object {
        private var bodyBitmap: Bitmap? = null
        private var glassBitmap: Bitmap? = null

        fun body(context: Context): Bitmap = bodyBitmap
            ?: BitmapFactory.decodeResource(context.resources, R.drawable.core_body).also { bodyBitmap = it }

        fun glass(context: Context): Bitmap = glassBitmap
            ?: BitmapFactory.decodeResource(context.resources, R.drawable.core_glass).also { glassBitmap = it }
    }
}
