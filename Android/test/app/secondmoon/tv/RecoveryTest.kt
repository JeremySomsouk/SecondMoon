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
    assertTrue(HomeSelectionLogic.shouldOfferHome(false, false, StartupTargetType.DOCK), "Offer on first dock launch")
    assertTrue(!HomeSelectionLogic.shouldOfferHome(true, false, StartupTargetType.DOCK), "Respect dismissal")
    assertTrue(!HomeSelectionLogic.shouldOfferHome(false, true, StartupTargetType.DOCK), "Skip Home intents")
    assertTrue(!HomeSelectionLogic.shouldOfferHome(false, false, StartupTargetType.APP), "Skip automatic app launches")
    assertTrue(!HomeSelectionLogic.shouldOfferHome(false, false, StartupTargetType.ALL_APPS), "Skip library startup")

    // 1. HomeSelectionLogic: role request, Home settings fallback, and restricted preview.
    val api34RoleAvailable = HomeEnvironment(
        sdkInt = 34,
        isRoleAvailable = true,
        isRoleHeld = false,
        isResolvedDefaultHome = false,
        hasHomeSettings = true,
        hasSystemSettings = true
    )
    assertEquals(
        SelectHomeAction.RequestHomeRole,
        HomeSelectionLogic.planSelectHome(api34RoleAvailable),
        "API 29+ with available Home role requests ROLE_HOME"
    )
    assertEquals("Preview", HomeSelectionLogic.statusLabel(api34RoleAvailable), "Selectable preview status")

    val api34RoleUnavailable = api34RoleAvailable.copy(isRoleAvailable = false)
    assertEquals(
        SelectHomeAction.OpenHomeSettings(alreadyDefault = false),
        HomeSelectionLogic.planSelectHome(api34RoleUnavailable),
        "API 29+ without role falls back to Home settings"
    )

    val api28WithSettings = HomeEnvironment(
        sdkInt = 28,
        isRoleAvailable = false,
        isRoleHeld = false,
        isResolvedDefaultHome = false,
        hasHomeSettings = true,
        hasSystemSettings = true
    )
    assertEquals(
        SelectHomeAction.OpenHomeSettings(alreadyDefault = false),
        HomeSelectionLogic.planSelectHome(api28WithSettings),
        "API 28 uses Home settings fallback"
    )

    val alreadyDefault = api34RoleAvailable.copy(isRoleHeld = true, isResolvedDefaultHome = true)
    assertEquals(
        SelectHomeAction.OpenHomeSettings(alreadyDefault = true),
        HomeSelectionLogic.planSelectHome(alreadyDefault),
        "Already default opens Home settings to switch back"
    )
    assertEquals("Active", HomeSelectionLogic.statusLabel(alreadyDefault), "Active default Home status")

    val restricted = HomeEnvironment(
        sdkInt = 34,
        isRoleAvailable = false,
        isRoleHeld = false,
        isResolvedDefaultHome = false,
        hasHomeSettings = false,
        hasSystemSettings = true
    )
    assertTrue(
        HomeSelectionLogic.planSelectHome(restricted) is SelectHomeAction.KeepPreviewWithLimitation,
        "Restricted firmware keeps standalone preview with explanation"
    )
    assertEquals("Preview only", HomeSelectionLogic.statusLabel(restricted), "Restricted preview status")

    // Restore original Home fallback chain.
    assertEquals(
        RestoreHomeAction.OpenHomeSettings,
        HomeSelectionLogic.planRestoreOriginalHome(api34RoleAvailable),
        "Restore prefers Home settings"
    )
    assertEquals(
        RestoreHomeAction.OpenSystemSettings,
        HomeSelectionLogic.planRestoreOriginalHome(restricted),
        "Restore falls back to Android TV settings"
    )
    assertEquals(
        RestoreHomeAction.ShowManualGuidance,
        HomeSelectionLogic.planRestoreOriginalHome(restricted.copy(hasSystemSettings = false)),
        "Restore shows manual guidance when neither settings screen resolves"
    )

    // 2. Crash-loop detector: 3 interrupted starts within window enter recovery.
    var s = RecoveryState()
    val t0 = 1_000_000L
    s = RecoveryLogic.onProcessStart(s, t0)
    assertEquals(false, s.recoveryActive, "First start is not in recovery")
    assertEquals(0, s.consecutiveFailures, "First start has zero prior failures")
    assertEquals(t0, s.pendingStartEpochMs, "First start records pending marker")

    s = RecoveryLogic.onProcessStart(s, t0 + 2_000L)
    assertEquals(1, s.consecutiveFailures, "Second start after interrupted first counts 1 failure")
    assertEquals(false, s.recoveryActive, "1 failure does not trigger recovery")

    s = RecoveryLogic.onProcessStart(s, t0 + 4_000L)
    assertEquals(2, s.consecutiveFailures, "Third start after interrupted second counts 2 failures")
    assertEquals(false, s.recoveryActive, "2 failures do not trigger recovery")

    s = RecoveryLogic.onProcessStart(s, t0 + 6_000L)
    assertEquals(3, s.consecutiveFailures, "Fourth start after interrupted third counts 3 failures")
    assertEquals(true, s.recoveryActive, "3 failures within window trigger recovery")
    assertEquals(null, s.pendingStartEpochMs, "Recovery clears pending marker")

    // Staying in recovery keeps pending null.
    s = RecoveryLogic.onProcessStart(s, t0 + 7_000L)
    assertEquals(true, s.recoveryActive, "Recovery remains active until cleared")
    assertEquals(null, s.pendingStartEpochMs, "Pending marker stays null while in recovery")

    // 3. Failure window reset: failures far apart reset the streak.
    var w = RecoveryState()
    w = RecoveryLogic.onProcessStart(w, t0)
    w = RecoveryLogic.onProcessStart(w, t0 + 2_000L) // failure 1
    assertEquals(1, w.consecutiveFailures, "Initial failure recorded")
    w = RecoveryLogic.onProcessStart(w, t0 + 2_000L + RecoveryLogic.FAILURE_WINDOW_MS + 5_000L)
    assertEquals(1, w.consecutiveFailures, "Failure outside window resets count to 1")
    assertEquals(false, w.recoveryActive, "Failure outside window does not trigger recovery")

    // 4. Uncaught crash does not double-count on next onProcessStart.
    var c = RecoveryState()
    c = RecoveryLogic.onProcessStart(c, t0)
    c = RecoveryLogic.onUncaughtCrash(c, t0 + 500L, "IllegalStateException")
    assertEquals(1, c.consecutiveFailures, "Uncaught crash increments count once")
    assertEquals(null, c.pendingStartEpochMs, "Uncaught crash clears pending marker")
    assertEquals("IllegalStateException", c.lastFailureReason, "Uncaught crash stores reason")
    c = RecoveryLogic.onProcessStart(c, t0 + 1_500L)
    assertEquals(1, c.consecutiveFailures, "Next start after uncaught crash does not double-count")

    c = RecoveryLogic.onUncaughtCrash(c, t0 + 2_000L, "NullPointerException")
    c = RecoveryLogic.onProcessStart(c, t0 + 3_000L)
    c = RecoveryLogic.onUncaughtCrash(c, t0 + 3_500L, "OutOfMemoryError")
    assertEquals(3, c.consecutiveFailures, "Three uncaught crashes reach threshold")
    assertEquals(true, c.recoveryActive, "Three uncaught crashes trigger recovery")
    assertEquals("OutOfMemoryError", c.lastFailureReason, "Latest crash reason preserved")

    // 5. Healthy startup, normal exit, and exitRecovery.
    val healthy = RecoveryLogic.onStartupHealthy(c, t0 + 10_000L)
    assertEquals(false, healthy.recoveryActive, "Healthy startup clears recovery")
    assertEquals(0, healthy.consecutiveFailures, "Healthy startup resets failures")
    assertEquals(null, healthy.pendingStartEpochMs, "Healthy startup clears pending marker")
    assertEquals(t0 + 10_000L, healthy.lastKnownGoodEpochMs, "Healthy startup updates LKG timestamp")

    val normalStart = RecoveryLogic.onProcessStart(healthy, t0 + 20_000L)
    val normalExit = RecoveryLogic.onNormalExit(normalStart)
    assertEquals(null, normalExit.pendingStartEpochMs, "Normal exit clears pending marker")
    assertEquals(0, normalExit.consecutiveFailures, "Normal exit does not count as failure")

    val exited = RecoveryLogic.exitRecovery(c)
    assertEquals(false, exited.recoveryActive, "exitRecovery clears recovery flag")
    assertEquals(0, exited.consecutiveFailures, "exitRecovery resets failure count")
    assertEquals(null, exited.lastFailureReason, "exitRecovery clears failure reason")

    // 6. RecoveryCodec round-trip & corrupt/future schema rejection.
    val sampleState = RecoveryState(
        pendingStartEpochMs = 12345L,
        consecutiveFailures = 2,
        lastFailureEpochMs = 12300L,
        recoveryActive = false,
        lastFailureReason = "Bad \"state\"\nline",
        lastKnownGoodEpochMs = 999L
    )
    assertEquals(sampleState, RecoveryCodec.decode(RecoveryCodec.encode(sampleState)), "RecoveryCodec round-trips")
    assertEquals(null, RecoveryCodec.decode("{corrupt"), "Corrupt recovery JSON returns null")
    assertEquals(null, RecoveryCodec.decode("""{"schemaVersion":99}"""), "Future recovery schema returns null")

    // 7. Rollback preserves valid current layout while restoring LKG appearance & startup.
    val currentLayout = LayoutState(
        pinnedApps = listOf("com.one/.Main", "com.two/.Main"),
        hiddenApps = setOf("com.hidden/.Main"),
        customLabels = mapOf("com.one/.Main" to "Custom One")
    )
    val lkgLayout = LayoutState(pinnedApps = listOf("com.old/.Main"))
    val lkgAppearance = AppearanceState(scene = SceneTheme.MIDNIGHT, motionEnabled = false, dimmingPercent = 35)
    val lkgStartup = StartupPreference(type = StartupTargetType.ALL_APPS)

    val rollbackPreserve = RecoveryLogic.computeRollback(
        current = ConfigSnapshot(
            layoutJson = LayoutCodec.encode(currentLayout),
            appearanceJson = "{bad",
            startupJson = StartupCodec.encode(StartupPreference(type = StartupTargetType.APP, appComponentId = "com.crash/.Main"))
        ),
        lastKnownGood = ConfigSnapshot(
            layoutJson = LayoutCodec.encode(lkgLayout),
            appearanceJson = AppearanceCodec.encode(lkgAppearance),
            startupJson = StartupCodec.encode(lkgStartup)
        )
    )
    assertEquals(true, rollbackPreserve.preservedCurrentLayout, "Valid current layout is preserved")
    assertEquals(null, rollbackPreserve.layoutOverride, "No layout override when current layout is valid")
    assertEquals(true, rollbackPreserve.restoredAppearanceFromSnapshot, "Appearance restored from LKG")
    assertEquals(lkgAppearance, rollbackPreserve.appearance, "Restored appearance matches LKG")
    assertEquals(lkgStartup, rollbackPreserve.startup, "Restored startup matches LKG")

    // 8. Rollback recovers damaged current layout from LKG.
    val rollbackCorruptLayout = RecoveryLogic.computeRollback(
        current = ConfigSnapshot(layoutJson = "{corrupt", appearanceJson = null, startupJson = null),
        lastKnownGood = ConfigSnapshot(
            layoutJson = LayoutCodec.encode(lkgLayout),
            appearanceJson = null,
            startupJson = null
        )
    )
    assertEquals(false, rollbackCorruptLayout.preservedCurrentLayout, "Corrupt current layout flagged")
    assertEquals(lkgLayout, rollbackCorruptLayout.layoutOverride, "Damaged layout recovered from LKG")
    assertEquals(false, rollbackCorruptLayout.restoredAppearanceFromSnapshot, "No LKG appearance uses defaults")
    assertEquals(AppearanceState(motionEnabled = false), rollbackCorruptLayout.appearance, "Fallback appearance is static default")
    assertEquals(StartupPreference(type = StartupTargetType.DOCK), rollbackCorruptLayout.startup, "Fallback startup is Dock")

    // 9. Appearance reset uses safe static defaults.
    val reset = RecoveryLogic.computeAppearanceReset()
    assertEquals(WallpaperSource.SCENE, reset.wallpaperSource, "Appearance reset restores bundled scene")
    assertEquals(false, reset.motionEnabled, "Appearance reset disables motion")
    assertTrue(reset.localWallpapers.isEmpty(), "Appearance reset clears local wallpaper references")

    println("PASS: $passed recovery assertions succeeded.")
}
