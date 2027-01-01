package app.secondmoon.tv

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Color
import android.graphics.Bitmap
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.TextView

internal data class GlassStyle(
    val glassOpacityPercent: Int = AppearanceState.DEFAULT_GLASS_OPACITY_PERCENT,
    val accent: AccentColor = AccentColor.AMBER,
    val focusIntensity: FocusIntensity = FocusIntensity.STANDARD,
    val showLabels: Boolean = true,
)

internal fun Context.dp(n: Int): Int = (n * resources.displayMetrics.density + 0.5f).toInt()

private fun scaleAlpha(color: Int, opacityPercent: Int): Int {
    val baseAlpha = (color ushr 24) and 0xff
    val scaled = (baseAlpha * (
        opacityPercent.coerceIn(
            AppearanceState.MIN_GLASS_OPACITY_PERCENT,
            AppearanceState.MAX_GLASS_OPACITY_PERCENT,
        ) / AppearanceState.DEFAULT_GLASS_OPACITY_PERCENT.toFloat()
        )).toInt().coerceIn(20, 245)
    return (color and 0x00ffffff) or (scaled shl 24)
}

internal fun Context.glass(radius: Int, focused: Boolean = false, style: GlassStyle = GlassStyle()) =
    GradientDrawable(
        GradientDrawable.Orientation.TOP_BOTTOM,
        if (focused) {
            intArrayOf(style.accent.focusedTop, style.accent.focusedBottom)
        } else {
            intArrayOf(
                scaleAlpha(0x66544a47, style.glassOpacityPercent),
                scaleAlpha(0x98352924.toInt(), style.glassOpacityPercent),
                scaleAlpha(0xb6171415.toInt(), style.glassOpacityPercent),
            )
        },
    ).apply {
        cornerRadius = dp(radius).toFloat()
        setStroke(
            if (focused) dp(style.focusIntensity.strokeDp.coerceAtMost(3)) else 1,
            if (focused) Color.WHITE else 0x51ffe0c4,
        )
    }

internal fun Context.caption(label: String, size: Float) = TextView(this).apply {
    text = label
    textSize = size
    setTextColor(0xffffefdc.toInt())
    setSingleLine()
    ellipsize = TextUtils.TruncateAt.END
    setShadowLayer(5f, 0f, 2f, 0x99000000.toInt())
}

internal class GlassButton(
    context: Context,
    label: String,
    initialStyle: GlassStyle = GlassStyle(),
    action: () -> Unit,
) : TextView(context) {
    private var sharedBackground = false
    private var style = initialStyle
    private var unfocusedBg = context.glass(23, focused = false, style = initialStyle)
    private var focusedBg = context.glass(23, focused = true, style = initialStyle)

    init {
        text = label
        textSize = 14f
        setSingleLine()
        ellipsize = TextUtils.TruncateAt.END
        setShadowLayer(5f, 0f, 2f, 0x99000000.toInt())
        isFocusable = true
        gravity = Gravity.CENTER
        minHeight = context.dp(40)
        setPadding(context.dp(16), context.dp(8), context.dp(16), context.dp(8))
        applyVisualState(isFocused)
        setOnClickListener { action() }
        setOnFocusChangeListener { _, active -> applyVisualState(active) }
    }

    fun applyStyle(nextStyle: GlassStyle) {
        style = nextStyle
        unfocusedBg = context.glass(23, focused = false, style = nextStyle)
        focusedBg = context.glass(23, focused = true, style = nextStyle)
        applyVisualState(isFocused)
    }

    fun useSharedBackground() {
        sharedBackground = true
        applyVisualState(isFocused)
    }

    private fun applyVisualState(focused: Boolean) {
        background = when {
            focused -> focusedBg
            sharedBackground -> null
            else -> unfocusedBg
        }
        setTextColor(if (focused) style.accent.focusedText else 0xffffefdc.toInt())
    }
}

internal fun Context.control(label: String, style: GlassStyle = GlassStyle(), action: () -> Unit): GlassButton =
    GlassButton(this, label, style, action)

internal class AppTile(
    context: Context,
    app: TvApp,
    private var style: GlassStyle = GlassStyle(),
    accessibilityLabel: String = app.name,
    labelIcon: Boolean = false,
) : FrameLayout(context) {
    // Continue the edges of non-TV banners into the margins without cropping the logo.
    private val backdrop = app.image?.takeIf {
        app.banner && it.config != Bitmap.Config.HARDWARE && kotlin.math.abs(it.width * 9 - it.height * 16) > 16
    }?.let { image ->
        val x = image.width - 1
        val y = image.height - 1
        val horizontal = image.width * 9 < image.height * 16
        val start = image.getPixel(0, 0)
        val end = image.getPixel(x, y)
        if (Color.alpha(start) < 240 || Color.alpha(end) < 240) null else GradientDrawable(
            if (horizontal) GradientDrawable.Orientation.LEFT_RIGHT else GradientDrawable.Orientation.TOP_BOTTOM,
            intArrayOf(start, end)
        ).apply { cornerRadius = context.dp(16).toFloat() }
    }
    private var selectedVisual = false
    private val underlineDrawable = GradientDrawable().apply {
        cornerRadius = context.dp(2).toFloat()
        setColor(style.accent.underline)
    }
    private val focusRingDrawable = GradientDrawable().apply {
        cornerRadius = context.dp(16).toFloat()
        setStroke(context.dp(style.focusIntensity.strokeDp), style.accent.focusStroke)
    }
    private val underlineView = View(context).apply {
        visibility = View.INVISIBLE
        background = underlineDrawable
    }

    init {
        isFocusable = true
        isClickable = true
        contentDescription = accessibilityLabel
        clipToOutline = true
        background = backdrop ?: context.glass(16, focused = false, style = style)
        val showName = labelIcon && app.image != null && !app.banner
        val content = if (app.image != null) {
            ImageView(context).apply {
                setImageDrawable(BitmapDrawable(resources, app.image).apply {
                    setFilterBitmap(true)
                    setAntiAlias(true)
                })
                scaleType = ImageView.ScaleType.FIT_CENTER
                if (showName) setPadding(0, context.dp(7), 0, context.dp(3))
                else if (!app.banner) setPadding(0, context.dp(12), 0, context.dp(12))
            }
        } else {
            context.caption(app.name, 14f).apply {
                setSingleLine(false)
                maxLines = 2
                gravity = Gravity.CENTER
                setPadding(context.dp(8), context.dp(4), context.dp(8), context.dp(4))
            }
        }
        content.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        val name = if (showName) context.caption(app.name, 13f).apply {
            gravity = Gravity.CENTER
            setPadding(context.dp(8), 0, context.dp(8), context.dp(7))
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        } else null
        addView(content, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT).apply {
            if (name != null) bottomMargin = name.lineHeight + name.paddingBottom
        })
        if (name != null) addView(name, LayoutParams(-1, -2, Gravity.BOTTOM))
        underlineView.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        addView(
            underlineView,
            LayoutParams(
                context.dp(42),
                context.dp(style.focusIntensity.underlineHeightDp),
                Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL,
            ).apply {
                bottomMargin = context.dp(3)
            },
        )
    }

    fun applyStyle(nextStyle: GlassStyle) {
        style = nextStyle
        background = backdrop ?: context.glass(16, focused = false, style = style)
        underlineDrawable.setColor(style.accent.underline)
        focusRingDrawable.setStroke(context.dp(style.focusIntensity.strokeDp), style.accent.focusStroke)
        (underlineView.layoutParams as? LayoutParams)?.let { params ->
            params.height = context.dp(style.focusIntensity.underlineHeightDp)
            underlineView.layoutParams = params
        }
        if (selectedVisual) {
            foreground = focusRingDrawable
            scaleX = style.focusIntensity.scale
            scaleY = style.focusIntensity.scale
        }
    }

    fun highlight(selected: Boolean, motion: Boolean) {
        selectedVisual = selected
        foreground = if (selected) focusRingDrawable else null
        underlineView.visibility = if (selected) View.VISIBLE else View.INVISIBLE
        val scale = if (selected) style.focusIntensity.scale else 1f
        animate().cancel()
        if (motion && ValueAnimator.areAnimatorsEnabled()) {
            animate().scaleX(scale).scaleY(scale).setDuration(125).start()
        } else {
            scaleX = scale
            scaleY = scale
        }
    }
}
