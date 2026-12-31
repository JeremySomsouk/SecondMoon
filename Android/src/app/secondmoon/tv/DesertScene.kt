package app.secondmoon.tv

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.RectF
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
 * caches the 4 static cubic-bezier dune layers into an offscreen bitmap per theme,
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

    private val skyPaint = Paint()
    private val haloPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val discPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val rimPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val dunePaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val highlightPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1.6f
    }
    private val sandPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val starPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xfff5f0e6.toInt() }
    private val hazePaint = Paint()

    private val farPath = Path()
    private val midPath = Path()
    private val nearPath = Path()
    private val ridgePath = Path()

    private var dunesBitmap: Bitmap? = null
    private var dunesBitmapTheme: SceneTheme? = null

    private var currentTheme = SceneTheme.ECLIPSE
    private var panorama: Bitmap? = null
    private var loadingPanorama = false
    private var wallpaperPending = false
    private val panoramaBounds = RectF()
    private val panoramaPaint = Paint(Paint.FILTER_BITMAP_FLAG)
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
            starRadius[i] = 0.55f + starRandom.nextFloat() * 1.15f
            starPhase[i] = starRandom.nextFloat() * 6.28f
        }
        buildDunePaths()
        rebuildShaders()
    }

    fun setSceneTheme(theme: SceneTheme) {
        if (currentTheme == theme) return
        currentTheme = theme
        updatePanorama()
        palette = PALETTES.getValue(theme)
        rebuildShaders()
        invalidateDunesCache()
        invalidate()
    }

    fun setLocalWallpaperMode(active: Boolean, pending: Boolean = false) {
        if (localWallpaperActive == active && wallpaperPending == pending) return
        wallpaperPending = pending
        localWallpaperActive = active
        if (active) invalidateDunesCache()
        updatePanorama()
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
        updatePanorama()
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
        panorama = null
        invalidateDunesCache()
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

    private fun invalidateDunesCache() {
        dunesBitmap?.recycle()
        dunesBitmap = null
        dunesBitmapTheme = null
    }

    private fun ensureDunesBitmap(): Bitmap {
        val existing = dunesBitmap
        if (existing != null && !existing.isRecycled && dunesBitmapTheme == currentTheme) {
            return existing
        }
        existing?.recycle()
        val bmp = Bitmap.createBitmap(DESIGN_WIDTH, DUNES_HEIGHT, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        c.translate(0f, -DUNES_TOP.toFloat())
        dunePaint.color = palette.farDune
        c.drawPath(farPath, dunePaint)
        dunePaint.color = palette.midDune
        c.drawPath(midPath, dunePaint)
        highlightPaint.color = palette.ridgeHighlight
        c.drawPath(ridgePath, highlightPaint)
        dunePaint.color = palette.nearDune
        c.drawPath(nearPath, dunePaint)
        dunesBitmap = bmp
        dunesBitmapTheme = currentTheme
        return bmp
    }

    // Keep the procedural eclipse as a fast first frame and a low-memory fallback.
    private fun wantsPanorama() = isAttachedToWindow &&
        needsPanorama(currentTheme, localWallpaperActive, wallpaperPending)

    private fun updatePanorama() {
        if (!wantsPanorama()) {
            // A recorded draw may still reference the bitmap. Let Android reclaim it safely.
            panorama = null
            return
        }
        if (panorama != null || loadingPanorama) return
        loadingPanorama = true
        val res = resources
        AppExecutors.background.execute {
            val image = runCatching { BitmapFactory.decodeResource(res, R.drawable.desert) }.getOrNull()
            android.os.Handler(android.os.Looper.getMainLooper()).post {
                loadingPanorama = false
                if (!wantsPanorama()) return@post
                panorama = image
                if (currentTheme == SceneTheme.ECLIPSE) invalidateDunesCache()
                invalidate()
            }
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

        val photo = if (!localWallpaperActive && currentTheme == SceneTheme.ECLIPSE) panorama else null
        if (photo != null) {
            val scale = maxOf(width.toFloat() / photo.width, height.toFloat() / photo.height)
            val x = (width - photo.width * scale) / 2f
            val y = (height - photo.height * scale) / 2f
            panoramaBounds.set(x, y, width - x, height - y)
            canvas.drawBitmap(photo, null, panoramaBounds, panoramaPaint)
        }
        val hasPhoto = localWallpaperActive || photo != null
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

        // Cached static layered desert dunes.
        canvas.drawBitmap(ensureDunesBitmap(), 0f, DUNES_TOP.toFloat(), null)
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
        skyPaint.shader = LinearGradient(
            0f, 0f, 0f, 540f,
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

    private fun buildDunePaths() {
        farPath.reset()
        farPath.moveTo(0f, 355f)
        farPath.cubicTo(170f, 290f, 330f, 315f, 495f, 292f)
        farPath.cubicTo(665f, 270f, 815f, 305f, 960f, 286f)
        farPath.lineTo(960f, 540f)
        farPath.lineTo(0f, 540f)
        farPath.close()

        midPath.reset()
        midPath.moveTo(0f, 385f)
        midPath.cubicTo(160f, 345f, 290f, 372f, 455f, 340f)
        midPath.cubicTo(620f, 308f, 785f, 360f, 960f, 332f)
        midPath.lineTo(960f, 540f)
        midPath.lineTo(0f, 540f)
        midPath.close()

        ridgePath.reset()
        ridgePath.moveTo(0f, 385f)
        ridgePath.cubicTo(160f, 345f, 290f, 372f, 455f, 340f)
        ridgePath.cubicTo(620f, 308f, 785f, 360f, 960f, 332f)

        nearPath.reset()
        nearPath.moveTo(0f, 442f)
        nearPath.cubicTo(205f, 405f, 365f, 448f, 560f, 412f)
        nearPath.cubicTo(740f, 378f, 860f, 422f, 960f, 402f)
        nearPath.lineTo(960f, 540f)
        nearPath.lineTo(0f, 540f)
        nearPath.close()
    }

    private fun withAlpha(color: Int, alpha: Int): Int =
        (color and 0x00ffffff) or ((alpha and 0xff) shl 24)

    companion object {
        private const val DESIGN_WIDTH = 960
        private const val DUNES_TOP = 260
        private const val DUNES_HEIGHT = 540 - DUNES_TOP
        private const val GRAIN_COUNT = 176
        private const val STAR_COUNT = 64

        private val PALETTES: Map<SceneTheme, Palette> = mapOf(
            SceneTheme.ECLIPSE to Palette(
                skyColors = intArrayOf(0xff110906.toInt(), 0xff2b1409.toInt(), 0xff6b3010.toInt(), 0xffa6521b.toInt()),
                skyStops = floatArrayOf(0f, 0.36f, 0.72f, 1f),
                haloColor = 0xccffb452.toInt(),
                discColor = 0xff0d0604.toInt(),
                rimColor = 0xffffd896.toInt(),
                sunX = 520f,
                sunY = 165f,
                sunRadius = 60f,
                isEclipsed = true,
                isCrescent = false,
                showStars = false,
                farDune = 0xff3d1c0c.toInt(),
                midDune = 0xff281108.toInt(),
                nearDune = 0xff160a05.toInt(),
                hazeColor = 0xffffb452.toInt(),
                sandColor = 0xffffe6af.toInt(),
                ridgeHighlight = 0x55ffb853,
            ),
            SceneTheme.BLUE_HOUR to Palette(
                skyColors = intArrayOf(0xff061224.toInt(), 0xff0f2747.toInt(), 0xff1f466e.toInt(), 0xff3d6a8c.toInt()),
                skyStops = floatArrayOf(0f, 0.38f, 0.72f, 1f),
                haloColor = 0xb382d6f5.toInt(),
                discColor = 0xff0e2440.toInt(),
                rimColor = 0xffd9f1ff.toInt(),
                sunX = 630f,
                sunY = 148f,
                sunRadius = 46f,
                isEclipsed = false,
                isCrescent = true,
                showStars = true,
                farDune = 0xff122940.toInt(),
                midDune = 0xff0b1c2e.toInt(),
                nearDune = 0xff06101c.toInt(),
                hazeColor = 0xff7bd5f5.toInt(),
                sandColor = 0xffccefff.toInt(),
                ridgeHighlight = 0x558ce4ff,
            ),
            SceneTheme.SOLAR_STORM to Palette(
                skyColors = intArrayOf(0xff1e0704.toInt(), 0xff4c1208.toInt(), 0xff9e320b.toInt(), 0xffe06d1a.toInt()),
                skyStops = floatArrayOf(0f, 0.32f, 0.68f, 1f),
                haloColor = 0xe6ff922e.toInt(),
                discColor = 0xffffd278.toInt(),
                rimColor = 0xffffe9b8.toInt(),
                sunX = 480f,
                sunY = 178f,
                sunRadius = 64f,
                isEclipsed = false,
                isCrescent = false,
                showStars = false,
                farDune = 0xff5a1c08.toInt(),
                midDune = 0xff361006.toInt(),
                nearDune = 0xff1a0704.toInt(),
                hazeColor = 0xffff8f33.toInt(),
                sandColor = 0xffffd599.toInt(),
                ridgeHighlight = 0x66ff9e3d,
            ),
            SceneTheme.MIDNIGHT to Palette(
                skyColors = intArrayOf(0xff04060e.toInt(), 0xff0a1024.toInt(), 0xff151e3d.toInt(), 0xff222d54.toInt()),
                skyStops = floatArrayOf(0f, 0.4f, 0.74f, 1f),
                haloColor = 0x99bfcfff.toInt(),
                discColor = 0xffe9eefc.toInt(),
                rimColor = 0xffffffff.toInt(),
                sunX = 360f,
                sunY = 132f,
                sunRadius = 42f,
                isEclipsed = false,
                isCrescent = false,
                showStars = true,
                farDune = 0xff0f1630.toInt(),
                midDune = 0xff090d1f.toInt(),
                nearDune = 0xff04060f.toInt(),
                hazeColor = 0xff9cb4f0.toInt(),
                sandColor = 0xffd7e2ff.toInt(),
                ridgeHighlight = 0x44b8ccff,
            ),
            SceneTheme.DAWN to Palette(
                skyColors = intArrayOf(0xff2a1c38.toInt(), 0xff6e3b5c.toInt(), 0xffc76e6b.toInt(), 0xfff5b982.toInt()),
                skyStops = floatArrayOf(0f, 0.36f, 0.68f, 1f),
                haloColor = 0xccffd1a3.toInt(),
                discColor = 0xfffff0d6.toInt(),
                rimColor = 0xffffe0b8.toInt(),
                sunX = 560f,
                sunY = 238f,
                sunRadius = 56f,
                isEclipsed = false,
                isCrescent = false,
                showStars = false,
                farDune = 0xff5a3145.toInt(),
                midDune = 0xff3b202f.toInt(),
                nearDune = 0xff20121c.toInt(),
                hazeColor = 0xffffc391.toInt(),
                sandColor = 0xffffe7d1.toInt(),
                ridgeHighlight = 0x66ffc89c,
            ),
        )
    }
}
