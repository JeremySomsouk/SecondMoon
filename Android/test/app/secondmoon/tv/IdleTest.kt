package app.secondmoon.tv

private var passed = 0

private fun assertTrue(condition: Boolean, message: String) {
    if (!condition) throw AssertionError("FAILED: $message")
    passed++
}

private fun assertFalse(condition: Boolean, message: String) {
    assertTrue(!condition, message)
}

private fun <T> assertEquals(expected: T, actual: T, message: String) {
    if (expected != actual) throw AssertionError("FAILED: $message (expected=$expected, actual=$actual)")
    passed++
}

fun main() {
    testIdleCodec()
    testIdleStateMachineTransitions()
    testWakeKeyConsumption()
    testAmbientSleepAndObscuredSuspension()
    testDisabledAndReducedMotion()
    testCorruptJsonRecoveryAllCodecs()
    testOfflineStartupSafety()
    testProcessDeathStateRestoration()
    testFailedUpdateAndCrashLoopSafety()
    println("PASS: $passed idle & resilience assertions succeeded.")
}

private fun testIdleCodec() {
    for (option in IdleTimeoutOption.values()) {
        val pref = IdlePreference(timeout = option)
        val encoded = IdleCodec.encode(pref)
        val decoded = IdleCodec.decode(encoded)
        assertEquals(pref, decoded, "IdleCodec round-trip for ${option.id}")
    }
    assertEquals(
        IdlePreference(timeout = IdleTimeoutOption.OFF),
        IdleCodec.decode("""{"schemaVersion":1,"timeout":"unknown_future_value"}"""),
        "IdleCodec falls back to OFF for unknown timeout id"
    )
    assertEquals(
        IdlePreference(timeout = IdleTimeoutOption.OFF),
        IdleCodec.decode("""{"schemaVersion":1}"""),
        "IdleCodec defaults missing timeout to OFF"
    )
    assertEquals(null, IdleCodec.decode(""), "IdleCodec rejects empty string")
    assertEquals(null, IdleCodec.decode("{truncated"), "IdleCodec rejects truncated JSON")
    assertEquals(null, IdleCodec.decode("garbage"), "IdleCodec rejects garbage")
    assertEquals(null, IdleCodec.decode("""{"schemaVersion":99,"timeout":"2m"}"""), "IdleCodec rejects future schema")
    assertEquals(null, IdleCodec.decode("""{"schemaVersion":0,"timeout":"2m"}"""), "IdleCodec rejects schema 0")
    assertEquals(null, IdleCodec.decode("""{"schemaVersion":"bad","timeout":"2m"}"""), "IdleCodec rejects non-numeric schema")
    assertEquals(null, IdleCodec.decode("""{"schemaVersion":1,"timeout":123}"""), "IdleCodec rejects non-string timeout")
    assertEquals(null, IdleCodec.decode(""""just a string""""), "IdleCodec rejects non-object root")
    val oversized = """{"schemaVersion":1,"timeout":"2m","pad":"${"x".repeat(5000)}"}"""
    assertEquals(null, IdleCodec.decode(oversized), "IdleCodec rejects oversized payload")
}

private fun testIdleStateMachineTransitions() {
    val t0 = 10_000L
    val machine = IdleStateMachine(initialTimeout = IdleTimeoutOption.TWO_MINUTES, initialMotionEnabled = true)

    // Before resume, machine is suspended and must not render or schedule timer.
    val initial = machine.snapshot(t0)
    assertEquals(IdlePhase.SUSPENDED, initial.phase, "Initial state is SUSPENDED before resume")
    assertFalse(initial.shouldRenderScene, "Suspended state does not render scene")
    assertFalse(initial.shouldScheduleTimer, "Suspended state does not schedule timer")

    // Resume + window focus activates scene and schedules idle timer.
    machine.onResume(t0)
    val active = machine.onWindowFocusChanged(true, t0)
    assertEquals(IdlePhase.ACTIVE, active.phase, "Resumed and focused state is ACTIVE")
    assertEquals(1f, active.uiAlpha, "Active UI alpha is 1.0")
    assertTrue(active.shouldRenderScene, "Active state renders scene when motion enabled")
    assertTrue(active.shouldScheduleTimer, "Active state schedules idle timer")
    assertEquals(120_000L, active.nextTimeoutDelayMs, "Full timeout delay scheduled")

    // User input before timeout resets the idle clock.
    val (moveAction, afterInput) = machine.onKeyEvent(KeyPhase.DOWN, keyCode = 21, nowMs = t0 + 90_000L)
    assertEquals(WakeAction.PASS_THROUGH, moveAction, "Active key press passes through")
    assertEquals(IdlePhase.ACTIVE, afterInput.phase, "Input keeps machine ACTIVE")
    assertEquals(120_000L, afterInput.nextTimeoutDelayMs, "Input resets remaining timeout")
    machine.onKeyEvent(KeyPhase.UP, keyCode = 21, nowMs = t0 + 90_100L)

    // Tick before new deadline stays active.
    val earlyTick = machine.onTimeoutTick(t0 + 150_000L)
    assertEquals(IdlePhase.ACTIVE, earlyTick.phase, "Early tick stays ACTIVE")
    assertEquals(60_000L, earlyTick.nextTimeoutDelayMs, "Remaining time updates accurately")

    // Tick at deadline enters IDLE, fades UI to 0, stops rendering and timer.
    val idleSnap = machine.onTimeoutTick(t0 + 210_000L)
    assertEquals(IdlePhase.IDLE, idleSnap.phase, "Timeout tick enters IDLE")
    assertEquals(0f, idleSnap.uiAlpha, "Idle fades UI alpha to 0")
    assertFalse(idleSnap.shouldRenderScene, "Idle stops scene rendering completely")
    assertFalse(idleSnap.shouldScheduleTimer, "Idle does not reschedule timer")
    assertEquals(IdleStateMachine.FADE_OUT_MS, idleSnap.fadeDurationMs, "Motion enabled uses fade-out duration")
}

private fun testWakeKeyConsumption() {
    val t0 = 5_000L
    val okKey = 23 // DPAD_CENTER
    val backKey = 4
    val machine = IdleStateMachine(initialTimeout = IdleTimeoutOption.TWO_MINUTES, initialMotionEnabled = true)
    machine.onResume(t0)
    machine.onWindowFocusChanged(true, t0)
    machine.onTimeoutTick(t0 + 120_000L)
    assertTrue(machine.isInIdle(), "Machine enters idle for wake test")

    // First DPAD_CENTER DOWN wakes and is consumed.
    val (downAction, wokeSnap) = machine.onKeyEvent(KeyPhase.DOWN, okKey, t0 + 125_000L)
    assertEquals(WakeAction.CONSUME_WAKE, downAction, "Wake DPAD_CENTER DOWN is consumed")
    assertEquals(IdlePhase.ACTIVE, wokeSnap.phase, "Wake restores ACTIVE phase")
    assertEquals(1f, wokeSnap.uiAlpha, "Wake restores UI alpha to 1")
    assertTrue(wokeSnap.shouldRenderScene, "Wake resumes scene rendering")
    assertTrue(wokeSnap.shouldScheduleTimer, "Wake restarts idle timer")
    assertEquals(IdleStateMachine.FADE_IN_MS, wokeSnap.fadeDurationMs, "Wake uses fade-in duration")

    // Held repeat DOWN of the same wake key stays consumed.
    val (repeatAction, _) = machine.onKeyEvent(KeyPhase.DOWN, okKey, t0 + 125_300L)
    assertEquals(WakeAction.CONSUME_WAKE, repeatAction, "Held wake key repeat DOWN is consumed")

    // Matching UP of the wake key is also consumed so tile is never activated.
    val (upAction, _) = machine.onKeyEvent(KeyPhase.UP, okKey, t0 + 125_500L)
    assertEquals(WakeAction.CONSUME_WAKE, upAction, "Matching wake DPAD_CENTER UP is consumed")

    // Subsequent intentional DPAD_CENTER DOWN + UP pass through normally.
    val (nextDown, _) = machine.onKeyEvent(KeyPhase.DOWN, okKey, t0 + 126_000L)
    val (nextUp, _) = machine.onKeyEvent(KeyPhase.UP, okKey, t0 + 126_100L)
    assertEquals(WakeAction.PASS_THROUGH, nextDown, "Second DPAD_CENTER DOWN passes through")
    assertEquals(WakeAction.PASS_THROUGH, nextUp, "Second DPAD_CENTER UP passes through")

    // Back key wakes and is consumed without closing panels or exiting.
    machine.onTimeoutTick(t0 + 250_000L)
    val (backDown, _) = machine.onKeyEvent(KeyPhase.DOWN, backKey, t0 + 255_000L)
    val (backUp, _) = machine.onKeyEvent(KeyPhase.UP, backKey, t0 + 255_100L)
    assertEquals(WakeAction.CONSUME_WAKE, backDown, "Wake Back DOWN is consumed")
    assertEquals(WakeAction.CONSUME_WAKE, backUp, "Wake Back UP is consumed")

    // System keys (e.g., volume/power) never swallow wake state incorrectly.
    machine.onTimeoutTick(t0 + 400_000L)
    val (sysAction, stillIdle) = machine.onKeyEvent(KeyPhase.DOWN, keyCode = 24, nowMs = t0 + 405_000L, isSystemKey = true)
    assertEquals(WakeAction.PASS_THROUGH, sysAction, "System key passes through")
    assertEquals(IdlePhase.IDLE, stillIdle.phase, "System key leaves idle intact")

    // Pointer/touch interaction wakes and consumes.
    val (touchAction, touchWoke) = machine.onUserInteraction(t0 + 410_000L)
    assertEquals(WakeAction.CONSUME_WAKE, touchAction, "Touch/pointer wakes and consumes")
    assertEquals(IdlePhase.ACTIVE, touchWoke.phase, "Touch/pointer restores ACTIVE")
}

private fun testAmbientSleepAndObscuredSuspension() {
    val t0 = 1_000L
    val machine = IdleStateMachine(initialTimeout = IdleTimeoutOption.FIVE_MINUTES, initialMotionEnabled = true)
    machine.onResume(t0, interactive = true)
    machine.onWindowFocusChanged(true, t0)

    // Dreaming (Ambient Mode) suspends rendering and timer.
    val dreamStart = machine.onDreamingStarted(t0 + 10_000L)
    assertEquals(IdlePhase.SUSPENDED, dreamStart.phase, "Dreaming suspends state")
    assertFalse(dreamStart.shouldRenderScene, "Dreaming stops rendering")
    assertFalse(dreamStart.shouldScheduleTimer, "Dreaming cancels idle timer")
    assertEquals(1f, dreamStart.uiAlpha, "Dreaming leaves UI alpha restored on return")

    val dreamEnd = machine.onDreamingStopped(t0 + 40_000L)
    assertEquals(IdlePhase.ACTIVE, dreamEnd.phase, "Stopping dream resumes ACTIVE")
    assertTrue(dreamEnd.shouldRenderScene, "Stopping dream resumes rendering")
    assertTrue(dreamEnd.shouldScheduleTimer, "Stopping dream restarts timer")
    assertEquals(300_000L, dreamEnd.nextTimeoutDelayMs, "Timer resets cleanly after dream")

    // Screen off suspends rendering and clears any consumed wake keys.
    machine.onTimeoutTick(t0 + 400_000L)
    machine.onKeyEvent(KeyPhase.DOWN, keyCode = 23, nowMs = t0 + 405_000L) // pending UP
    val off = machine.onScreenOff(t0 + 405_050L)
    assertEquals(IdlePhase.SUSPENDED, off.phase, "Screen off suspends")
    assertFalse(off.shouldRenderScene, "Screen off stops rendering")
    assertFalse(off.shouldScheduleTimer, "Screen off cancels timer")

    machine.onScreenOn(t0 + 450_000L)
    val (afterSleepUp, _) = machine.onKeyEvent(KeyPhase.UP, keyCode = 23, nowMs = t0 + 450_100L)
    assertEquals(WakeAction.PASS_THROUGH, afterSleepUp, "Dropped wake UP cleared across screen off")

    // Resuming while non-interactive stays suspended.
    machine.onPause(t0 + 500_000L)
    val nonInteractive = machine.onResume(t0 + 510_000L, interactive = false)
    assertEquals(IdlePhase.SUSPENDED, nonInteractive.phase, "Non-interactive resume stays suspended")
    assertFalse(nonInteractive.shouldRenderScene, "Non-interactive resume does not render")

    // Interactive resume + focus + obscured overlay stops scene rendering.
    machine.onResume(t0 + 520_000L, interactive = true)
    machine.onWindowFocusChanged(true, t0 + 520_000L)
    val obscured = machine.setObscured(true, t0 + 521_000L)
    assertEquals(IdlePhase.ACTIVE, obscured.phase, "Obscured overlay stays ACTIVE for focus")
    assertFalse(obscured.shouldRenderScene, "Obscured overlay stops scene rendering")
    val unobscured = machine.setObscured(false, t0 + 525_000L)
    assertTrue(unobscured.shouldRenderScene, "Closing overlay resumes scene rendering")

    // onStop clears focus and suspends completely.
    val stopped = machine.onStop(t0 + 530_000L)
    assertEquals(IdlePhase.SUSPENDED, stopped.phase, "onStop suspends")
    assertFalse(stopped.shouldRenderScene, "onStop stops rendering")
    assertFalse(stopped.shouldScheduleTimer, "onStop cancels timer")
}

private fun testDisabledAndReducedMotion() {
    val t0 = 2_000L
    val disabled = IdleStateMachine(initialTimeout = IdleTimeoutOption.OFF, initialMotionEnabled = true)
    disabled.onResume(t0)
    disabled.onWindowFocusChanged(true, t0)
    val afterLongWait = disabled.onTimeoutTick(t0 + 10_000_000L)
    assertEquals(IdlePhase.ACTIVE, afterLongWait.phase, "Disabled OLED idle never enters IDLE")
    assertFalse(afterLongWait.shouldScheduleTimer, "Disabled OLED idle schedules no timer")
    assertEquals(1f, afterLongWait.uiAlpha, "Disabled OLED idle keeps UI alpha 1")

    // Motion disabled -> instant transition (0ms fade duration) and no scene rendering.
    val staticMachine = IdleStateMachine(initialTimeout = IdleTimeoutOption.TEN_MINUTES, initialMotionEnabled = false)
    staticMachine.onResume(t0)
    val activeStatic = staticMachine.onWindowFocusChanged(true, t0)
    assertFalse(activeStatic.shouldRenderScene, "Motion off keeps scene static")
    assertEquals(0L, activeStatic.fadeDurationMs, "Motion off uses instant transition")

    val idleStatic = staticMachine.onTimeoutTick(t0 + 600_000L)
    assertEquals(IdlePhase.IDLE, idleStatic.phase, "Motion off still enters IDLE after timeout")
    assertEquals(0f, idleStatic.uiAlpha, "Motion off snaps alpha to 0")
    assertEquals(0L, idleStatic.fadeDurationMs, "Motion off uses 0ms fade out")

    val (_, wakeStatic) = staticMachine.onKeyEvent(KeyPhase.DOWN, keyCode = 23, nowMs = t0 + 605_000L)
    assertEquals(IdlePhase.ACTIVE, wakeStatic.phase, "Motion off wakes to ACTIVE")
    assertEquals(1f, wakeStatic.uiAlpha, "Motion off snaps alpha to 1")
    assertEquals(0L, wakeStatic.fadeDurationMs, "Motion off uses 0ms fade in")
}

private fun testCorruptJsonRecoveryAllCodecs() {
    val garbageInputs = listOf(
        "",
        "   ",
        "{",
        "{truncated",
        "not json at all",
        "[]",
        "123",
        "true",
        "null",
        """"string"""",
        """{"schemaVersion":99}""",
        """{"schemaVersion":-1}"""
    )

    for (raw in garbageInputs) {
        assertEquals(null, LayoutCodec.decode(raw), "LayoutCodec rejects corrupt input: $raw")
        assertEquals(null, PrivacyCodec.decode(raw), "PrivacyCodec rejects corrupt input: $raw")
        assertEquals(null, AppearanceCodec.decode(raw), "AppearanceCodec rejects corrupt input: $raw")
        assertEquals(null, RecoveryCodec.decode(raw), "RecoveryCodec rejects corrupt input: $raw")
        assertEquals(null, StartupCodec.decode(raw), "StartupCodec rejects corrupt input: $raw")
        assertEquals(null, IdleCodec.decode(raw), "IdleCodec rejects corrupt input: $raw")
    }

    // Non-numeric schemaVersion is safely defaulted by legacy codecs and rejected by IdleCodec.
    val wrongSchema = """{"schemaVersion":"wrong"}"""
    assertEquals(1, LayoutCodec.decode(wrongSchema)?.schemaVersion, "LayoutCodec defaults non-numeric schema safely")
    assertEquals(1, PrivacyCodec.decode(wrongSchema)?.schemaVersion, "PrivacyCodec defaults non-numeric schema safely")
    assertEquals(1, AppearanceCodec.decode(wrongSchema)?.schemaVersion, "AppearanceCodec defaults non-numeric schema safely")
    assertEquals(1, RecoveryCodec.decode(wrongSchema)?.schemaVersion, "RecoveryCodec defaults non-numeric schema safely")
    assertEquals(1, StartupCodec.decode(wrongSchema)?.schemaVersion, "StartupCodec defaults non-numeric schema safely")
    assertEquals(null, IdleCodec.decode(wrongSchema), "IdleCodec rejects non-numeric schema")

    // Wrong field types and out-of-range values gracefully sanitized without throwing.
    val weirdLayout = LayoutCodec.decode(
        """{"schemaVersion":1,"pinnedApps":[123,"com.a/.Main",null],"dockCapacity":999,"gridDensity":"BOGUS","allAppsSort":42,"folders":[{"id":"","name":"Bad"},{"id":"f1","name":"Good","apps":["com.a/.Main",99]}],"launchHistory":{"com.a/.Main":{"count":-5,"lastLaunchedAt":-10}}}"""
    )
    assertTrue(weirdLayout != null, "LayoutCodec salvages valid subset from weird field types")
    assertEquals(listOf("com.a/.Main"), weirdLayout!!.pinnedApps, "LayoutCodec drops non-string pins")
    assertEquals(LayoutState.MAX_DOCK_CAPACITY, weirdLayout.dockCapacity, "LayoutCodec clamps oversized dock capacity")
    assertEquals(GridDensity.STANDARD, weirdLayout.gridDensity, "LayoutCodec defaults unknown grid density")
    assertEquals(1, weirdLayout.folders.size, "LayoutCodec drops invalid blank-id folder")
    assertTrue(weirdLayout.launchHistory.isEmpty(), "LayoutCodec drops negative-only launch stats")

    val weirdPrivacy = PrivacyCodec.decode(
        """{"schemaVersion":1,"credential":{"saltHex":"","hashHex":"abc","iterations":1000}}"""
    )
    assertEquals(null, weirdPrivacy, "PrivacyCodec rejects empty salt credential")

    val missingCredPrivacy = PrivacyCodec.decode(
        """{"schemaVersion":1,"credential":null,"lockedApps":["com.secret/.Main"],"layoutLocked":true,"settingsLocked":true}"""
    )
    assertTrue(missingCredPrivacy != null, "PrivacyCodec decodes null credential safely")
    assertTrue(missingCredPrivacy!!.lockedApps.isEmpty(), "PrivacyCodec refuses locks without credential")
    assertFalse(missingCredPrivacy.layoutLocked, "PrivacyCodec clears layoutLocked without credential")
    assertFalse(missingCredPrivacy.settingsLocked, "PrivacyCodec clears settingsLocked without credential")

    val weirdAppearance = AppearanceCodec.decode(
        """{"schemaVersion":1,"scene":"invalid","wallpaperSource":"local_image","localWallpapers":[],"activeWallpaperIndex":99,"dimmingPercent":500,"glassOpacityPercent":-20,"accent":"neon","focusIntensity":"extreme"}"""
    )
    assertTrue(weirdAppearance != null, "AppearanceCodec salvages out-of-range fields")
    assertEquals(SceneTheme.ECLIPSE, weirdAppearance!!.scene, "AppearanceCodec defaults unknown scene")
    assertEquals(WallpaperSource.SCENE, weirdAppearance.wallpaperSource, "AppearanceCodec falls back when no local wallpapers")
    assertEquals(AppearanceState.MAX_DIMMING_PERCENT, weirdAppearance.dimmingPercent, "AppearanceCodec clamps dimming max")
    assertEquals(AppearanceState.MIN_GLASS_OPACITY_PERCENT, weirdAppearance.glassOpacityPercent, "AppearanceCodec clamps glass opacity min")

    val weirdStartup = StartupCodec.decode(
        """{"schemaVersion":1,"type":"app","appComponentId":""}"""
    )
    assertEquals(StartupTargetType.DOCK, weirdStartup?.type, "StartupCodec falls back to Dock when app id blank")
    assertEquals(null, weirdStartup?.appComponentId, "StartupCodec clears blank app id")

    val weirdRecovery = RecoveryCodec.decode(
        """{"schemaVersion":1,"consecutiveFailures":-3,"lastFailureEpochMs":-99,"recoveryActive":"yes","lastKnownGoodEpochMs":-1}"""
    )
    assertTrue(weirdRecovery != null, "RecoveryCodec salvages invalid field types")
    assertEquals(0, weirdRecovery!!.consecutiveFailures, "RecoveryCodec clamps negative failures")
    assertEquals(0L, weirdRecovery.lastFailureEpochMs, "RecoveryCodec clamps negative failure timestamp")
    assertFalse(weirdRecovery.recoveryActive, "RecoveryCodec defaults non-boolean recoveryActive to false")
}

private fun testOfflineStartupSafety() {
    // Offline status never breaks Control Center row availability or focus resolution.
    val rows = listOf(
        ControlRow(ControlActionId.NETWORK, "Network", NetworkStatus.OFFLINE.label, available = true),
        ControlRow(ControlActionId.UPDATES, "Updates", "Check for updates", available = true),
        ControlRow(ControlActionId.LAUNCHER_SETTINGS, "Second Moon settings", available = true),
        ControlRow(ControlActionId.INPUTS, "Inputs", available = false)
    )
    val visible = ControlCenterLogic.visibleRows(rows)
    assertEquals(3, visible.size, "Offline hides only unavailable actions")
    assertEquals("Network, Offline", visible.first().accessibilityLabel(), "Offline label exposed cleanly")
    assertEquals(
        ControlActionId.UPDATES,
        ControlCenterLogic.resolveFocusAfterRefresh(ControlActionId.INPUTS, 1, rows),
        "Focus falls back safely when selected row disappears offline"
    )

    // Startup coordinator stays usable offline and never launches missing/hidden/locked targets.
    val missingCoord = StartupCoordinator()
    val missingDecision = missingCoord.evaluate(
        preference = StartupPreference(type = StartupTargetType.APP, appComponentId = "com.gone/.Main"),
        isColdEntry = true,
        isInRecovery = false,
        catalogIds = setOf("com.local/.Main"),
        hiddenApps = emptySet(),
        lockedApps = emptySet(),
        hasPin = false
    )
    assertEquals(StartupDecision.StayOnDock, missingDecision, "Missing startup app falls back to Dock")
    assertTrue(missingCoord.isConsumed(), "Startup evaluation runs once")

    val lockedCoord = StartupCoordinator()
    val lockedDecision = lockedCoord.evaluate(
        preference = StartupPreference(type = StartupTargetType.APP, appComponentId = "com.local/.Main"),
        isColdEntry = true,
        isInRecovery = false,
        catalogIds = setOf("com.local/.Main"),
        hiddenApps = emptySet(),
        lockedApps = setOf("com.local/.Main"),
        hasPin = true
    )
    assertEquals(StartupDecision.StayOnDock, lockedDecision, "Locked startup app stays on Dock without relaunch loop")

    val recoveryCoord = StartupCoordinator()
    val recoveryDecision = recoveryCoord.evaluate(
        preference = StartupPreference(type = StartupTargetType.ALL_APPS),
        isColdEntry = true,
        isInRecovery = true,
        catalogIds = setOf("com.local/.Main"),
        hiddenApps = emptySet(),
        lockedApps = emptySet(),
        hasPin = false
    )
    assertEquals(StartupDecision.StayOnDock, recoveryDecision, "Recovery suppresses automatic startup redirect")
}

private fun testProcessDeathStateRestoration() {
    val savedLayout = LayoutState(
        initialized = true,
        pinnedApps = listOf("com.media/.Main", "com.music/.Main"),
        dockCapacity = 6,
        gridDensity = GridDensity.COMPACT,
        allAppsOrder = listOf("com.music/.Main", "com.media/.Main", "com.games/.Main"),
        allAppsSort = SortMode.MANUAL,
        hiddenApps = setOf("com.hidden/.Main"),
        folders = listOf(AppFolder("f1", "Watch", listOf("com.media/.Main"), SortMode.MANUAL)),
        customLabels = mapOf("com.media/.Main" to "Cinema"),
        includeSideloaded = true,
        launchHistory = mapOf("com.media/.Main" to LaunchStats(count = 7, lastLaunchedAt = 123456L))
    )
    val restoredLayout = LayoutCodec.decode(LayoutCodec.encode(savedLayout))
    assertEquals(savedLayout, restoredLayout, "Layout survives process death round-trip")

    val savedAppearance = AppearanceState(
        scene = SceneTheme.BLUE_HOUR,
        autoDayNight = true,
        dayScene = SceneTheme.DAWN,
        nightScene = SceneTheme.MIDNIGHT,
        dimmingPercent = 25,
        glassOpacityPercent = 70,
        accent = AccentColor.TWILIGHT_CYAN,
        focusIntensity = FocusIntensity.HIGH_CONTRAST,
        motionEnabled = false
    )
    assertEquals(savedAppearance, AppearanceCodec.decode(AppearanceCodec.encode(savedAppearance)), "Appearance survives process death round-trip")

    val savedStartup = StartupPreference(type = StartupTargetType.APP, appComponentId = "com.media/.Main")
    assertEquals(savedStartup, StartupCodec.decode(StartupCodec.encode(savedStartup)), "Startup preference survives process death")

    // Process recreation (isColdEntry = false) never re-runs automatic startup launch.
    val recreatedCoord = StartupCoordinator()
    val recreatedDecision = recreatedCoord.evaluate(
        preference = savedStartup,
        isColdEntry = false,
        isInRecovery = false,
        catalogIds = setOf("com.media/.Main"),
        hiddenApps = emptySet(),
        lockedApps = emptySet(),
        hasPin = false
    )
    assertEquals(StartupDecision.StayOnDock, recreatedDecision, "Recreated activity does not repeat startup launch")

    // Resolved dock drops missing pinned app while preserving saved pin for transient upgrades.
    val catalog = listOf(
        CatalogEntry("com.music/.Main", "com.music", "com.music.Main", "Music", isTvActivity = true, mayRequireTouch = false, isGame = false, firstInstallTime = 1L),
        CatalogEntry("com.games/.Main", "com.games", "com.games.Main", "Games", isTvActivity = true, mayRequireTouch = false, isGame = true, firstInstallTime = 2L)
    )
    val resolvedDock = savedLayout.resolvedDock(catalog).map { it.id }
    assertEquals(listOf("com.music/.Main"), resolvedDock, "Resolved dock keeps surviving pinned app after process death")
    assertEquals(listOf("com.media/.Main", "com.music/.Main"), savedLayout.pinnedApps, "Saved pins preserved through transient missing app")
}

private fun testFailedUpdateAndCrashLoopSafety() {
    val lkgLayout = LayoutState(initialized = true, pinnedApps = listOf("com.safe/.Main"))
    val lkgAppearance = AppearanceState(scene = SceneTheme.ECLIPSE, motionEnabled = true, dimmingPercent = 10)
    val lkgStartup = StartupPreference(type = StartupTargetType.DOCK)
    val lkg = ConfigSnapshot(
        layoutJson = LayoutCodec.encode(lkgLayout),
        appearanceJson = AppearanceCodec.encode(lkgAppearance),
        startupJson = StartupCodec.encode(lkgStartup)
    )

    // Simulated failed update leaves corrupted current config files -> rollback restores LKG cleanly.
    val plan = RecoveryLogic.computeRollback(
        current = ConfigSnapshot(
            layoutJson = "{corrupted-after-update",
            appearanceJson = "{corrupted-after-update",
            startupJson = "{corrupted-after-update"
        ),
        lastKnownGood = lkg
    )
    assertFalse(plan.preservedCurrentLayout, "Corrupt layout after failed update triggers recovery")
    assertEquals(lkgLayout, plan.layoutOverride, "Rollback restores last known good layout")
    assertEquals(lkgAppearance, plan.appearance, "Rollback restores last known good appearance")
    assertEquals(lkgStartup, plan.startup, "Rollback restores last known good startup")

    // Crash loop triggers recovery after threshold, while a healthy start clears it.
    var rec = RecoveryState()
    val base = 1_000_000L
    rec = RecoveryLogic.onProcessStart(rec, base)
    rec = RecoveryLogic.onUncaughtCrash(rec, base + 1_000L, "UpdateInstallCrash")
    rec = RecoveryLogic.onProcessStart(rec, base + 2_000L)
    rec = RecoveryLogic.onUncaughtCrash(rec, base + 3_000L, "UpdateInstallCrash")
    assertFalse(rec.recoveryActive, "Two crashes stay below threshold")
    rec = RecoveryLogic.onProcessStart(rec, base + 4_000L)
    rec = RecoveryLogic.onUncaughtCrash(rec, base + 5_000L, "UpdateInstallCrash")
    assertTrue(rec.recoveryActive, "Third crash enters safe recovery")

    val recovered = RecoveryLogic.onStartupHealthy(rec, base + 20_000L)
    assertFalse(recovered.recoveryActive, "Healthy startup exits recovery")
    assertEquals(0, recovered.consecutiveFailures, "Healthy startup clears crash count")
}
