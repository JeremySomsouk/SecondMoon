package app.secondmoon.tv

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.*
import android.graphics.drawable.GradientDrawable
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.TextView

internal fun Context.dp(n: Int) = (n * resources.displayMetrics.density + .5f).toInt()

internal fun Context.glass(radius: Int, focused: Boolean = false) =
    GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
        if (focused) intArrayOf(0xfffde3bb.toInt(), 0xffeab476.toInt())
        else intArrayOf(0x66cc9977, 0x98372219.toInt(), 0xa6231713.toInt())).apply {
        cornerRadius = dp(radius).toFloat()
        setStroke(if (focused) dp(2) else 1, if (focused) Color.WHITE else 0x67ffe0c4)
    }

internal fun Context.caption(label: String, size: Float) = TextView(this).apply {
    text = label
    textSize = size
    setTextColor(0xffffefdc.toInt())
    setSingleLine()
    setShadowLayer(5f, 0f, 2f, 0x99000000.toInt())
}

internal fun Context.control(label: String, action: () -> Unit) = caption(label, 14f).apply {
    isFocusable = true
    gravity = android.view.Gravity.CENTER
    setPadding(dp(16), 0, dp(16), 0)
    background = glass(23)
    setOnClickListener { action() }
    setOnFocusChangeListener { _, active ->
        background = glass(23, active)
        setTextColor(if (active) 0xff281508.toInt() else 0xffffefdc.toInt())
    }
}

internal class AppTile(context: Context, app: TvApp) : FrameLayout(context) {
    init {
        isFocusable = true
        isClickable = true
        contentDescription = app.name
        clipToOutline = true
        background = context.glass(11)
        val content = if (app.image != null) {
            ImageView(context).apply {
                setImageBitmap(app.image)
                scaleType = if (app.banner) ImageView.ScaleType.FIT_XY else ImageView.ScaleType.FIT_CENTER
                if (!app.banner) setPadding(0, context.dp(12), 0, context.dp(12))
            }
        } else context.caption(app.name, 14f).apply { gravity = android.view.Gravity.CENTER }
        content.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        addView(content, LayoutParams(-1, -1))
    }

    fun highlight(selected: Boolean, motion: Boolean) {
        foreground = if (selected) GradientDrawable().apply {
            cornerRadius = context.dp(11).toFloat()
            setStroke(context.dp(3), 0xffffb853.toInt())
        } else null
        val scale = if (selected) 1.07f else 1f
        animate().cancel()
        if (motion && ValueAnimator.areAnimatorsEnabled()) {
            animate().scaleX(scale).scaleY(scale).setDuration(125).start()
        } else {
            scaleX = scale
            scaleY = scale
        }
    }
}
