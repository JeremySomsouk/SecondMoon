package app.secondmoon.tv

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.Shader
import android.os.SystemClock
import android.view.Choreographer
import android.view.View
import kotlin.math.sin
import kotlin.random.Random

/**
 * Five native animated desert scenes rendered in a 960 x 540 design space:
 * Eclipse, Blue Hour, Solar Storm, Midnight, and Dawn.
 *
 * Uses VSync-aligned Choreographer pacing (30 FPS via every-other-frame decimation),
 * reuses four Bézier paths rasterized at the current surface resolution,
 * and stops all redraws when motion is disabled or the view is obscured/unfocused.
 */
internal class DesertScene(context: Context) : View(context) {
    private class Palette(
        val skyColors: IntArray,
        val skyStops: FloatArray,
        val haloColor: Int,
        val discColor: Int,
        val rimColor: Int,
        val sunX: Float,
        val sunY: Float,
        val sunRadius: Float,
        val isEclipsed: Boolean,
        val isCrescent: Boolean,
        val showStars: Boolean,
        val farDune: Int,
        val midDune: Int,
        val nearDune: Int,
        val hazeColor: Int,
        val sandColor: Int,
        val ridgeHighlight: Int,
    )

    private val grainX = FloatArray(GRAIN_COUNT)
    private val grainY = FloatArray(GRAIN_COUNT)
    private val grainDepth = FloatArray(GRAIN_COUNT)
    private val grainRadius = FloatArray(GRAIN_COUNT)
    private val starX = FloatArray(STAR_COUNT)
    private val starY = FloatArray(STAR_COUNT)
    private val starRadius = FloatArray(STAR_COUNT)
    private val starPhase = FloatArray(STAR_COUNT)

    private val skyPaint = Paint(Paint.DITHER_FLAG)
    private val haloPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val discPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val rimPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val highlightPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = .75f
    }
    private val sandPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val starPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xfff5f0e6.toInt() }
    private val hazePaint = Paint(Paint.DITHER_FLAG)

    private val horizon = Path()
    private val mist = Paint(Paint.ANTI_ALIAS_FLAG or Paint.DITHER_FLAG)
    private val farShade = Paint(Paint.ANTI_ALIAS_FLAG or Paint.DITHER_FLAG)
    private val midShade = Paint(Paint.ANTI_ALIAS_FLAG or Paint.DITHER_FLAG)
    private val nearShade = Paint(Paint.ANTI_ALIAS_FLAG or Paint.DITHER_FLAG)
    private val ribbon = Path()
    private val veil = Paint(Paint.ANTI_ALIAS_FLAG or Paint.DITHER_FLAG)
    private val orbit = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val farPath = Path()
    private val midPath = Path()
    private val nearPath = Path()
    private val ridgePath = Path()


    private var currentTheme = SceneTheme.ECLIPSE
    private var localWallpaperActive = false
    private var palette = PALETTES.getValue(SceneTheme.ECLIPSE)

    private var motionRequested = false
    private var suspended = false
    private var running = false
    private var start = 0L
    private var elapsed = 0L
    private var frameParity = false

    private val frameCallback = object : Choreographer.FrameCallback {
        override fun doFrame(frameTimeNanos: Long) {
            if (!running || !shouldRun()) {
                stopLoop()
                return
            }
            frameParity = !frameParity
            if (frameParity) {
                invalidate()
            }
            Choreographer.getInstance().postFrameCallback(this)
        }
    }

    init {
        val random = Random(31)
        for (i in 0 until GRAIN_COUNT) {
            grainX[i] = random.nextFloat() * 1040f
            grainY[i] = 245f + random.nextFloat() * 186f
            val d = 0.18f + random.nextFloat() * 0.83f
            grainDepth[i] = d
            grainRadius[i] = 0.28f + d * d * 0.86f
        }
        val starRandom = Random(73)
        for (i in 0 until STAR_COUNT) {
            starX[i] = starRandom.nextFloat() * 960f
            starY[i] = starRandom.nextFloat() * 265f
            starRadius[i] = 0.28f + starRandom.nextFloat() * .78f
            starPhase[i] = starRandom.nextFloat() * 6.28f
        }
        rebuildShaders()
    }

    fun setSceneTheme(theme: SceneTheme) {
        if (currentTheme == theme) return
        currentTheme = theme
        palette = PALETTES.getValue(theme)
        rebuildShaders()
        invalidate()
    }

    fun setLocalWallpaperMode(active: Boolean) {
        if (localWallpaperActive == active) return
        localWallpaperActive = active
        invalidate()
    }

    fun animateWind(enabled: Boolean) {
        motionRequested = enabled
        updateRunningState()
    }

    fun setSuspended(value: Boolean) {
        if (suspended == value) return
        suspended = value
        updateRunningState()
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        updateRunningState()
    }

    override fun onVisibilityChanged(changedView: View, visibility: Int) {
        super.onVisibilityChanged(changedView, visibility)
        updateRunningState()
    }

    override fun onWindowFocusChanged(hasWindowFocus: Boolean) {
        super.onWindowFocusChanged(hasWindowFocus)
        updateRunningState()
    }

    override fun onDetachedFromWindow() {
        stopLoop()
        super.onDetachedFromWindow()
    }

    private fun shouldRun(): Boolean =
        !suspended &&
            motionRequested &&
            isAttachedToWindow &&
            isShown &&
            hasWindowFocus() &&
            ValueAnimator.areAnimatorsEnabled()

    private fun updateRunningState() {
        val active = shouldRun()
        if (active == running) return
        if (active) {
            start = SystemClock.uptimeMillis()
            running = true
            frameParity = false
            Choreographer.getInstance().removeFrameCallback(frameCallback)
            Choreographer.getInstance().postFrameCallback(frameCallback)
            invalidate()
        } else {
            stopLoop()
            if (!suspended) invalidate()
        }
    }

    private fun stopLoop() {
        Choreographer.getInstance().removeFrameCallback(frameCallback)
        if (running) {
            elapsed += (SystemClock.uptimeMillis() - start).coerceAtLeast(0L)
            running = false
        }
    }

    override fun onDraw(canvas: Canvas) {
        val canAnimate = shouldRun()
        if (running && !canAnimate) {
            stopLoop()
        }
        val totalMs = if (running) (SystemClock.uptimeMillis() - start + elapsed) else elapsed
        val t = (totalMs.toDouble() / 1000.0).toFloat()

        if (width <= 0 || height <= 0) return

        val hasPhoto = localWallpaperActive
        canvas.save()
        canvas.scale(width / 960f, height / 540f)

        if (!hasPhoto) {
            drawBackdrop(canvas, t)
            val glintShiftX = if (running) 17f * sin(t * 0.31f) else 0f
            val glintShiftY = if (running) -12f * sin(t * 0.31f) else 0f
            val glintAlpha = 34 + (if (running) (22f * sin(t * 0.63f)).toInt() else 10)
            drawGlow(
                canvas = canvas,
                x = palette.sunX + palette.sunRadius * 0.6f + glintShiftX,
                y = palette.sunY - palette.sunRadius * 0.35f + glintShiftY,
                w = 130f,
                h = 112f,
                opacity = glintAlpha,
            )
        }

        if (!hasPhoto || running) {
            val waveCount = if (currentTheme == SceneTheme.SOLAR_STORM) 16 else 13
            val tWave = t * 0.38f
            val tWaveH = t * 0.4f
            for (i in 0..waveCount) {
                val x = ((i * 197f + t * (8f + (i % 4))) % 1350f) - 190f
                val y = 321f + 12f * sin(i + tWave) + (i % 3) * 13f - x * 0.028f
                val alpha = if (hasPhoto) (10 + i / 2) else (20 + i)
                drawGlow(canvas, x, y, 143f, 12f + 6f * sin(tWaveH + i), alpha)
            }
            val grainCount = if (hasPhoto) GRAIN_COUNT / 2 else GRAIN_COUNT
            val tGrain1 = t * 0.94f
            val tGrain2 = t * 1.6f
            for (idx in 0 until grainCount) {
                val gx = grainX[idx]
                val d = grainDepth[idx]
                val x = (gx + t * (10f + 48f * d)) % 1040f - 40f
                val y = grainY[idx] + d * (9f * sin(tGrain1 + gx) + 6f * sin(x * 0.022f))
                val baseAlpha = (d * (92f + 80f * sin(tGrain2 + gx))).toInt().coerceIn(0, 255)
                sandPaint.alpha = if (hasPhoto) baseAlpha / 2 else baseAlpha
                canvas.drawCircle(x, y, grainRadius[idx], sandPaint)
            }
        }

        canvas.restore()
    }

    private fun drawBackdrop(canvas: Canvas, t: Float) {
        // Sky gradient.
        canvas.drawRect(0f, 0f, 960f, 540f, skyPaint)

        // Subtle twinkling stars for Midnight & Blue Hour.
        if (palette.showStars) {
            val baseScale = if (currentTheme == SceneTheme.MIDNIGHT) 1.0f else 0.55f
            val tStar = t * 1.15f
            for (i in 0 until STAR_COUNT) {
                val twinkle = 0.55f + 0.45f * sin(tStar + starPhase[i])
                starPaint.alpha = (210f * baseScale * twinkle).toInt().coerceIn(20, 255)
                canvas.drawCircle(starX[i], starY[i], starRadius[i], starPaint)
            }
        }

        val drift = sin(t * .16f)
        if (currentTheme == SceneTheme.BLUE_HOUR || currentTheme == SceneTheme.SOLAR_STORM) {
            canvas.save()
            canvas.translate(0f, drift * 9f)
            canvas.drawPath(ribbon, veil)
            canvas.translate(0f, 19f)
            veil.alpha = 92
            canvas.drawPath(ribbon, veil)
            veil.alpha = 255
            canvas.restore()
        }
        // Celestial halo.
        val pulse = if (running) 1f + 0.03f * sin(t * 0.55f) else 1f
        canvas.save()
        canvas.translate(palette.sunX, palette.sunY)
        canvas.scale(palette.sunRadius * 3.1f * pulse, palette.sunRadius * 3.1f * pulse)
        canvas.drawCircle(0f, 0f, 1f, haloPaint)
        canvas.restore()

        // Solar corona rim or celestial disc.
        if (palette.isEclipsed) {
            rimPaint.color = palette.rimColor
            canvas.drawCircle(palette.sunX, palette.sunY, palette.sunRadius + 3.5f, rimPaint)
            discPaint.color = palette.discColor
            canvas.drawCircle(palette.sunX, palette.sunY, palette.sunRadius, discPaint)
        } else if (palette.isCrescent) {
            discPaint.color = palette.rimColor
            canvas.drawCircle(palette.sunX, palette.sunY, palette.sunRadius, discPaint)
            discPaint.color = palette.discColor
            canvas.drawCircle(
                palette.sunX - palette.sunRadius * 0.34f,
                palette.sunY - palette.sunRadius * 0.14f,
                palette.sunRadius * 0.9f,
                discPaint,
            )
        } else {
            discPaint.color = palette.discColor
            canvas.drawCircle(palette.sunX, palette.sunY, palette.sunRadius, discPaint)
            rimPaint.color = palette.rimColor
            rimPaint.alpha = 110
            canvas.drawCircle(palette.sunX, palette.sunY, palette.sunRadius + 6f, rimPaint)
            rimPaint.alpha = 255
        }

        val x = palette.sunX
        val y = palette.sunY
        val r = palette.sunRadius
        when (currentTheme) {
            SceneTheme.ECLIPSE -> {
                // A moving bead of light crosses the edge of totality.
                val angle = -.68f + drift * .15f
                val px = x + (r + 2f) * kotlin.math.cos(angle)
                val py = y + (r + 2f) * sin(angle)
                drawGlow(canvas, px, py, 84f, 3f, 188)
                drawGlow(canvas, px, py, 19f, 19f, 244)
                rimPaint.color = 0xfffff8dd.toInt()
                canvas.drawCircle(px, py, 3.2f, rimPaint)
            }
            SceneTheme.MIDNIGHT -> {
                canvas.save()
                canvas.rotate(-19f, x, y)
                orbit.color = palette.rimColor
                for (i in 0..3) {
                    val span = r * (1.72f + i * .12f)
                    orbit.strokeWidth = if (i == 1) 3.8f else .8f
                    orbit.alpha = if (i == 1) 104 else 158
                    canvas.drawArc(x - span, y - 16f, x + span, y + 16f, -56f, 292f, false, orbit)
                }
                canvas.restore()
            }
            SceneTheme.SOLAR_STORM -> {
                for (i in 0..4) {
                    drawGlow(canvas, x + 23f * drift - i * 19f, y + i * 12f, 260f, 2f + i, 110)
                }
            }
            SceneTheme.BLUE_HOUR -> drawGlow(canvas, x, 246f, 420f, 48f, 98)
            SceneTheme.DAWN -> {
                for (i in 0..7) {
                    drawGlow(canvas, (i * 197 % 980) + 35f * drift, 143f + (i * 37 % 88), 180f, 5f, 100)
                }
            }
        }
        canvas.drawPath(horizon, mist)
        canvas.drawPath(farPath, farShade)
        canvas.drawPath(midPath, midShade)
        canvas.drawPath(ridgePath, highlightPaint)
        canvas.drawPath(nearPath, nearShade)
    }

    private fun drawGlow(canvas: Canvas, x: Float, y: Float, w: Float, h: Float, opacity: Int) {
        hazePaint.alpha = opacity.coerceIn(0, 255)
        canvas.save()
        canvas.translate(x, y)
        canvas.scale(w, h)
        canvas.drawCircle(0f, 0f, 1f, hazePaint)
        canvas.restore()
    }

    private fun rebuildShaders() {
        buildLandscape()
        skyPaint.shader = LinearGradient(
            0f, 0f, 0f, 312f,
            palette.skyColors,
            palette.skyStops,
            Shader.TileMode.CLAMP,
        )
        haloPaint.shader = RadialGradient(
            0f, 0f, 1f,
            intArrayOf(palette.haloColor, withAlpha(palette.haloColor, 0x38), withAlpha(palette.haloColor, 0x00)),
            floatArrayOf(0.0f, 0.42f, 1.0f),
            Shader.TileMode.CLAMP,
        )
        hazePaint.shader = RadialGradient(
            0f, 0f, 1f,
            palette.hazeColor,
            withAlpha(palette.hazeColor, 0x00),
            Shader.TileMode.CLAMP,
        )
        sandPaint.color = palette.sandColor
    }

    // Geometry and shaders are rebuilt only on theme changes. The horizon is
    // seeded so returning to a scene never changes its mountain silhouettes.
    private fun buildLandscape() {
        val random = Random(400 + currentTheme.ordinal)
        val roughness = when (currentTheme) {
            SceneTheme.BLUE_HOUR -> 36f
            SceneTheme.MIDNIGHT -> 27f
            SceneTheme.SOLAR_STORM -> 18f
            SceneTheme.ECLIPSE -> 11f
            SceneTheme.DAWN -> 5f
        }
        horizon.reset()
        horizon.moveTo(0f, 540f)
        var peak = 0f
        for (i in 0..240) {
            if (i % 7 == 0) peak = random.nextFloat() * roughness
            val h = 257f + 14f * sin(i * .067f + currentTheme.ordinal) -
                peak * (1f - kotlin.math.abs(i % 7 - 3) / 4f) - random.nextFloat() * roughness * .17f
            horizon.lineTo(i * 4f, h)
        }
        horizon.lineTo(960f, 540f)
        horizon.close()

        fun slope(path: Path, left: Float, a: Float, b: Float, right: Float) {
            path.reset()
            path.moveTo(0f, left)
            path.cubicTo(320f, a, 660f, b, 960f, right)
        }
        when (currentTheme) {
            SceneTheme.ECLIPSE -> {
                slope(farPath, 245f, 190f, 368f, 224f)
                slope(midPath, 335f, 362f, 221f, 252f)
                slope(nearPath, 283f, 241f, 440f, 312f)
            }
            SceneTheme.BLUE_HOUR -> {
                slope(farPath, 206f, 273f, 320f, 232f)
                slope(midPath, 284f, 340f, 281f, 212f)
                slope(nearPath, 248f, 322f, 386f, 291f)
            }
            SceneTheme.SOLAR_STORM -> {
                slope(farPath, 286f, 319f, 187f, 216f)
                slope(midPath, 210f, 243f, 384f, 272f)
                slope(nearPath, 361f, 310f, 332f, 236f)
            }
            SceneTheme.MIDNIGHT -> {
                slope(farPath, 254f, 316f, 237f, 192f)
                slope(midPath, 213f, 267f, 361f, 242f)
                slope(nearPath, 274f, 397f, 293f, 304f)
            }
            SceneTheme.DAWN -> {
                slope(farPath, 224f, 181f, 358f, 234f)
                slope(midPath, 301f, 332f, 253f, 263f)
                slope(nearPath, 262f, 252f, 412f, 297f)
            }
        }
        ridgePath.set(midPath)
        for (path in listOf(farPath, midPath, nearPath)) {
            path.lineTo(960f, 540f)
            path.lineTo(0f, 540f)
            path.close()
        }
        fun shade(top: Float, from: Int, to: Int) =
            LinearGradient(0f, top, 0f, top + 134f, from, to, Shader.TileMode.CLAMP)
        mist.shader = shade(185f, withAlpha(palette.farDune, 92), palette.farDune)
        farShade.shader = shade(200f, palette.farDune, palette.midDune)
        midShade.shader = shade(238f, palette.midDune, palette.nearDune)
        nearShade.shader = shade(277f, palette.nearDune, 0xff070914.toInt())
        highlightPaint.color = palette.ridgeHighlight
        ribbon.reset()
        ribbon.moveTo(-20f, 70f)
        if (currentTheme == SceneTheme.BLUE_HOUR) {
            ribbon.cubicTo(298f, 270f, 476f, 24f, 980f, 131f)
            ribbon.cubicTo(524f, -46f, 310f, 183f, -20f, 70f)
        } else {
            ribbon.cubicTo(204f, 178f, 531f, 248f, 980f, 94f)
            ribbon.cubicTo(460f, 202f, 358f, 133f, -20f, 70f)
        }
        veil.shader = LinearGradient(0f, 50f, 0f, 196f, withAlpha(palette.hazeColor, 0),
            withAlpha(palette.hazeColor, 100), Shader.TileMode.CLAMP)
    }

    private fun withAlpha(color: Int, alpha: Int): Int =
        (color and 0x00ffffff) or ((alpha and 0xff) shl 24)

    companion object {
        private const val GRAIN_COUNT = 90
        private const val STAR_COUNT = 64

        private val PALETTES: Map<SceneTheme, Palette> = mapOf(
            SceneTheme.ECLIPSE to Palette(
                skyColors = intArrayOf(0xff100f21.toInt(), 0xff35203a.toInt(), 0xffab5942.toInt(), 0xffffb767.toInt()),
                skyStops = floatArrayOf(0f, 0.36f, 0.72f, 1f),
                haloColor = 0xbdffad56.toInt(),
                discColor = 0xff141120.toInt(),
                rimColor = 0xffffe7a2.toInt(),
                sunX = 487f,
                sunY = 176f,
                sunRadius = 77f,
                isEclipsed = true,
                isCrescent = false,
                showStars = false,
                farDune = 0xff994839.toInt(),
                midDune = 0xff50263a.toInt(),
                nearDune = 0xff24192e.toInt(),
                hazeColor = 0xffffac55.toInt(),
                sandColor = 0xffffe6af.toInt(),
                ridgeHighlight = 0x55ffb853,
            ),
            SceneTheme.BLUE_HOUR to Palette(
                skyColors = intArrayOf(0xff051429.toInt(), 0xff103356.toInt(), 0xff207b91.toInt(), 0xffa3e6dc.toInt()),
                skyStops = floatArrayOf(0f, 0.38f, 0.72f, 1f),
                haloColor = 0xbd70ffe2.toInt(),
                discColor = 0xff123658.toInt(),
                rimColor = 0xffe1fffc.toInt(),
                sunX = 677f,
                sunY = 154f,
                sunRadius = 47f,
                isEclipsed = false,
                isCrescent = true,
                showStars = true,
                farDune = 0xff25576b.toInt(),
                midDune = 0xff163750.toInt(),
                nearDune = 0xff101b32.toInt(),
                hazeColor = 0xff63ffdb.toInt(),
                sandColor = 0xffccefff.toInt(),
                ridgeHighlight = 0x558ce4ff,
            ),
            SceneTheme.SOLAR_STORM to Palette(
                skyColors = intArrayOf(0xff220e29.toInt(), 0xff6b2036.toInt(), 0xffe45124.toInt(), 0xffffd081.toInt()),
                skyStops = floatArrayOf(0f, 0.32f, 0.68f, 1f),
                haloColor = 0xbdff7629.toInt(),
                discColor = 0xfffff5b4.toInt(),
                rimColor = 0xffffea91.toInt(),
                sunX = 329f,
                sunY = 199f,
                sunRadius = 75f,
                isEclipsed = false,
                isCrescent = false,
                showStars = false,
                farDune = 0xffb4452f.toInt(),
                midDune = 0xff702337.toInt(),
                nearDune = 0xff30172c.toInt(),
                hazeColor = 0xffff713b.toInt(),
                sandColor = 0xffffd599.toInt(),
                ridgeHighlight = 0x66ff9e3d,
            ),
            SceneTheme.MIDNIGHT to Palette(
                skyColors = intArrayOf(0xff030518.toInt(), 0xff131743.toInt(), 0xff40347b.toInt(), 0xff8976bd.toInt()),
                skyStops = floatArrayOf(0f, 0.4f, 0.74f, 1f),
                haloColor = 0xbdb7aaff.toInt(),
                discColor = 0xffb9baf7.toInt(),
                rimColor = 0xfff1edff.toInt(),
                sunX = 608f,
                sunY = 164f,
                sunRadius = 54f,
                isEclipsed = false,
                isCrescent = false,
                showStars = true,
                farDune = 0xff403c72.toInt(),
                midDune = 0xff24244c.toInt(),
                nearDune = 0xff131632.toInt(),
                hazeColor = 0xff978cff.toInt(),
                sandColor = 0xffd7e2ff.toInt(),
                ridgeHighlight = 0x44b8ccff,
            ),
            SceneTheme.DAWN to Palette(
                skyColors = intArrayOf(0xff251c48.toInt(), 0xff874477.toInt(), 0xfff69182.toInt(), 0xffffd49b.toInt()),
                skyStops = floatArrayOf(0f, 0.36f, 0.68f, 1f),
                haloColor = 0xbdffe9ac.toInt(),
                discColor = 0xfffff5dd.toInt(),
                rimColor = 0xffffe5aa.toInt(),
                sunX = 581f,
                sunY = 232f,
                sunRadius = 64f,
                isEclipsed = false,
                isCrescent = false,
                showStars = false,
                farDune = 0xffb06176.toInt(),
                midDune = 0xff633653.toInt(),
                nearDune = 0xff301f3e.toInt(),
                hazeColor = 0xffffd29f.toInt(),
                sandColor = 0xffffe7d1.toInt(),
                ridgeHighlight = 0x66ffc89c,
            ),
        )
    }
}
