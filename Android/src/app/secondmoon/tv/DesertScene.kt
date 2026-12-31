package app.secondmoon.tv

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.*
import android.os.SystemClock
import android.view.View
import kotlin.math.sin
import kotlin.random.Random

/** Static landscape plus independent dust, wind and light, in a 960 × 540 design space. */
class DesertScene(context: Context) : View(context) {
    private val random = Random(31)
    private val sand = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xffffe6af.toInt() }
    private val haze = Paint().apply {
        shader = RadialGradient(0f, 0f, 1f, 0xffffb452.toInt(), 0x00ff9933, Shader.TileMode.CLAMP)
    }
    private val grains = List(176) {
        Grain(random.nextFloat() * 1040, 245 + random.nextFloat() * 186,
            0.18f + random.nextFloat() * 0.83f)
    }
    private data class Grain(val x: Float, val y: Float, val depth: Float)
    private var running = false
    private var start = 0L
    private var elapsed = 0L

    fun animateWind(enabled: Boolean) {
        val active = enabled && ValueAnimator.areAnimatorsEnabled()
        if (active == running) return
        if (active) start = SystemClock.uptimeMillis() else elapsed += SystemClock.uptimeMillis() - start
        running = active
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        if (!running || !isShown || !ValueAnimator.areAnimatorsEnabled()) return
        val t = ((SystemClock.uptimeMillis() - start + elapsed) % 3_600_000L) / 1000f
        canvas.save()
        canvas.scale(width / 960f, height / 540f)
        // The glint moves along the illuminated rim. Wind comes in waves over the ridges.
        glow(canvas, 568 + 17 * sin(t * .31f), 118 - 12 * sin(t * .31f),
            110f, 96f, 37 + (24 * sin(t * .63f)).toInt())
        for (i in 0..13) {
            val x = ((i * 197 + t * (8 + i % 4)) % 1350) - 190f
            val y = 321f + 12 * sin(i + t * .38f) + (i % 3) * 13f - x * .028f
            glow(canvas, x, y, 143f, 12 + 6 * sin(t * .4f + i), 24 + i)
        }
        for (grain in grains) {
            val d = grain.depth
            val x = (grain.x + t * (10 + 48 * d)) % 1040 - 40
            val y = grain.y + d * (9 * sin(t * .94f + grain.x) + 6 * sin(x * .022f))
            sand.alpha = (d * (96 + 84 * sin(t * 1.6f + grain.x))).toInt()
            canvas.drawCircle(x, y, .25f + d * d * .86f, sand)
        }
        canvas.restore()
        postInvalidateDelayed(40)
    }

    private fun glow(canvas: Canvas, x: Float, y: Float, w: Float, h: Float, opacity: Int) {
        haze.alpha = opacity
        canvas.save()
        canvas.translate(x, y)
        canvas.scale(w, h)
        canvas.drawCircle(0f, 0f, 1f, haze)
        canvas.restore()
    }
}
