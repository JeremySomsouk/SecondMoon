package app.secondmoon.tv

private var passed = 0

private fun assertTrue(condition: Boolean, message: String) {
    if (!condition) throw AssertionError("FAILED: $message")
    passed++
}

private fun <T> assertEquals(expected: T, actual: T, message: String) {
    if (expected != actual) throw AssertionError("FAILED: $message (expected=$expected, actual=$actual)")
    passed++
}

fun main() {
    val legacy = checkNotNull(AppearanceCodec.decode(
        """{"schemaVersion":1,"scene":"blue_hour","autoDayNight":true,"dayScene":"solar_storm",
            "nightScene":"midnight","wallpaperSource":"local_image","localWallpapers":["a.jpg","b.jpg"],
            "activeWallpaperIndex":1,"wallpaperRotation":"daily","motionEnabled":false,"dimmingPercent":40}"""
    ))
    assertEquals(AppearanceState(scene = SceneTheme.BLUE_HOUR, autoDayNight = true,
        dayScene = SceneTheme.SOLAR_STORM, nightScene = SceneTheme.MIDNIGHT,
        wallpaperSource = WallpaperSource.LOCAL_IMAGE, localWallpapers = listOf("a.jpg", "b.jpg"),
        activeWallpaperIndex = 1, wallpaperRotation = WallpaperRotation.DAILY,
        motionEnabled = false, dimmingPercent = 40), legacy, "Existing v1 appearance survives upgrade")
    assertEquals(legacy, AppearanceCodec.decode(AppearanceCodec.encode(legacy)), "Existing settings survive save")
    val localShuffle = legacy.copy(wallpaperRotation = WallpaperRotation.RANDOM)
    assertEquals("a.jpg", localShuffle.advanceRotationIfDue(10, true).activeLocalWallpaperPath(), "Shuffle local images")
    var shuffled = localShuffle.copy(wallpaperSource = WallpaperSource.SCENE)
    assertEquals(shuffled, shuffled.advanceRotationIfDue(10, false), "No shuffle on a timer")
    repeat(40) {
        val next = shuffled.advanceRotationIfDue(10, true)
        assertTrue(next.effectiveScene(9) != shuffled.effectiveScene(9), "Avoid consecutive repeats")
        shuffled = checkNotNull(AppearanceCodec.decode(AppearanceCodec.encode(next)))
        assertEquals(next, shuffled, "Remember the last scene across process restarts")
    }
    assertEquals(SceneTheme.SOLAR_STORM, shuffled.copy(wallpaperRotation = WallpaperRotation.OFF).effectiveScene(9),
        "Disabling shuffle restores day/night choices")
    for (count in 1..11) {
        for (focus in 0 until count) {
            val slots = (0 until count).map { Orbit.offset(it, focus, count) }
            val visible = slots.filter { it in -2f..2f }
            assertEquals(minOf(5, count), visible.distinct().size, "One app per visible position")
            if (count >= Orbit.WINDOW) {
                assertEquals(0f, slots[focus], "Focused tile is centered")
                assertEquals(-1f, slots[Orbit.neighbor(focus, -1, count, false)], "Left neighbor")
                assertEquals(1f, slots[Orbit.neighbor(focus, 1, count, false)], "Right neighbor")
            } else {
                assertEquals(slots.sorted(), slots, "Small collections stay in order")
            }
        }
        assertEquals(0, Orbit.neighbor(0, -1, count, true), "Held left stops")
        assertEquals(count - 1, Orbit.neighbor(count - 1, 1, count, true), "Held right stops")
        assertEquals(if (count < Orbit.WINDOW) 0 else count - 1, Orbit.neighbor(0, -1, count, false), "Tap at start")
    }

    // 1. All five native scenes exist.
    assertEquals(
        listOf(
            SceneTheme.ECLIPSE,
            SceneTheme.BLUE_HOUR,
            SceneTheme.SOLAR_STORM,
            SceneTheme.MIDNIGHT,
            SceneTheme.DAWN
        ),
        SceneTheme.values().toList(),
        "All five native scenes defined"
    )

    // 2. Automatic day/night switching.
    val manual = AppearanceState(scene = SceneTheme.SOLAR_STORM, autoDayNight = false)
    assertEquals(SceneTheme.SOLAR_STORM, manual.effectiveScene(2), "Manual scene ignores night hour")
    assertEquals(SceneTheme.SOLAR_STORM, manual.effectiveScene(12), "Manual scene ignores day hour")

    val auto = AppearanceState(
        scene = SceneTheme.ECLIPSE,
        autoDayNight = true,
        dayScene = SceneTheme.BLUE_HOUR,
        nightScene = SceneTheme.MIDNIGHT
    )
    assertEquals(SceneTheme.BLUE_HOUR, auto.effectiveScene(6), "Day starts at 06:00")
    assertEquals(SceneTheme.BLUE_HOUR, auto.effectiveScene(14), "Afternoon uses day scene")
    assertEquals(SceneTheme.BLUE_HOUR, auto.effectiveScene(18), "18:00 still uses day scene")
    assertEquals(SceneTheme.MIDNIGHT, auto.effectiveScene(19), "Night starts at 19:00")
    assertEquals(SceneTheme.MIDNIGHT, auto.effectiveScene(0), "Midnight uses night scene")
    assertEquals(SceneTheme.MIDNIGHT, auto.effectiveScene(5), "05:00 still uses night scene")
    assertEquals(SceneTheme.MIDNIGHT, auto.effectiveScene(-1), "Negative hour normalizes safely")

    // 3. Local wallpaper list, rotation modes, and fallback.
    val wpBase = AppearanceState()
        .addLocalWallpaper("/wp/one.jpg", nowMs = 1_000L)
        .addLocalWallpaper("/wp/two.jpg", nowMs = 2_000L)
    assertEquals(WallpaperSource.LOCAL_IMAGE, wpBase.wallpaperSource, "Adding wallpaper activates local mode")
    assertEquals("/wp/two.jpg", wpBase.activeLocalWallpaperPath(), "Newly added wallpaper becomes active")

    // Rotation OFF never advances.
    assertEquals(wpBase, wpBase.copy(wallpaperRotation = WallpaperRotation.OFF).advanceRotationIfDue(999_999_999L, true), "OFF never rotates")

    // ON_RESUME advances only on resume event.
    val onResume = wpBase.copy(wallpaperRotation = WallpaperRotation.ON_RESUME)
    assertEquals(1, onResume.advanceRotationIfDue(5_000L, isResumeEvent = false).activeWallpaperIndex, "ON_RESUME ignores non-resume tick")
    assertEquals(0, onResume.advanceRotationIfDue(5_000L, isResumeEvent = true).activeWallpaperIndex, "ON_RESUME wraps to next wallpaper")

    // HOURLY advances after 1 hour.
    val hourly = wpBase.copy(wallpaperRotation = WallpaperRotation.HOURLY, lastRotationMs = 10_000L)
    assertEquals(1, hourly.advanceRotationIfDue(10_000L + 3_599_999L, false).activeWallpaperIndex, "HOURLY waits full hour")
    assertEquals(0, hourly.advanceRotationIfDue(10_000L + 3_600_000L, false).activeWallpaperIndex, "HOURLY rotates at 1 hour")

    // DAILY advances after 24 hours.
    val daily = wpBase.copy(wallpaperRotation = WallpaperRotation.DAILY, lastRotationMs = 10_000L)
    assertEquals(1, daily.advanceRotationIfDue(10_000L + 86_399_999L, false).activeWallpaperIndex, "DAILY waits full day")
    assertEquals(0, daily.advanceRotationIfDue(10_000L + 86_400_000L, false).activeWallpaperIndex, "DAILY rotates at 24 hours")

    // Fallback to scene preserves saved paths or switches cleanly.
    val fallback = wpBase.withFallbackToScene()
    assertEquals(WallpaperSource.SCENE, fallback.wallpaperSource, "Fallback switches source to SCENE")
    assertEquals(null, fallback.activeLocalWallpaperPath(), "Fallback returns null local path")

    // Removing last wallpaper switches back to native scene.
    val removedAll = wpBase.removeLocalWallpaper("/wp/one.jpg").removeLocalWallpaper("/wp/two.jpg")
    assertEquals(WallpaperSource.SCENE, removedAll.wallpaperSource, "Removing all wallpapers restores SCENE")
    assertTrue(removedAll.localWallpapers.isEmpty(), "Wallpaper list empty after removals")

    // 4. Dimming & glass opacity clamping.
    assertEquals(0, AppearanceState().withDimmingPercent(-10).dimmingPercent, "Dimming clamps min 0")
    assertEquals(70, AppearanceState().withDimmingPercent(99).dimmingPercent, "Dimming clamps max 70")
    assertEquals(20, AppearanceState().withGlassOpacityPercent(5).glassOpacityPercent, "Glass clamps min 20")
    assertEquals(95, AppearanceState().withGlassOpacityPercent(100).glassOpacityPercent, "Glass clamps max 95")

    // 5. Codec round-trip & corrupt/future schema safety.
    val complex = AppearanceState(
        scene = SceneTheme.BLUE_HOUR,
        autoDayNight = true,
        dayScene = SceneTheme.DAWN,
        nightScene = SceneTheme.MIDNIGHT,
        wallpaperSource = WallpaperSource.LOCAL_IMAGE,
        localWallpapers = listOf("/data/files/wallpapers/a\"1.jpg", "/data/files/wallpapers/b\\2.jpg"),
        activeWallpaperIndex = 1,
        wallpaperRotation = WallpaperRotation.HOURLY,
        lastRotationMs = 1_700_000_000_000L,
        dimmingPercent = 40,
        glassOpacityPercent = 80,
        accent = AccentColor.TWILIGHT_CYAN,
        focusIntensity = FocusIntensity.HIGH_CONTRAST,
        showAppLabels = false,
        showHeaderControls = false,
        motionEnabled = false
    )
    val encoded = AppearanceCodec.encode(complex)
    val decoded = AppearanceCodec.decode(encoded)
    assertEquals(complex, decoded, "AppearanceState round-trips losslessly through AppearanceCodec")
    assertEquals(null, AppearanceCodec.decode("{invalid"), "Malformed JSON returns null")
    assertEquals(null, AppearanceCodec.decode("""{"schemaVersion":99}"""), "Unsupported schema returns null")
    assertEquals(
        WallpaperSource.SCENE,
        AppearanceCodec.decode("""{"wallpaperSource":"local_image","localWallpapers":[]}""")?.wallpaperSource,
        "Empty localWallpapers forces SCENE fallback on decode"
    )

    println("PASS: $passed appearance assertions succeeded.")
}
