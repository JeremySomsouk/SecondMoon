package app.secondmoon.tv

import android.app.Activity
import android.app.Dialog
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.view.Gravity
import android.view.View
import android.view.Window
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import java.io.File
import java.util.concurrent.atomic.AtomicInteger

/** Focus changes only the preview. Neither navigation nor Back writes preferences. */
internal object WallpaperPreview {
    fun scenes(activity: Activity, state: AppearanceState, title: Int, current: SceneTheme, apply: (SceneTheme) -> Unit) {
        show(activity, state, title, SceneTheme.entries.map { activity.label(it) }, current.ordinal,
            scenes = true) { apply(SceneTheme.entries[it]) }
    }

    fun photos(activity: Activity, state: AppearanceState, incoming: Uri? = null, apply: (Int) -> Unit) {
        val labels = state.localWallpapers.indices.map {
            activity.getString(R.string.appearance_wallpaper_local_count, it + 1)
        }
        show(activity, state, R.string.action_preview,
            if (incoming == null) labels else listOf(activity.getString(R.string.appearance_wallpaper_add_local)),
            if (incoming == null) state.activeWallpaperIndex else 0, incoming = incoming, apply = apply)
    }

    private fun show(
        activity: Activity,
        state: AppearanceState,
        title: Int,
        labels: List<String>,
        start: Int,
        scenes: Boolean = false,
        incoming: Uri? = null,
        apply: (Int) -> Unit,
    ) {
        if (labels.isEmpty() || activity.isFinishing || activity.isDestroyed) return
        val dialog = Dialog(activity)
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)
        val dm = activity.resources.displayMetrics
        val width = minOf((dm.widthPixels * .91f).toInt(), activity.dp(940))
        val previewWidth = minOf((width * .61f).toInt(), dm.heightPixels)
        val height = previewWidth * 9 / 16
        val root = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            val pad = activity.dp(20)
            setPadding(pad, pad, pad, pad)
            background = GradientDrawable().apply {
                cornerRadius = activity.dp(24).toFloat()
                setColor(0xff141624.toInt())
            }
            addView(activity.caption(activity.getString(title), 20f), -1, -2)
        }
        val row = LinearLayout(activity)
        root.addView(row, LinearLayout.LayoutParams(-1, height).apply { topMargin = activity.dp(14) })
        val choices = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
        val scroll = ScrollView(activity).apply {
            isFocusable = false
            addView(choices, FrameLayout.LayoutParams(-1, -2))
        }
        row.addView(scroll, LinearLayout.LayoutParams(0, -1, 1f).apply { marginEnd = activity.dp(16) })
        val frame = FrameLayout(activity).apply {
            background = GradientDrawable().apply {
                cornerRadius = activity.dp(16).toFloat()
                setColor(Color.BLACK)
            }
            clipToOutline = true
        }
        row.addView(frame, previewWidth, height)
        val image = ImageView(activity).apply { scaleType = ImageView.ScaleType.CENTER_CROP }
        val scene = if (scenes) DesertScene(activity) else null
        frame.addView(scene ?: image, -1, -1)
        // A still frame keeps the picker idle between key presses, even on slow TV GPUs.
        scene?.setLayerType(View.LAYER_TYPE_SOFTWARE, null)
        frame.addView(View(activity).apply {
            setBackgroundColor(Color.argb(state.dimmingPercent * 255 / 100, 0, 0, 0))
        }, -1, -1)
        frame.addView(View(activity).apply {
            background = GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                intArrayOf(0x7509030a, Color.TRANSPARENT, 0x1608050c, 0xd308050c.toInt()))
        }, -1, -1)
        val loading = ProgressBar(activity).apply { visibility = View.GONE }
        frame.addView(loading, FrameLayout.LayoutParams(-2, -2, Gravity.CENTER))
        val error = activity.caption(activity.getString(R.string.main_wallpaper_load_error), 14f).apply {
            visibility = View.GONE
            gravity = Gravity.CENTER
            accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
        }
        frame.addView(error, FrameLayout.LayoutParams(-1, -2, Gravity.CENTER))
        val instructions = "↑ ↓  ${activity.getString(R.string.action_preview)}     OK  ${activity.getString(R.string.action_apply)}     ↩  ${activity.getString(R.string.action_cancel)}"
        root.addView(activity.caption(instructions, 13f), LinearLayout.LayoutParams(-1, -2).apply {
            topMargin = activity.dp(14)
        })

        val generation = AtomicInteger()
        var ready = -1
        var requested = -1
        fun preview(index: Int) {
            if (requested == index) return
            requested = index
            if (scene != null) {
                scene.setSceneTheme(SceneTheme.entries[index])
                ready = index
                return
            }
            ready = -1
            image.setImageDrawable(null)
            loading.visibility = View.VISIBLE
            error.visibility = View.GONE
            val token = generation.incrementAndGet()
            image.postDelayed({
                if (token != generation.get()) return@postDelayed
                AppExecutors.background.execute {
                    if (token != generation.get()) return@execute
                    val bitmap = runCatching {
                        if (incoming != null) BitmapDecoder.decodeSampledUri(activity.contentResolver, incoming,
                            maxWidth = previewWidth, maxHeight = height)
                        else BitmapDecoder.decodeSampledFile(File(state.localWallpapers[index]),
                            maxWidth = previewWidth, maxHeight = height)
                    }.getOrNull()
                    activity.runOnUiThread {
                        if (token != generation.get() || !dialog.isShowing || activity.isDestroyed) return@runOnUiThread
                        loading.visibility = View.GONE
                        if (bitmap == null) {
                            error.visibility = View.VISIBLE
                            requested = -1
                        } else {
                            image.setImageBitmap(bitmap)
                            ready = index
                        }
                    }
                }
            }, 90L)
        }
        val style = GlassStyle(accent = state.accent, focusIntensity = state.focusIntensity)
        labels.forEachIndexed { index, label ->
            val button = activity.control(label, style) {
                if (ready == index) {
                    dialog.dismiss()
                    apply(index)
                } else preview(index)
            }
            button.contentDescription = label
            val paintFocus = button.onFocusChangeListener
            button.setOnFocusChangeListener { view, focused ->
                paintFocus?.onFocusChange(view, focused)
                if (focused) preview(index)
            }
            choices.addView(button, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = activity.dp(6) })
        }
        dialog.setContentView(root)
        dialog.window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
        dialog.setOnDismissListener {
            generation.incrementAndGet()
            image.setImageDrawable(null)
        }
        dialog.show()
        dialog.window?.setLayout(width, -2)
        val initial = start.coerceIn(labels.indices)
        choices.getChildAt(initial).requestFocus()
        preview(initial)
    }
}
