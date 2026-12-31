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
    // 1. Visibility filtering and accessibility labels.
    val rows = listOf(
        ControlRow(ControlActionId.NETWORK, "Network", "Ethernet", available = true),
        ControlRow(ControlActionId.INPUTS, "Inputs", "2", available = false),
        ControlRow(ControlActionId.DISPLAY, "Display", null, available = true),
        ControlRow(ControlActionId.LAUNCHER_SETTINGS, "Second Moon settings", null, available = true)
    )
    val visible = ControlCenterLogic.visibleRows(rows)
    assertEquals(3, visible.size, "Unavailable rows omitted without gaps")
    assertEquals("Network, Ethernet", visible[0].accessibilityLabel(), "Accessibility combines title and value")
    assertEquals("Display", visible[1].accessibilityLabel(), "Accessibility omits blank value")

    // 2. Focus stability on refresh and fallback when focused row disappears.
    assertEquals(
        ControlActionId.DISPLAY,
        ControlCenterLogic.resolveFocusAfterRefresh(ControlActionId.DISPLAY, 1, rows),
        "Focus stays on same row when still available"
    )
    val withoutDisplay = listOf(
        ControlRow(ControlActionId.NETWORK, "Network", "Wi-Fi", available = true),
        ControlRow(ControlActionId.LAUNCHER_SETTINGS, "Second Moon settings", null, available = true)
    )
    assertEquals(
        ControlActionId.LAUNCHER_SETTINGS,
        ControlCenterLogic.resolveFocusAfterRefresh(ControlActionId.DISPLAY, 1, withoutDisplay),
        "Disappearing focused row falls back to nearest surviving neighbor"
    )
    assertEquals(
        null,
        ControlCenterLogic.resolveFocusAfterRefresh(ControlActionId.NETWORK, 0, emptyList()),
        "Empty list yields null focus target"
    )

    // 3. TV input revalidation when unplugged mid-selection.
    val inputs = listOf(
        TvInputOption("hdmi/1", "HDMI 1"),
        TvInputOption("hdmi/2", "HDMI 2")
    )
    assertEquals(inputs[1], ControlCenterLogic.revalidateInput("hdmi/2", inputs), "Present input resolves")
    assertEquals(null, ControlCenterLogic.revalidateInput("hdmi/3", inputs), "Unplugged input returns null")

    // 4. StartupCoordinator: exactly-once cold entry and safe fallbacks.
    val catalogIds = setOf("com.media/.Main", "com.music/.Main")

    // Default Dock
    val cDock = StartupCoordinator()
    assertEquals(
        StartupDecision.StayOnDock,
        cDock.evaluate(StartupPreference(), isColdEntry = true, isInRecovery = false, catalogIds, emptySet(), emptySet(), false),
        "Default startup stays on dock"
    )

    // All apps once, then subsequent evaluation is a no-op
    val cAll = StartupCoordinator()
    assertEquals(
        StartupDecision.OpenAllApps,
        cAll.evaluate(StartupPreference(type = StartupTargetType.ALL_APPS), true, false, catalogIds, emptySet(), emptySet(), false),
        "All apps startup opens library on cold entry"
    )
    assertEquals(
        StartupDecision.StayOnDock,
        cAll.evaluate(StartupPreference(type = StartupTargetType.ALL_APPS), true, false, catalogIds, emptySet(), emptySet(), false),
        "Startup runs at most once per cold entry"
    )

    // Valid app target launches once
    val appPref = StartupPreference(type = StartupTargetType.APP, appComponentId = "com.media/.Main")
    val cApp = StartupCoordinator()
    assertEquals(
        StartupDecision.LaunchApp("com.media/.Main"),
        cApp.evaluate(appPref, true, false, catalogIds, emptySet(), emptySet(), false),
        "Valid unlocked visible app launches on cold entry"
    )

    // Suppressed on non-cold entry, recovery, or explicit suppress()
    val cWarm = StartupCoordinator()
    assertEquals(
        StartupDecision.StayOnDock,
        cWarm.evaluate(appPref, isColdEntry = false, isInRecovery = false, catalogIds, emptySet(), emptySet(), false),
        "Non-cold entry stays on dock"
    )
    val cRecovery = StartupCoordinator()
    assertEquals(
        StartupDecision.StayOnDock,
        cRecovery.evaluate(appPref, isColdEntry = true, isInRecovery = true, catalogIds, emptySet(), emptySet(), false),
        "Recovery mode suppresses automatic launch"
    )
    val cSuppressed = StartupCoordinator()
    cSuppressed.suppress()
    assertEquals(
        StartupDecision.StayOnDock,
        cSuppressed.evaluate(appPref, isColdEntry = true, isInRecovery = false, catalogIds, emptySet(), emptySet(), false),
        "Suppressed coordinator never launches"
    )

    // Missing, hidden, or locked app safely falls back to dock
    assertEquals(
        StartupDecision.StayOnDock,
        StartupCoordinator().evaluate(
            StartupPreference(type = StartupTargetType.APP, appComponentId = "com.missing/.Main"),
            true, false, catalogIds, emptySet(), emptySet(), false
        ),
        "Missing target falls back to dock"
    )
    assertEquals(
        StartupDecision.StayOnDock,
        StartupCoordinator().evaluate(
            appPref, true, false, catalogIds, hiddenApps = setOf("com.media/.Main"), lockedApps = emptySet(), hasPin = false
        ),
        "Hidden target falls back to dock"
    )
    assertEquals(
        StartupDecision.StayOnDock,
        StartupCoordinator().evaluate(
            appPref, true, false, catalogIds, hiddenApps = emptySet(), lockedApps = setOf("com.media/.Main"), hasPin = true
        ),
        "Locked target falls back to dock without launch loop"
    )
    assertEquals(
        StartupDecision.LaunchApp("com.media/.Main"),
        StartupCoordinator().evaluate(
            appPref, true, false, catalogIds, hiddenApps = emptySet(), lockedApps = setOf("com.media/.Main"), hasPin = false
        ),
        "Lock ID ignored when no PIN is configured"
    )

    // 5. StartupCodec round-trip & corrupt/future schema handling.
    val encoded = StartupCodec.encode(appPref)
    assertEquals(appPref, StartupCodec.decode(encoded), "StartupPreference round-trips losslessly")
    assertEquals(null, StartupCodec.decode("{bad"), "Malformed startup JSON returns null")
    assertEquals(null, StartupCodec.decode("""{"schemaVersion":99}"""), "Future startup schema returns null")
    assertEquals(
        StartupPreference(type = StartupTargetType.DOCK, appComponentId = null),
        StartupCodec.decode("""{"type":"app","appComponentId":null}"""),
        "App startup without componentId safely normalizes to Dock"
    )

    println("PASS: $passed control center assertions succeeded.")
}
