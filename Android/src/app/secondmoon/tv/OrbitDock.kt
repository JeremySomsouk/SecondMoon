package app.secondmoon.tv

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Shader
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * The rail follows the horizon. Only the wrappers move, so focus, app artwork
 * and the accessibility node all stay attached to the same component.
 */
internal class OrbitDock(context: Context) : FrameLayout(context) {
    private val easing = android.view.animation.DecelerateInterpolator(1.6f)
    private val track = Path()
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private var tint = GlassStyle().accent.underline
    private var cursor = 0
    private var moving = false

    init {
        setWillNotDraw(false)
        clipChildren = false
        isFocusable = false
    }

    fun addTile(tile: View) {
        val frame = FrameLayout(context).apply {
            clipChildren = false
            addView(tile, LayoutParams(-1, -1))
        }
        addView(frame, tileParams(measuredWidth))
    }

    private fun tileParams(span: Int): LayoutParams {
        val tileWidth = minOf((span * .207f).roundToInt(), context.dp(182)).coerceAtLeast(1)
        val tileHeight = (tileWidth * 9f / 16).roundToInt().coerceAtLeast(1)
        return LayoutParams(tileWidth, tileHeight, Gravity.TOP or Gravity.CENTER_HORIZONTAL).apply {
            topMargin = context.dp(63) - tileHeight / 2
        }
    }

    fun setAccent(color: Int) {
        tint = color
        rebuildTrack()
        invalidate()
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val span = MeasureSpec.getSize(widthMeasureSpec)
        if (span != measuredWidth) {
            for (i in 0 until childCount) getChildAt(i).layoutParams = tileParams(span)
        }
        super.onMeasure(widthMeasureSpec, heightMeasureSpec)
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        rebuildTrack()
        position(cursor, moving, animate = false)
    }

    private fun rebuildTrack() {
        if (width <= 0) return
        val edge = context.dp(171).toFloat()
        track.reset()
        track.moveTo(0f, edge)
        track.quadTo(width / 2f, context.dp(83).toFloat(), width.toFloat(), edge)
        paint.shader = LinearGradient(
            0f, 0f, width.toFloat(), 0f,
            intArrayOf(tint and 0xffffff, tint, tint and 0xffffff), null, Shader.TileMode.CLAMP
        )
    }

    fun position(index: Int, editing: Boolean, animate: Boolean) {
        cursor = index
        moving = editing
        if (width == 0) return
        val direction = if (layoutDirection == LAYOUT_DIRECTION_RTL) -1 else 1
        val useMotion = animate && ValueAnimator.areAnimatorsEnabled()
        for (i in 0 until childCount) {
            val child = getChildAt(i)
            val offset = Orbit.offset(i, index, childCount) * direction
            val distance = abs(offset)
            val x = width * when {
                distance > 2f -> if (offset > 0) .64f else -.64f
                childCount < Orbit.WINDOW -> offset * .211f
                distance > 1f -> offset * .196f
                else -> offset * .208f
            }
            val y = context.dp(8) * offset.coerceIn(-2f, 2f) * offset.coerceIn(-2f, 2f)
            val scale = when {
                i == index -> 1f
                distance > 1f -> .73f
                else -> .84f
            }
            val opacity = when {
                distance > 2f -> 0f
                i == index -> 1f
                editing -> .48f
                distance > 1f -> .74f
                else -> .92f
            }
            child.animate().cancel()
            // Never send a recycled edge card flying across the selected app.
            if (useMotion && abs(child.translationX - x) < width * .4f) {
                child.animate().translationX(x).translationY(y).scaleX(scale).scaleY(scale)
                    .alpha(opacity).setDuration(210L).setInterpolator(easing).start()
            } else {
                child.translationX = x
                child.translationY = y
                child.scaleX = scale
                child.scaleY = scale
                child.alpha = opacity
            }
        }
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (childCount == 0) return
        val unit = resources.displayMetrics.density
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = unit
        paint.alpha = 165
        canvas.drawPath(track, paint)
        // The small moon marks the selected app's place in the saved order.
        val sign = if (layoutDirection == LAYOUT_DIRECTION_RTL) -1 else 1
        for (i in 0 until childCount) {
            val x = sign * (i - (childCount - 1) / 2f) * 17f * unit
            val y = unit * (127f + 176f * x * x / (width * width))
            val center = width / 2f + x
            paint.alpha = if (i == cursor) 255 else 165
            paint.style = Paint.Style.FILL
            if (i == cursor) {
                canvas.drawCircle(center, y, 4f * unit, paint)
                paint.style = Paint.Style.STROKE
                paint.alpha = 150
                canvas.drawCircle(center, y, 7f * unit, paint)
            } else {
                canvas.drawCircle(center, y, 2f * unit, paint)
            }
        }
    }
}
