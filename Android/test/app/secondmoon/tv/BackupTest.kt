package app.secondmoon.tv

private var passed = 0

private fun assertTrue(condition: Boolean, message: String) {
    if (!condition) throw AssertionError("FAILED: $message")
    passed++
}

private fun assertFalse(condition: Boolean, message: String) {
    if (condition) throw AssertionError("FAILED: $message")
    passed++
}

private fun <T> assertEquals(expected: T, actual: T, message: String) {
    if (expected != actual) throw AssertionError("FAILED: $message (expected=$expected, actual=$actual)")
    passed++
}

private fun basePayload(
    sandwalk: Map<String, String> = mapOf(
        "RIGHT_UP" to "com.example.music/.MainActivity",
        "LEFT_DOWN" to "com.example.video/com.example.video.TvActivity"
    )
): BackupPayload {
    val layout = LayoutState(
        initialized = true,
        pinnedApps = listOf(
            "com.example.tv/.Home",
            "com.example.music/.MainActivity",
            "com.example.missing/.Launch"
        ),
        dockCapacity = 6,
        gridDensity = GridDensity.COMPACT,
        allAppsOrder = listOf("com.example.tv/.Home", "com.example.video/com.example.video.TvActivity"),
        allAppsSort = SortMode.MANUAL,
        hiddenApps = setOf("com.example.hidden/.App"),
        folders = listOf(
            AppFolder("folder_1", "Media", listOf("com.example.video/com.example.video.TvActivity", "com.example.folder_missing/.App"), SortMode.RECENTLY_LAUNCHED)
        ),
        customLabels = mapOf(
            "com.example.music/.MainActivity" to "Tunes",
            "com.example.label_missing/.App" to "Ghost"
        ),
        customArtwork = mapOf(
            "com.example.tv/.Home" to "/data/files/artwork/ok.png",
            "com.example.music/.MainActivity" to "/data/files/artwork/missing.png"
        ),
        includeSideloaded = true,
        showGamesCategory = false,
        launchHistory = mapOf("com.example.tv/.Home" to LaunchStats(count = 4, lastLaunchedAt = 1_700_000_123L))
    )
    val appearance = AppearanceState(
        scene = SceneTheme.BLUE_HOUR,
        autoDayNight = true,
        dayScene = SceneTheme.DAWN,
        nightScene = SceneTheme.MIDNIGHT,
        wallpaperSource = WallpaperSource.LOCAL_IMAGE,
        localWallpapers = listOf("/data/files/wallpapers/good.jpg", "/data/files/wallpapers/gone.jpg"),
        activeWallpaperIndex = 1,
        wallpaperRotation = WallpaperRotation.DAILY,
        lastRotationMs = 1_700_000_500L,
        dimmingPercent = 35,
        glassOpacityPercent = 75,
        accent = AccentColor.TWILIGHT_CYAN,
        focusIntensity = FocusIntensity.HIGH_CONTRAST,
        showAppLabels = false,
        showHeaderControls = true,
        motionEnabled = false
    )
    val startup = StartupPreference(
        type = StartupTargetType.APP,
        appComponentId = "com.example.startup_missing/.Main"
    )
    return BackupPayload(
        schemaVersion = BackupPayload.CURRENT_SCHEMA_VERSION,
        metadata = BackupMetadata(appVersion = "0.8.0", exportedAtEpochMs = 1_700_123_456_789L),
        layout = layout,
        appearance = appearance,
        startup = startup,
        sandwalk = sandwalk
    )
}

fun main() {
    // 1. Round-trip lossless encode & decode including all fields and metadata.
    val original = basePayload()
    val encoded = BackupCodec.encode(original)
    val decodedResult = BackupCodec.decode(encoded)
    assertTrue(decodedResult is BackupDecodeResult.Success, "Valid encoded backup decodes successfully")
    val decoded = (decodedResult as BackupDecodeResult.Success)
    assertEquals(original, decoded.payload, "BackupPayload round-trips losslessly through BackupCodec")
    assertTrue(decoded.strippedPrivacyKeys.isEmpty(), "Clean backup reports no stripped privacy keys")
    assertTrue(decoded.warnings.isEmpty(), "Clean backup reports no warnings")

    // 2. All 16 valid Sandwalk direction pairs accepted.
    val dirs = listOf("UP", "DOWN", "LEFT", "RIGHT")
    val all16 = linkedMapOf<String, String>()
    for (first in dirs) {
        for (second in dirs) {
            all16["${first}_${second}"] = "com.example.app/.Main\$SubActivity"
        }
    }
    assertEquals(16, all16.size, "Exactly 16 direction pairs generated")
    val all16Decoded = BackupCodec.decode(BackupCodec.encode(original.copy(sandwalk = all16)))
    assertTrue(all16Decoded is BackupDecodeResult.Success, "All 16 Sandwalk direction pairs decode")
    assertEquals(all16, (all16Decoded as BackupDecodeResult.Success).payload.sandwalk, "All 16 Sandwalk routes preserved")

    // 3. Reject empty, malformed JSON, non-object root, trailing data, and duplicate keys.
    assertEquals(
        BackupErrorCode.EMPTY_INPUT,
        (BackupCodec.decode("   \n ") as BackupDecodeResult.Error).code,
        "Blank input returns EMPTY_INPUT"
    )
    assertEquals(
        BackupErrorCode.MALFORMED_JSON,
        (BackupCodec.decode("{not-json") as BackupDecodeResult.Error).code,
        "Malformed JSON returns MALFORMED_JSON"
    )
    assertEquals(
        BackupErrorCode.MALFORMED_JSON,
        (BackupCodec.decode("[]") as BackupDecodeResult.Error).code,
        "Non-object JSON root returns MALFORMED_JSON"
    )
    assertEquals(
        BackupErrorCode.MALFORMED_JSON,
        (BackupCodec.decode("$encoded trailing") as BackupDecodeResult.Error).code,
        "Trailing data after root JSON returns MALFORMED_JSON"
    )
    assertEquals(
        BackupErrorCode.MALFORMED_JSON,
        (BackupCodec.decode("""{"schemaVersion":99,"schemaVersion":1,"layout":{},"appearance":{},"startup":{},"sandwalk":{}}""") as BackupDecodeResult.Error).code,
        "Duplicate JSON keys are rejected"
    )

    // 4. Reject missing, unsupported, negative, zero, and non-integer schemaVersion.
    assertEquals(
        BackupErrorCode.MISSING_SCHEMA_VERSION,
        (BackupCodec.decode("""{"layout":{},"appearance":{},"startup":{},"sandwalk":{}}""") as BackupDecodeResult.Error).code,
        "Missing schemaVersion rejected"
    )
    assertEquals(
        BackupErrorCode.MISSING_SCHEMA_VERSION,
        (BackupCodec.decode("""{"schemaVersion":null,"layout":{},"appearance":{},"startup":{},"sandwalk":{}}""") as BackupDecodeResult.Error).code,
        "Null schemaVersion rejected as missing"
    )
    assertEquals(
        BackupErrorCode.UNSUPPORTED_SCHEMA_VERSION,
        (BackupCodec.decode("""{"schemaVersion":2,"layout":{},"appearance":{},"startup":{},"sandwalk":{}}""") as BackupDecodeResult.Error).code,
        "Future schemaVersion rejected"
    )
    assertEquals(
        BackupErrorCode.UNSUPPORTED_SCHEMA_VERSION,
        (BackupCodec.decode("""{"schemaVersion":0,"layout":{},"appearance":{},"startup":{},"sandwalk":{}}""") as BackupDecodeResult.Error).code,
        "Zero schemaVersion rejected"
    )
    assertEquals(
        BackupErrorCode.UNSUPPORTED_SCHEMA_VERSION,
        (BackupCodec.decode("""{"schemaVersion":1.5,"layout":{},"appearance":{},"startup":{},"sandwalk":{}}""") as BackupDecodeResult.Error).code,
        "Float schemaVersion rejected"
    )
    assertEquals(
        BackupErrorCode.UNSUPPORTED_SCHEMA_VERSION,
        (BackupCodec.decode("""{"schemaVersion":"1","layout":{},"appearance":{},"startup":{},"sandwalk":{}}""") as BackupDecodeResult.Error).code,
        "String schemaVersion rejected"
    )

    // 5. Reject missing/invalid sections and unsupported sub-schemaVersion.
    assertEquals(
        BackupErrorCode.INVALID_SECTION,
        (BackupCodec.decode("""{"schemaVersion":1,"appearance":{},"startup":{},"sandwalk":{}}""") as BackupDecodeResult.Error).code,
        "Missing layout section rejected"
    )
    assertEquals(
        BackupErrorCode.INVALID_SECTION,
        (BackupCodec.decode("""{"schemaVersion":1,"layout":{},"startup":{},"sandwalk":{}}""") as BackupDecodeResult.Error).code,
        "Missing appearance section rejected"
    )
    assertEquals(
        BackupErrorCode.INVALID_SECTION,
        (BackupCodec.decode("""{"schemaVersion":1,"layout":{},"appearance":{},"sandwalk":{}}""") as BackupDecodeResult.Error).code,
        "Missing startup section rejected"
    )
    assertEquals(
        BackupErrorCode.INVALID_SECTION,
        (BackupCodec.decode("""{"schemaVersion":1,"layout":{},"appearance":{},"startup":{},"sandwalk":[]}""") as BackupDecodeResult.Error).code,
        "Non-object sandwalk section rejected"
    )
    assertEquals(
        BackupErrorCode.UNSUPPORTED_SCHEMA_VERSION,
        (BackupCodec.decode("""{"schemaVersion":1,"layout":{"schemaVersion":9},"appearance":{},"startup":{},"sandwalk":{}}""") as BackupDecodeResult.Error).code,
        "Unsupported layout sub-schema rejected"
    )

    // 6. Validate Sandwalk keys and component names strictly.
    val badKeys = listOf("NORTH_UP", "UP_CENTER", "UP", "right_up", "UP_DOWN_LEFT", "", "UP_UP ")
    for (badKey in badKeys) {
        assertFalse(SandwalkRouteRules.isValidKey(badKey), "Invalid Sandwalk key rejected: '$badKey'")
        val json = """{"schemaVersion":1,"layout":{},"appearance":{},"startup":{},"sandwalk":{"$badKey":"com.example/.Main"}}"""
        assertEquals(
            BackupErrorCode.INVALID_SANDWALK_KEY,
            (BackupCodec.decode(json) as BackupDecodeResult.Error).code,
            "Codec rejects invalid Sandwalk key: '$badKey'"
        )
    }

    val badComponents = listOf(
        "",
        "   ",
        "com.example",
        "com.example/",
        "/.Main",
        "nodot/.Main",
        "com.example/.Main/Extra",
        "com.example/.Main Activity",
        "com.example/com..Main",
        "com.example/.Main."
    )
    for (badComponent in badComponents) {
        assertFalse(SandwalkRouteRules.isValidComponentName(badComponent), "Invalid component rejected: '$badComponent'")
        val json = """{"schemaVersion":1,"layout":{},"appearance":{},"startup":{},"sandwalk":{"RIGHT_UP":"$badComponent"}}"""
        assertEquals(
            BackupErrorCode.INVALID_SANDWALK_COMPONENT,
            (BackupCodec.decode(json) as BackupDecodeResult.Error).code,
            "Codec rejects invalid component: '$badComponent'"
        )
    }
    assertTrue(SandwalkRouteRules.isValidComponentName("com.example/.MainActivity"), "Short class name accepted")
    assertTrue(SandwalkRouteRules.isValidComponentName("com.example/com.example.MainActivity"), "Full class name accepted")
    assertTrue(SandwalkRouteRules.isValidComponentName("com.pkg_1.app/com.pkg_1.ui.Main\$Inner"), "Underscore and inner class accepted")

    // 7. Malicious/accidental privacy & credential fields are stripped cleanly with warnings and NO secret value leakage.
    val secretValue = "SUPER_SECRET_PIN_HASH_987654"
    val maliciousJson = """
        {
          "schemaVersion": 1,
          "privacy": {"pinHash": "$secretValue", "saltHex": "deadbeef"},
          "pinHash": "$secretValue",
          "pin": "1234",
          "locks": ["com.example.tv/.Home"],
          "credentials": {"hashHex": "$secretValue"},
          "layout": {"schemaVersion": 1, "pinnedApps": ["com.example.tv/.Home"], "layoutLocked": true},
          "appearance": {"schemaVersion": 1, "scene": "eclipse"},
          "startup": {"schemaVersion": 1, "type": "dock", "appComponentId": null},
          "sandwalk": {"UP_RIGHT": "com.example.tv/.Home"}
        }
    """.trimIndent()
    val maliciousResult = BackupCodec.decode(maliciousJson)
    assertTrue(maliciousResult is BackupDecodeResult.Success, "Backup with privacy fields decodes after stripping")
    val stripped = maliciousResult as BackupDecodeResult.Success
    assertTrue("privacy" in stripped.strippedPrivacyKeys, "Top-level privacy key flagged")
    assertTrue("pinHash" in stripped.strippedPrivacyKeys, "Top-level pinHash key flagged")
    assertTrue("pin" in stripped.strippedPrivacyKeys, "Top-level pin key flagged")
    assertTrue("locks" in stripped.strippedPrivacyKeys, "Top-level locks key flagged")
    assertTrue("credentials" in stripped.strippedPrivacyKeys, "Top-level credentials key flagged")
    assertTrue("layoutLocked" in stripped.strippedPrivacyKeys, "Nested layoutLocked key flagged")
    assertTrue(stripped.warnings.isNotEmpty(), "Stripped privacy keys emit warning")
    val combinedWarnings = stripped.warnings.joinToString("\n")
    assertFalse(secretValue in combinedWarnings, "Secret hash value never appears in warnings")
    assertFalse("1234" in combinedWarnings, "Plaintext PIN value never appears in warnings")
    val reencoded = BackupCodec.encode(stripped.payload)
    assertFalse("privacy" in reencoded, "Re-encoded backup contains no privacy field")
    assertFalse(secretValue in reencoded, "Re-encoded backup contains no secret hash")

    // 8. Missing sandwalk section defaults to empty map with warning.
    val noSandwalk = """{"schemaVersion":1,"layout":{},"appearance":{},"startup":{}}"""
    val noSandwalkResult = BackupCodec.decode(noSandwalk) as BackupDecodeResult.Success
    assertTrue(noSandwalkResult.payload.sandwalk.isEmpty(), "Missing sandwalk defaults to empty map")
    assertTrue(noSandwalkResult.warnings.any { "sandwalk" in it.lowercase() }, "Missing sandwalk emits warning")

    // 9. Dry-run preview detects missing apps across all 5 sources, inaccessible images, and replacements.
    val currentSnapshot = BackupSnapshot(
        layout = LayoutState(
            pinnedApps = listOf("com.example.tv/.Home"),
            folders = emptyList(),
            customLabels = emptyMap(),
            hiddenApps = emptySet()
        ),
        appearance = AppearanceState(scene = SceneTheme.ECLIPSE),
        startup = StartupPreference(type = StartupTargetType.DOCK),
        sandwalk = mapOf(
            "RIGHT_UP" to "com.example.old/.App",
            "DOWN_LEFT" to "com.example.removed/.App"
        )
    )
    val previewPayload = original.copy(
        sandwalk = mapOf(
            "RIGHT_UP" to "com.example.music/.MainActivity",
            "UP_LEFT" to "com.example.sandwalk_missing/.App"
        )
    )
    val installedIds = setOf(
        "com.example.tv/.Home",
        "com.example.music/.MainActivity",
        "com.example.video/com.example.video.TvActivity"
    )
    val readablePaths = setOf(
        "/data/files/artwork/ok.png",
        "/data/files/wallpapers/good.jpg"
    )
    val preview = BackupLogic.preview(
        payload = previewPayload,
        current = currentSnapshot,
        installedComponentIds = installedIds,
        isFileReadable = { it in readablePaths },
        strippedPrivacyKeys = listOf("privacy")
    )
    assertTrue(preview.canApply, "Valid backup preview can be applied")
    val missingMap = preview.missingApps.associate { it.componentId to it.sources }
    assertEquals(setOf(BackupAppReferenceSource.PIN), missingMap["com.example.missing/.Launch"], "Missing pinned app detected")
    assertEquals(setOf(BackupAppReferenceSource.FOLDER), missingMap["com.example.folder_missing/.App"], "Missing folder app detected")
    assertEquals(setOf(BackupAppReferenceSource.CUSTOM_LABEL), missingMap["com.example.label_missing/.App"], "Missing custom label app detected")
    assertEquals(setOf(BackupAppReferenceSource.STARTUP), missingMap["com.example.startup_missing/.Main"], "Missing startup app detected")
    assertEquals(setOf(BackupAppReferenceSource.SANDWALK), missingMap["com.example.sandwalk_missing/.App"], "Missing sandwalk app detected")
    assertEquals(5, preview.missingApps.size, "Exactly 5 missing apps across all 5 sources")

    assertEquals(2, preview.inaccessibleImages.size, "Two inaccessible images detected")
    assertTrue(
        preview.inaccessibleImages.any { it.kind == BackupImageKind.ARTWORK && it.path == "/data/files/artwork/missing.png" && it.componentId == "com.example.music/.MainActivity" },
        "Missing artwork file detected with componentId"
    )
    assertTrue(
        preview.inaccessibleImages.any { it.kind == BackupImageKind.WALLPAPER && it.path == "/data/files/wallpapers/gone.jpg" && it.componentId == null },
        "Missing wallpaper file detected"
    )

    assertTrue(preview.replacements.hasAnyChanges, "Replacement summary detects changes")
    assertEquals(1, preview.replacements.existingPinnedCount, "Existing pin count recorded")
    assertEquals(3, preview.replacements.incomingPinnedCount, "Incoming pin count recorded")
    assertTrue(preview.replacements.pinsChanged, "Pins marked changed")
    assertTrue(preview.replacements.foldersChanged, "Folders marked changed")
    assertTrue(preview.replacements.customLabelsChanged, "Custom labels marked changed")
    assertTrue(preview.replacements.hiddenChanged, "Hidden apps marked changed")
    assertTrue(preview.replacements.appearanceChanged, "Appearance marked changed")
    assertTrue(preview.replacements.startupChanged, "Startup marked changed")
    assertEquals(1, preview.replacements.sandwalkAddedCount, "One sandwalk route added")
    assertEquals(1, preview.replacements.sandwalkReplacedCount, "One sandwalk route replaced")
    assertEquals(1, preview.replacements.sandwalkRemovedCount, "One sandwalk route removed")
    assertTrue(preview.warnings.any { "privacy" in it.lowercase() }, "Privacy warning included in preview")
    assertTrue(preview.warnings.any { "5 referenced" in it }, "Missing app count warning included")
    assertTrue(preview.warnings.any { "2 custom image" in it }, "Inaccessible image count warning included")

    // Identical backup shows hasAnyChanges == false.
    val samePreview = BackupLogic.preview(
        payload = BackupPayload(
            layout = currentSnapshot.layout,
            appearance = currentSnapshot.appearance,
            startup = currentSnapshot.startup,
            sandwalk = currentSnapshot.sandwalk
        ),
        current = currentSnapshot,
        installedComponentIds = installedIds,
        isFileReadable = { true }
    )
    assertFalse(samePreview.replacements.hasAnyChanges, "Identical backup reports no changes")

    // 10. Atomic apply happy path.
    val initialLayout = LayoutState(pinnedApps = listOf("com.orig/.A"))
    val initialAppearance = AppearanceState(scene = SceneTheme.ECLIPSE)
    val initialStartup = StartupPreference(type = StartupTargetType.DOCK)
    val initialSandwalk = mapOf("UP_UP" to "com.orig/.A")

    var curLayout = initialLayout
    var curAppearance = initialAppearance
    var curStartup = initialStartup
    var curSandwalk = initialSandwalk

    fun makeOps(
        failOn: String? = null,
        throwOn: String? = null,
        failRollbackOn: Set<String> = emptySet()
    ): BackupStoreOps {
        var inRollback = false
        return BackupStoreOps(
            loadLayout = { curLayout },
            saveLayout = {
                if (!inRollback && throwOn == "layout") { inRollback = true; throw RuntimeException("disk error") }
                if (!inRollback && failOn == "layout") { inRollback = true; false }
                else if (inRollback && "layout" in failRollbackOn) false
                else { curLayout = it; true }
            },
            loadAppearance = { curAppearance },
            saveAppearance = {
                if (!inRollback && throwOn == "appearance") { inRollback = true; throw RuntimeException("disk error") }
                if (!inRollback && failOn == "appearance") { inRollback = true; false }
                else if (inRollback && "appearance" in failRollbackOn) false
                else { curAppearance = it; true }
            },
            loadStartup = { curStartup },
            saveStartup = {
                if (!inRollback && throwOn == "startup") { inRollback = true; throw RuntimeException("disk error") }
                if (!inRollback && failOn == "startup") { inRollback = true; false }
                else if (inRollback && "startup" in failRollbackOn) false
                else { curStartup = it; true }
            },
            loadSandwalk = { curSandwalk },
            saveSandwalk = {
                if (!inRollback && throwOn == "sandwalk") { inRollback = true; throw RuntimeException("disk error") }
                if (!inRollback && failOn == "sandwalk") { inRollback = true; false }
                else if (inRollback && "sandwalk" in failRollbackOn) false
                else { curSandwalk = it; true }
            }
        )
    }

    val applied = BackupLogic.applyWithRollback(original, makeOps())
    assertTrue(applied is BackupApplyResult.Applied, "Atomic apply succeeds when all stores save")
    assertEquals(original.layout, curLayout, "Layout updated on apply")
    assertEquals(original.appearance, curAppearance, "Appearance updated on apply")
    assertEquals(original.startup, curStartup, "Startup updated on apply")
    assertEquals(original.sandwalk, curSandwalk, "Sandwalk updated on apply")

    // 11. Rollback when any store fails (layout, appearance, startup, sandwalk).
    for (failStep in listOf("layout", "appearance", "startup", "sandwalk")) {
        curLayout = initialLayout
        curAppearance = initialAppearance
        curStartup = initialStartup
        curSandwalk = initialSandwalk
        val res = BackupLogic.applyWithRollback(original, makeOps(failOn = failStep))
        assertTrue(res is BackupApplyResult.RolledBack, "Failure on $failStep rolls back")
        val rolledBack = res as BackupApplyResult.RolledBack
        assertEquals(failStep, rolledBack.failedStep, "Reports failed step $failStep")
        assertTrue(rolledBack.rollbackFailures.isEmpty(), "Rollback succeeds cleanly after $failStep failure")
        assertEquals(initialLayout, curLayout, "Layout intact after $failStep failure")
        assertEquals(initialAppearance, curAppearance, "Appearance intact after $failStep failure")
        assertEquals(initialStartup, curStartup, "Startup intact after $failStep failure")
        assertEquals(initialSandwalk, curSandwalk, "Sandwalk intact after $failStep failure")
    }

    // 12. Rollback when a save throws an exception.
    curLayout = initialLayout
    curAppearance = initialAppearance
    curStartup = initialStartup
    curSandwalk = initialSandwalk
    val throwRes = BackupLogic.applyWithRollback(original, makeOps(throwOn = "startup"))
    assertTrue(throwRes is BackupApplyResult.RolledBack, "Exception on startup rolls back")
    assertEquals("startup", (throwRes as BackupApplyResult.RolledBack).failedStep, "Reports throwing step")
    assertEquals(initialLayout, curLayout, "Layout restored after startup exception")
    assertEquals(initialAppearance, curAppearance, "Appearance restored after startup exception")
    assertEquals(initialStartup, curStartup, "Startup untouched after startup exception")
    assertEquals(initialSandwalk, curSandwalk, "Sandwalk untouched after startup exception")

    // 12b. Rollback failure is accurately reported while other steps still roll back.
    curLayout = initialLayout
    curAppearance = initialAppearance
    curStartup = initialStartup
    curSandwalk = initialSandwalk
    val partialRb = BackupLogic.applyWithRollback(
        original,
        makeOps(failOn = "sandwalk", failRollbackOn = setOf("appearance"))
    ) as BackupApplyResult.RolledBack
    assertEquals("sandwalk", partialRb.failedStep, "Reports sandwalk as failed step")
    assertEquals(listOf("appearance"), partialRb.rollbackFailures, "Reports appearance rollback failure")
    assertEquals(initialLayout, curLayout, "Layout still rolled back despite appearance rollback error")
    assertEquals(initialStartup, curStartup, "Startup still rolled back despite appearance rollback error")

    // 13. Oversized backup rejected before JSON parsing.
    val oversized = " ".repeat(BackupPayload.MAX_BACKUP_BYTES) + "x"
    assertEquals(
        BackupErrorCode.INPUT_TOO_LARGE,
        (BackupCodec.decode(oversized) as BackupDecodeResult.Error).code,
        "Oversized input returns INPUT_TOO_LARGE"
    )

    println("PASS: $passed backup assertions succeeded.")
}
