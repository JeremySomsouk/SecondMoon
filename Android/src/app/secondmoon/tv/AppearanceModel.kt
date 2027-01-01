package app.secondmoon.tv

enum class SceneTheme(val id: String, val label: String) {
    ECLIPSE("eclipse", "Eclipse"),
    BLUE_HOUR("blue_hour", "Blue Hour"),
    SOLAR_STORM("solar_storm", "Solar Storm"),
    MIDNIGHT("midnight", "Midnight"),
    DAWN("dawn", "Dawn")
}

enum class AccentColor(
    val id: String,
    val label: String,
    val focusStroke: Int,
    val underline: Int,
    val focusedTop: Int,
    val focusedBottom: Int,
    val focusedText: Int
) {
    AMBER(
        id = "amber",
        label = "Amber",
        focusStroke = 0xffffb853.toInt(),
        underline = 0xffffd896.toInt(),
        focusedTop = 0xfffde3bb.toInt(),
        focusedBottom = 0xffeab476.toInt(),
        focusedText = 0xff281508.toInt()
    ),
    MOON_SILVER(
        id = "moon_silver",
        label = "Moon Silver",
        focusStroke = 0xffe8eef7.toInt(),
        underline = 0xffffffff.toInt(),
        focusedTop = 0xfff4f7fb.toInt(),
        focusedBottom = 0xffcfd9e8.toInt(),
        focusedText = 0xff161e2b.toInt()
    ),
    TWILIGHT_CYAN(
        id = "twilight_cyan",
        label = "Twilight Cyan",
        focusStroke = 0xff6ee2f5.toInt(),
        underline = 0xffa8f0fc.toInt(),
        focusedTop = 0xffd9f8fd.toInt(),
        focusedBottom = 0xff7fd4e8.toInt(),
        focusedText = 0xff08222a.toInt()
    ),
    DESERT_ROSE(
        id = "desert_rose",
        label = "Desert Rose",
        focusStroke = 0xffff9ab0.toInt(),
        underline = 0xffffcbd6.toInt(),
        focusedTop = 0xffffe5eb.toInt(),
        focusedBottom = 0xfff2a4b6.toInt(),
        focusedText = 0xff2d0f18.toInt()
    ),
    DUNE_SAGE(
        id = "dune_sage",
        label = "Dune Sage",
        focusStroke = 0xff9ed9a6.toInt(),
        underline = 0xffcbf0d0.toInt(),
        focusedTop = 0xffe4f7e6.toInt(),
        focusedBottom = 0xff9ed1a7.toInt(),
        focusedText = 0xff102614.toInt()
    )
}

enum class FocusIntensity(
    val id: String,
    val label: String,
    val strokeDp: Int,
    val scale: Float,
    val underlineHeightDp: Int
) {
    SUBTLE("subtle", "Subtle", 2, 1.04f, 2),
    STANDARD("standard", "Standard", 3, 1.07f, 3),
    HIGH_CONTRAST("high_contrast", "High Contrast", 4, 1.09f, 4)
}

enum class WallpaperRotation(val id: String, val label: String, val intervalMs: Long) {
    OFF("off", "Off", 0L),
    RANDOM("random", "Random on every opening", -1L),
    ON_RESUME("on_resume", "On return", -1L),
    HOURLY("hourly", "Hourly", 3_600_000L),
    DAILY("daily", "Daily", 86_400_000L)
}

enum class WallpaperSource(val id: String) {
    SCENE("scene"),
    LOCAL_IMAGE("local_image")
}

data class AppearanceState(
    val schemaVersion: Int = CURRENT_SCHEMA_VERSION,
    val scene: SceneTheme = SceneTheme.ECLIPSE,
    val autoDayNight: Boolean = false,
    val dayScene: SceneTheme = SceneTheme.DAWN,
    val nightScene: SceneTheme = SceneTheme.MIDNIGHT,
    val wallpaperSource: WallpaperSource = WallpaperSource.SCENE,
    val localWallpapers: List<String> = emptyList(),
    val activeWallpaperIndex: Int = 0,
    val wallpaperRotation: WallpaperRotation = WallpaperRotation.OFF,
    val lastRotationMs: Long = 0L,
    val dimmingPercent: Int = DEFAULT_DIMMING_PERCENT,
    val glassOpacityPercent: Int = DEFAULT_GLASS_OPACITY_PERCENT,
    val accent: AccentColor = AccentColor.AMBER,
    val focusIntensity: FocusIntensity = FocusIntensity.STANDARD,
    val showAppLabels: Boolean = true,
    val showHeaderControls: Boolean = true,
    val shuffledScene: SceneTheme? = null,
    val motionEnabled: Boolean = true
) {
    companion object {
        const val CURRENT_SCHEMA_VERSION = 1
        const val MIN_DIMMING_PERCENT = 0
        const val MAX_DIMMING_PERCENT = 70
        const val DEFAULT_DIMMING_PERCENT = 20
        const val MIN_GLASS_OPACITY_PERCENT = 20
        const val MAX_GLASS_OPACITY_PERCENT = 95
        const val DEFAULT_GLASS_OPACITY_PERCENT = 65
        const val DAY_START_HOUR = 6
        const val NIGHT_START_HOUR = 19
    }

    fun effectiveScene(hourOfDay: Int): SceneTheme {
        if (wallpaperRotation == WallpaperRotation.RANDOM && wallpaperSource == WallpaperSource.SCENE) {
            return shuffledScene ?: scene
        }
        if (!autoDayNight) return scene
        val normalized = ((hourOfDay % 24) + 24) % 24
        return if (normalized in DAY_START_HOUR until NIGHT_START_HOUR) dayScene else nightScene
    }

    fun activeLocalWallpaperPath(): String? {
        if (wallpaperSource != WallpaperSource.LOCAL_IMAGE || localWallpapers.isEmpty()) return null
        val index = activeWallpaperIndex.coerceIn(0, localWallpapers.lastIndex)
        return localWallpapers[index]
    }

    fun advanceRotationIfDue(nowMs: Long, isResumeEvent: Boolean): AppearanceState {
        if (wallpaperRotation == WallpaperRotation.RANDOM && wallpaperSource == WallpaperSource.SCENE) {
            if (!isResumeEvent) return this
            val previous = shuffledScene ?: scene
            val offset = kotlin.random.Random.nextInt(1, SceneTheme.entries.size)
            return copy(shuffledScene = SceneTheme.entries[(previous.ordinal + offset) % SceneTheme.entries.size])
        }
        if (wallpaperSource != WallpaperSource.LOCAL_IMAGE || localWallpapers.size <= 1) return this
        val shouldAdvance = when (wallpaperRotation) {
            WallpaperRotation.OFF -> false
            WallpaperRotation.RANDOM, WallpaperRotation.ON_RESUME -> isResumeEvent
            WallpaperRotation.HOURLY, WallpaperRotation.DAILY ->
                lastRotationMs == 0L || nowMs < lastRotationMs || (nowMs - lastRotationMs) >= wallpaperRotation.intervalMs
        }
        if (!shouldAdvance) return this
        val offset = if (wallpaperRotation == WallpaperRotation.RANDOM) {
            kotlin.random.Random.nextInt(1, localWallpapers.size)
        } else 1
        val nextIndex = (activeWallpaperIndex + offset) % localWallpapers.size
        return copy(activeWallpaperIndex = nextIndex, lastRotationMs = nowMs)
    }

    fun addLocalWallpaper(path: String, nowMs: Long = 0L): AppearanceState {
        val trimmed = path.trim()
        if (trimmed.isEmpty()) return this
        val existing = localWallpapers.indexOf(trimmed)
        if (existing >= 0) {
            return copy(
                wallpaperSource = WallpaperSource.LOCAL_IMAGE,
                activeWallpaperIndex = existing,
                lastRotationMs = if (nowMs > 0L) nowMs else lastRotationMs
            )
        }
        val nextList = localWallpapers + trimmed
        return copy(
            wallpaperSource = WallpaperSource.LOCAL_IMAGE,
            localWallpapers = nextList,
            activeWallpaperIndex = nextList.lastIndex,
            lastRotationMs = if (nowMs > 0L) nowMs else lastRotationMs
        )
    }

    fun removeLocalWallpaper(path: String): AppearanceState {
        val index = localWallpapers.indexOf(path)
        if (index < 0) return this
        val nextList = localWallpapers.filter { it != path }
        if (nextList.isEmpty()) {
            return copy(
                wallpaperSource = WallpaperSource.SCENE,
                localWallpapers = emptyList(),
                activeWallpaperIndex = 0
            )
        }
        val adjusted = if (index < activeWallpaperIndex) activeWallpaperIndex - 1 else activeWallpaperIndex
        val nextIndex = adjusted.coerceIn(0, nextList.lastIndex)
        return copy(localWallpapers = nextList, activeWallpaperIndex = nextIndex)
    }

    fun withFallbackToScene(): AppearanceState = copy(
        wallpaperSource = WallpaperSource.SCENE
    )

    fun withDimmingPercent(percent: Int): AppearanceState =
        copy(dimmingPercent = percent.coerceIn(MIN_DIMMING_PERCENT, MAX_DIMMING_PERCENT))

    fun withGlassOpacityPercent(percent: Int): AppearanceState =
        copy(glassOpacityPercent = percent.coerceIn(MIN_GLASS_OPACITY_PERCENT, MAX_GLASS_OPACITY_PERCENT))
}

/** One view per app. With five or more items the nearest two neighbors flank the selection. */
internal object Orbit {
    const val WINDOW = 5

    fun offset(index: Int, focused: Int, count: Int): Float {
        if (count < WINDOW) return index - (count - 1) / 2f
        val delta = Math.floorMod(index - focused + count / 2, count) - count / 2
        return delta.toFloat()
    }

    fun neighbor(index: Int, direction: Int, count: Int, repeated: Boolean): Int {
        if (count <= 1) return 0
        val next = index + direction
        // A held arrow stops after one pass. A fresh press can cross the seam.
        return if (count < WINDOW || repeated) next.coerceIn(0, count - 1)
        else Math.floorMod(next, count)
    }
}
