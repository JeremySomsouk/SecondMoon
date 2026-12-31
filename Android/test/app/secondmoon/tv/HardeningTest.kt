package app.secondmoon.tv

import java.nio.file.Files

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
    // 1. MiniJson recursion depth guard prevents StackOverflowError on deeply nested inputs.
    val deepJson = "[".repeat(120) + "]".repeat(120)
    assertEquals(null, MiniJson.parseObjectOrNull("{\"a\":$deepJson}"), "Deeply nested JSON returns null safely")
    assertTrue(
        BackupCodec.decode("{\"schemaVersion\":1,\"a\":$deepJson}") is BackupDecodeResult.Error,
        "BackupCodec rejects deeply nested JSON cleanly without StackOverflowError",
    )

    // 2. Zero-alloc UTF-8 byte length matches actual UTF-8 encoding across BMP and surrogate pairs.
    for (sample in listOf("", "hello", "café", "日本語", "🌙🏜️🚀", "mix-é-日-🌙")) {
        assertEquals(
            sample.toByteArray(Charsets.UTF_8).size,
            MiniJson.utf8ByteLength(sample),
            "utf8ByteLength matches for '$sample'",
        )
    }

    // 3. AtomicFileOps writes, preserves .bak fallback, and quarantines corrupt primary files.
    val tmpDir = Files.createTempDirectory("secondmoon-atomic-test").toFile()
    try {
        val target = tmpDir.resolve("privacy.json")
        val stateV1 = PrivacyState().setPin("1234", iterations = 2000).setLayoutLocked(true)
        val stateV2 = stateV1.setSettingsLocked(true)
        assertTrue(AtomicFileOps.writeUtf8(target, PrivacyCodec.encode(stateV1)), "Write v1 succeeds")
        assertTrue(AtomicFileOps.writeUtf8(target, PrivacyCodec.encode(stateV2)), "Write v2 succeeds and creates .bak")
        assertTrue(AtomicFileOps.backupFileFor(target).isFile, ".bak file created on second write")

        // Corrupt primary file; readWithFallback must recover v1 from .bak and quarantine primary.
        target.writeText("{corrupt", Charsets.UTF_8)
        val recovered = AtomicFileOps.readWithFallback(target, PrivacyCodec::decode, ::PrivacyState)
        assertEquals(stateV1, recovered, "Corrupt primary falls back to .bak instead of failing open")
        assertTrue(AtomicFileOps.corruptFileFor(target).isFile, "Corrupt primary quarantined as .corrupt")
    } finally {
        tmpDir.deleteRecursively()
    }

    // 4. PinHasher bounds & malformed length checks.
    val badLowIter = PinCredential(saltHex = "00".repeat(16), hashHex = "11".repeat(32), iterations = 1)
    val badHighIter = PinCredential(saltHex = "00".repeat(16), hashHex = "11".repeat(32), iterations = Int.MAX_VALUE)
    val badShortSalt = PinCredential(saltHex = "00", hashHex = "11".repeat(32), iterations = 2000)
    assertTrue(!PinHasher.verify("1234", badLowIter), "PinHasher rejects iterations below MIN_ITERATIONS")
    assertTrue(!PinHasher.verify("1234", badHighIter), "PinHasher rejects iterations above MAX_ITERATIONS")
    assertTrue(!PinHasher.verify("1234", badShortSalt), "PinHasher rejects short salt")
    assertEquals(null, PrivacyCodec.decode("""{"credential":{"saltHex":"aa","hashHex":"bb","iterations":1}}"""), "PrivacyCodec rejects iterations=1")

    // 5. PrivacyState lockout clamps against backward NTP clock jumps.
    val locked = PrivacyState(lockoutUntilMs = 10_000_000L)
    assertEquals(300_000L, locked.remainingLockoutMs(nowMs = 1_000L), "Backward clock jump clamps lockout to MAX_LOCKOUT_MS")

    // 6. BackupModel.hasAnyChanges detects layoutOtherChanged (e.g., dockCapacity / gridDensity).
    val baseLayout = LayoutState(dockCapacity = 6, gridDensity = GridDensity.STANDARD)
    val changedLayout = baseLayout.copy(dockCapacity = 8, gridDensity = GridDensity.COMPACT)
    val currentSnap = BackupSnapshot(baseLayout, AppearanceState(), StartupPreference(), emptyMap())
    val payload = BackupPayload(layout = changedLayout, appearance = AppearanceState(), startup = StartupPreference(), sandwalk = emptyMap())
    val preview = BackupLogic.preview(payload, currentSnap, emptySet(), { true })
    assertTrue(preview.replacements.hasAnyChanges, "hasAnyChanges detects dockCapacity/gridDensity changes")

    // 7. AppearanceState.removeLocalWallpaper shifts activeWallpaperIndex correctly & handles backward clock jump.
    val appState = AppearanceState(
        wallpaperSource = WallpaperSource.LOCAL_IMAGE,
        localWallpapers = listOf("/a.jpg", "/b.jpg", "/c.jpg"),
        activeWallpaperIndex = 2,
        wallpaperRotation = WallpaperRotation.HOURLY,
        lastRotationMs = 5_000_000L,
    )
    val afterRemove = appState.removeLocalWallpaper("/a.jpg")
    assertEquals(1, afterRemove.activeWallpaperIndex, "Removing wallpaper before active index decrements active index")
    assertEquals("/c.jpg", afterRemove.activeLocalWallpaperPath(), "Active wallpaper remains /c.jpg after removing /a.jpg")
    val afterClockJump = appState.advanceRotationIfDue(nowMs = 1_000L, isResumeEvent = false)
    assertEquals(0, afterClockJump.activeWallpaperIndex, "Rotation recovers if wall clock jumps backward")

    // 8. RecoveryLogic ignores stale pendingStartEpochMs from days earlier when no prior failure exists.
    val stale = RecoveryState(pendingStartEpochMs = 1_000L, consecutiveFailures = 0, lastFailureEpochMs = 0L)
    val nextStart = RecoveryLogic.onProcessStart(stale, nowMs = 86_400_000L)
    assertEquals(0, nextStart.consecutiveFailures, "Stale pending start does not count as crash-loop failure")
    assertEquals(86_400_000L, nextStart.pendingStartEpochMs, "Fresh pending start recorded")

    // 9. SandwalkRoute.forFirst returns precomputed immutable lists (same instance, exact 4 routes).
    for (dir in SandwalkDirection.entries) {
        val routes = SandwalkRoute.forFirst(dir)
        assertEquals(4, routes.size, "forFirst($dir) has 4 routes")
        assertTrue(routes === SandwalkRoute.forFirst(dir), "forFirst($dir) reuses precomputed list")
        assertTrue(routes.all { it.first == dir }, "forFirst($dir) routes all start with $dir")
    }
    assertEquals("Empty", SandwalkSlotStatus.Empty.toString(), "data object SandwalkSlotStatus.Empty has clean toString")
    assertEquals("Opened", SandwalkAction.Opened.toString(), "data object SandwalkAction.Opened has clean toString")

    // 10. PinHasher stdlib hex round-trip and malformed hex rejection.
    val cred = PinHasher.create("2468", iterations = 2000)
    assertEquals(32, cred.saltHex.length, "saltHex is 32 lowercase hex chars")
    assertEquals(64, cred.hashHex.length, "hashHex is 64 lowercase hex chars")
    assertTrue(PinHasher.verify("2468", cred), "PinHasher verifies created PIN")
    assertTrue(!PinHasher.verify("2468", cred.copy(saltHex = "zz".repeat(16))), "PinHasher rejects non-hex salt")

    println("PASS: $passed hardening assertions succeeded.")
}
