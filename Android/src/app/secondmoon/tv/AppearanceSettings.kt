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
            "Local wallpaper (${state.localWallpapers.size})"
        } else {
            state.scene.label
        }
        val items = arrayOf(
            "Theme scene: ${state.scene.label}",
            "Auto day/night: ${if (state.autoDayNight) "On (${state.dayScene.label} / ${state.nightScene.label})" else "Off"}",
            "Day scene: ${state.dayScene.label}",
            "Night scene: ${state.nightScene.label}",
            "Wallpaper: $sourceLabel",
            "Wallpaper rotation: ${state.wallpaperRotation.label}",
            "Background dimming: ${state.dimmingPercent}%",
            "Glass opacity: ${state.glassOpacityPercent}%",
            "Accent color: ${state.accent.label}",
            "Focus intensity: ${state.focusIntensity.label}",
            "App labels: ${if (state.showAppLabels) "Shown" else "Hidden"}",
            "Header & clock: ${if (state.showHeaderControls) "Shown" else "Minimal"}",
            "Motion: ${if (state.motionEnabled) "On" else "Off"}"
        )
        AlertDialog.Builder(activity)
            .setTitle("Appearance & themes")
            .setItems(items) { _, choice ->
                when (choice) {
                    0 -> pickScene(activity, "Theme scene", stateProvider().scene) { next ->
                        onUpdate(stateProvider().copy(scene = next, autoDayNight = false, wallpaperSource = WallpaperSource.SCENE))
                        show(activity, stateProvider, onUpdate, onPickWallpaper, onClearWallpapers)
                    }
                    1 -> {
                        val s = stateProvider()
                        onUpdate(s.copy(autoDayNight = !s.autoDayNight, wallpaperSource = WallpaperSource.SCENE))
                        show(activity, stateProvider, onUpdate, onPickWallpaper, onClearWallpapers)
                    }
                    2 -> pickScene(activity, "Day scene (06:00–18:59)", stateProvider().dayScene) { next ->
                        onUpdate(stateProvider().copy(dayScene = next))
                        show(activity, stateProvider, onUpdate, onPickWallpaper, onClearWallpapers)
                    }
                    3 -> pickScene(activity, "Night scene (19:00–05:59)", stateProvider().nightScene) { next ->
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
                        title = "Background dimming",
                        options = listOf(0, 10, 20, 30, 40, 50, 60, 70),
                        current = stateProvider().dimmingPercent
                    ) { next ->
                        onUpdate(stateProvider().withDimmingPercent(next))
                        show(activity, stateProvider, onUpdate, onPickWallpaper, onClearWallpapers)
                    }
                    7 -> pickPercent(
                        activity = activity,
                        title = "Glass opacity",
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
            .setNegativeButton("Close", null)
            .show()
    }

    private fun pickScene(activity: Activity, title: String, current: SceneTheme, onPicked: (SceneTheme) -> Unit) {
        val values = SceneTheme.values()
        val labels = values.map { it.label }.toTypedArray()
        val checked = values.indexOf(current).coerceAtLeast(0)
        AlertDialog.Builder(activity)
            .setTitle(title)
            .setSingleChoiceItems(labels, checked) { dialog, idx ->
                dialog.dismiss()
                onPicked(values[idx])
            }
            .setNegativeButton("Cancel", null)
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
        options.add("Use native scene (${s.scene.label})" to {
            onUpdate(s.copy(wallpaperSource = WallpaperSource.SCENE))
        })
        if (canOpenImagePicker(activity)) {
            options.add("Add local wallpaper image…" to {
                onPickWallpaper()
            })
        } else {
            options.add("Local image picker unavailable" to {
                Toast.makeText(activity, "This device does not provide an image picker.", Toast.LENGTH_SHORT).show()
            })
        }
        if (s.localWallpapers.isNotEmpty()) {
            options.add("Use saved local wallpaper (${s.localWallpapers.size})" to {
                onUpdate(s.copy(wallpaperSource = WallpaperSource.LOCAL_IMAGE))
            })
            options.add("Remove saved local wallpapers" to {
                onClearWallpapers()
                Toast.makeText(activity, "Local wallpapers cleared. Using native scene.", Toast.LENGTH_SHORT).show()
            })
        }
        AlertDialog.Builder(activity)
            .setTitle("Wallpaper source")
            .setItems(options.map { it.first }.toTypedArray()) { _, idx ->
                options[idx].second()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun pickRotation(activity: Activity, current: WallpaperRotation, onPicked: (WallpaperRotation) -> Unit) {
        val values = WallpaperRotation.values()
        val labels = values.map { it.label }.toTypedArray()
        val checked = values.indexOf(current).coerceAtLeast(0)
        AlertDialog.Builder(activity)
            .setTitle("Wallpaper rotation")
            .setSingleChoiceItems(labels, checked) { dialog, idx ->
                dialog.dismiss()
                onPicked(values[idx])
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun pickPercent(
        activity: Activity,
        title: String,
        options: List<Int>,
        current: Int,
        onPicked: (Int) -> Unit
    ) {
        val labels = options.map { "$it%" }.toTypedArray()
        val checked = options.indexOfFirst { it >= current }.takeIf { it >= 0 } ?: 0
        AlertDialog.Builder(activity)
            .setTitle(title)
            .setSingleChoiceItems(labels, checked) { dialog, idx ->
                dialog.dismiss()
                onPicked(options[idx])
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun pickAccent(activity: Activity, current: AccentColor, onPicked: (AccentColor) -> Unit) {
        val values = AccentColor.values()
        val labels = values.map { it.label }.toTypedArray()
        val checked = values.indexOf(current).coerceAtLeast(0)
        AlertDialog.Builder(activity)
            .setTitle("Accent color")
            .setSingleChoiceItems(labels, checked) { dialog, idx ->
                dialog.dismiss()
                onPicked(values[idx])
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun pickFocusIntensity(activity: Activity, current: FocusIntensity, onPicked: (FocusIntensity) -> Unit) {
        val values = FocusIntensity.values()
        val labels = values.map { it.label }.toTypedArray()
        val checked = values.indexOf(current).coerceAtLeast(0)
        AlertDialog.Builder(activity)
            .setTitle("Focus intensity")
            .setSingleChoiceItems(labels, checked) { dialog, idx ->
                dialog.dismiss()
                onPicked(values[idx])
            }
            .setNegativeButton("Cancel", null)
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
