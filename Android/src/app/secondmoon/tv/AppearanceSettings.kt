package app.secondmoon.tv

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.widget.Toast

object AppearanceSettings {
    fun show(
        activity: Activity,
        stateProvider: () -> AppearanceState,
        onUpdate: (AppearanceState) -> Unit,
        onPickWallpaper: () -> Unit,
        onClearWallpapers: () -> Unit
    ) {
        val state = stateProvider()
        val sourceLabel = if (state.wallpaperSource == WallpaperSource.LOCAL_IMAGE && state.localWallpapers.isNotEmpty()) {
            activity.getString(R.string.appearance_wallpaper_local_count, state.localWallpapers.size)
        } else {
            activity.label(state.scene)
        }
        val autoValue = if (state.autoDayNight) {
            activity.getString(
                R.string.appearance_auto_day_night_value,
                activity.label(state.dayScene),
                activity.label(state.nightScene)
            )
        } else {
            activity.getString(R.string.action_off)
        }
        val items = arrayOf(
            activity.getString(R.string.appearance_scene, activity.label(state.scene)),
            activity.getString(R.string.appearance_auto_day_night, autoValue),
            activity.getString(R.string.appearance_day_scene, activity.label(state.dayScene)),
            activity.getString(R.string.appearance_night_scene, activity.label(state.nightScene)),
            activity.getString(R.string.appearance_wallpaper, sourceLabel),
            activity.getString(R.string.appearance_wallpaper_rotation, activity.label(state.wallpaperRotation)),
            activity.getString(R.string.appearance_dimming, state.dimmingPercent),
            activity.getString(R.string.appearance_glass_opacity, state.glassOpacityPercent),
            activity.getString(R.string.appearance_accent, activity.label(state.accent)),
            activity.getString(R.string.appearance_focus_intensity, activity.label(state.focusIntensity)),
            activity.getString(R.string.appearance_app_labels, activity.getString(if (state.showAppLabels) R.string.action_shown else R.string.action_hidden)),
            activity.getString(R.string.appearance_header_controls, activity.getString(if (state.showHeaderControls) R.string.action_shown else R.string.action_minimal)),
            activity.getString(R.string.appearance_motion, activity.getString(if (state.motionEnabled) R.string.action_on else R.string.action_off))
        )
        AlertDialog.Builder(activity)
            .setTitle(R.string.appearance_title)
            .setItems(items) { _, choice ->
                when (choice) {
                    0 -> pickScene(activity, activity.getString(R.string.appearance_scene_title), stateProvider().scene) { next ->
                        onUpdate(stateProvider().copy(scene = next, autoDayNight = false, wallpaperSource = WallpaperSource.SCENE))
                        show(activity, stateProvider, onUpdate, onPickWallpaper, onClearWallpapers)
                    }
                    1 -> {
                        val s = stateProvider()
                        onUpdate(s.copy(autoDayNight = !s.autoDayNight, wallpaperSource = WallpaperSource.SCENE))
                        show(activity, stateProvider, onUpdate, onPickWallpaper, onClearWallpapers)
                    }
                    2 -> pickScene(activity, activity.getString(R.string.appearance_day_scene_title), stateProvider().dayScene) { next ->
                        onUpdate(stateProvider().copy(dayScene = next))
                        show(activity, stateProvider, onUpdate, onPickWallpaper, onClearWallpapers)
                    }
                    3 -> pickScene(activity, activity.getString(R.string.appearance_night_scene_title), stateProvider().nightScene) { next ->
                        onUpdate(stateProvider().copy(nightScene = next))
                        show(activity, stateProvider, onUpdate, onPickWallpaper, onClearWallpapers)
                    }
                    4 -> showWallpaperMenu(activity, stateProvider, onUpdate, onPickWallpaper, onClearWallpapers)
                    5 -> pickRotation(activity, stateProvider().wallpaperRotation) { next ->
                        onUpdate(stateProvider().copy(wallpaperRotation = next))
                        show(activity, stateProvider, onUpdate, onPickWallpaper, onClearWallpapers)
                    }
                    6 -> pickPercent(
                        activity = activity,
                        title = activity.getString(R.string.appearance_dimming_title),
                        options = listOf(0, 10, 20, 30, 40, 50, 60, 70),
                        current = stateProvider().dimmingPercent
                    ) { next ->
                        onUpdate(stateProvider().withDimmingPercent(next))
                        show(activity, stateProvider, onUpdate, onPickWallpaper, onClearWallpapers)
                    }
                    7 -> pickPercent(
                        activity = activity,
                        title = activity.getString(R.string.appearance_glass_opacity_title),
                        options = listOf(25, 40, 55, 65, 75, 85, 95),
                        current = stateProvider().glassOpacityPercent
                    ) { next ->
                        onUpdate(stateProvider().withGlassOpacityPercent(next))
                        show(activity, stateProvider, onUpdate, onPickWallpaper, onClearWallpapers)
                    }
                    8 -> pickAccent(activity, stateProvider().accent) { next ->
                        onUpdate(stateProvider().copy(accent = next))
                        show(activity, stateProvider, onUpdate, onPickWallpaper, onClearWallpapers)
                    }
                    9 -> pickFocusIntensity(activity, stateProvider().focusIntensity) { next ->
                        onUpdate(stateProvider().copy(focusIntensity = next))
                        show(activity, stateProvider, onUpdate, onPickWallpaper, onClearWallpapers)
                    }
                    10 -> {
                        val s = stateProvider()
                        onUpdate(s.copy(showAppLabels = !s.showAppLabels))
                        show(activity, stateProvider, onUpdate, onPickWallpaper, onClearWallpapers)
                    }
                    11 -> {
                        val s = stateProvider()
                        onUpdate(s.copy(showHeaderControls = !s.showHeaderControls))
                        show(activity, stateProvider, onUpdate, onPickWallpaper, onClearWallpapers)
                    }
                    12 -> {
                        val s = stateProvider()
                        onUpdate(s.copy(motionEnabled = !s.motionEnabled))
                        show(activity, stateProvider, onUpdate, onPickWallpaper, onClearWallpapers)
                    }
                }
            }
            .setNegativeButton(R.string.action_close, null)
            .show()
    }

    private fun pickScene(activity: Activity, title: String, current: SceneTheme, onPicked: (SceneTheme) -> Unit) {
        val values = SceneTheme.values()
        val labels = values.map { activity.label(it) }.toTypedArray()
        val checked = values.indexOf(current).coerceAtLeast(0)
        AlertDialog.Builder(activity)
            .setTitle(title)
            .setSingleChoiceItems(labels, checked) { dialog, idx ->
                dialog.dismiss()
                onPicked(values[idx])
            }
            .setNegativeButton(R.string.action_cancel, null)
            .show()
    }

    private fun showWallpaperMenu(
        activity: Activity,
        stateProvider: () -> AppearanceState,
        onUpdate: (AppearanceState) -> Unit,
        onPickWallpaper: () -> Unit,
        onClearWallpapers: () -> Unit
    ) {
        val s = stateProvider()
        val options = mutableListOf<Pair<String, () -> Unit>>()
        options.add(activity.getString(R.string.appearance_wallpaper_use_scene, activity.label(s.scene)) to {
            onUpdate(s.copy(wallpaperSource = WallpaperSource.SCENE))
        })
        if (canOpenImagePicker(activity)) {
            options.add(activity.getString(R.string.appearance_wallpaper_add_local) to {
                onPickWallpaper()
            })
        } else {
            options.add(activity.getString(R.string.appearance_picker_unavailable_item) to {
                Toast.makeText(activity, R.string.appearance_wallpaper_picker_unavailable, Toast.LENGTH_SHORT).show()
            })
        }
        if (s.localWallpapers.isNotEmpty()) {
            options.add(activity.getString(R.string.appearance_wallpaper_use_saved, s.localWallpapers.size) to {
                onUpdate(s.copy(wallpaperSource = WallpaperSource.LOCAL_IMAGE))
            })
            options.add(activity.getString(R.string.appearance_wallpaper_remove_saved) to {
                onClearWallpapers()
                Toast.makeText(activity, R.string.appearance_wallpaper_cleared, Toast.LENGTH_SHORT).show()
            })
        }
        AlertDialog.Builder(activity)
            .setTitle(R.string.appearance_wallpaper_source)
            .setItems(options.map { it.first }.toTypedArray()) { _, idx ->
                options[idx].second()
            }
            .setNegativeButton(R.string.action_cancel, null)
            .show()
    }

    private fun pickRotation(activity: Activity, current: WallpaperRotation, onPicked: (WallpaperRotation) -> Unit) {
        val values = WallpaperRotation.values()
        val labels = values.map { activity.label(it) }.toTypedArray()
        val checked = values.indexOf(current).coerceAtLeast(0)
        AlertDialog.Builder(activity)
            .setTitle(activity.getString(R.string.appearance_wallpaper_rotation, activity.label(current)))
            .setSingleChoiceItems(labels, checked) { dialog, idx ->
                dialog.dismiss()
                onPicked(values[idx])
            }
            .setNegativeButton(R.string.action_cancel, null)
            .show()
    }

    private fun pickPercent(
        activity: Activity,
        title: String,
        options: List<Int>,
        current: Int,
        onPicked: (Int) -> Unit
    ) {
        val labels = options.map { activity.getString(R.string.appearance_percent_value, it) }.toTypedArray()
        val checked = options.indexOfFirst { it >= current }.takeIf { it >= 0 } ?: 0
        AlertDialog.Builder(activity)
            .setTitle(title)
            .setSingleChoiceItems(labels, checked) { dialog, idx ->
                dialog.dismiss()
                onPicked(options[idx])
            }
            .setNegativeButton(R.string.action_cancel, null)
            .show()
    }

    private fun pickAccent(activity: Activity, current: AccentColor, onPicked: (AccentColor) -> Unit) {
        val values = AccentColor.values()
        val labels = values.map { activity.label(it) }.toTypedArray()
        val checked = values.indexOf(current).coerceAtLeast(0)
        AlertDialog.Builder(activity)
            .setTitle(R.string.appearance_accent_title)
            .setSingleChoiceItems(labels, checked) { dialog, idx ->
                dialog.dismiss()
                onPicked(values[idx])
            }
            .setNegativeButton(R.string.action_cancel, null)
            .show()
    }

    private fun pickFocusIntensity(activity: Activity, current: FocusIntensity, onPicked: (FocusIntensity) -> Unit) {
        val values = FocusIntensity.values()
        val labels = values.map { activity.label(it) }.toTypedArray()
        val checked = values.indexOf(current).coerceAtLeast(0)
        AlertDialog.Builder(activity)
            .setTitle(R.string.appearance_focus_title)
            .setSingleChoiceItems(labels, checked) { dialog, idx ->
                dialog.dismiss()
                onPicked(values[idx])
            }
            .setNegativeButton(R.string.action_cancel, null)
            .show()
    }

    private fun canOpenImagePicker(activity: Activity): Boolean {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "image/*"
        }
        return intent.resolveActivity(activity.packageManager) != null
    }
}
