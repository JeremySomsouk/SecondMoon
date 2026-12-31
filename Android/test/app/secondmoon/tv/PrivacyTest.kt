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
    // 1. PIN validation and salted PBKDF2 hashing.
    assertTrue(PinHasher.isValidPinFormat("1234"), "4-digit PIN valid")
    assertTrue(PinHasher.isValidPinFormat("01234567"), "8-digit PIN valid")
    assertTrue(!PinHasher.isValidPinFormat("123"), "3-digit PIN invalid")
    assertTrue(!PinHasher.isValidPinFormat("123456789"), "9-digit PIN invalid")
    assertTrue(!PinHasher.isValidPinFormat("12a4"), "Non-digit PIN invalid")

    val credA = PinHasher.create("4321", iterations = 2000)
    val credB = PinHasher.create("4321", iterations = 2000)
    assertTrue(credA.saltHex != credB.saltHex, "Each credential uses a random salt")
    assertTrue(credA.hashHex != credB.hashHex, "Same PIN produces distinct hashes with distinct salts")
    assertTrue(PinHasher.verify("4321", credA), "Correct PIN verifies")
    assertTrue(!PinHasher.verify("1234", credA), "Wrong PIN fails verification")
    assertTrue(!credA.toString().contains(credA.hashHex), "Credential toString redacts hash")
    assertTrue(!credA.toString().contains(credA.saltHex), "Credential toString redacts salt")

    // 2. Without a PIN, no locks apply and enabling locks is a no-op.
    val unconfigured = PrivacyState()
    assertTrue(!unconfigured.hasPin, "Initially no PIN")
    assertTrue(!unconfigured.lockApp("com.a/.M").isAppLocked("com.a/.M"), "Cannot lock app without PIN")
    assertTrue(!unconfigured.setLayoutLocked(true).isLayoutEditBlocked(), "Cannot lock layout without PIN")
    assertTrue(!unconfigured.setSettingsLocked(true).isSettingsRestricted(), "Cannot lock settings without PIN")
    assertTrue(unconfigured.verifyPin("1234", 0L) is PinCheckResult.NoPinConfigured, "Verify returns NoPinConfigured")

    // 3. Independent controls for app locks, layout lock, and settings restrictions.
    val configured = unconfigured
        .setPin("2468", iterations = 2000)
        .lockApp("com.video/.Main")
        .setLayoutLocked(true)
        .setSettingsLocked(false)
    assertTrue(configured.isAppLocked("com.video/.Main"), "Selected app is locked")
    assertTrue(!configured.isAppLocked("com.music/.Main"), "Other app remains unlocked")
    assertTrue(configured.isLayoutEditBlocked(), "Layout lock active independently")
    assertTrue(!configured.isSettingsRestricted(), "Settings lock remains off independently")
    assertTrue(configured.requiresPinFor(ProtectedAction.LAUNCH_APP, "com.video/.Main"), "Locked app launch requires PIN")
    assertTrue(!configured.requiresPinFor(ProtectedAction.LAUNCH_APP, "com.music/.Main"), "Unlocked app launch does not require PIN")
    assertTrue(configured.requiresPinFor(ProtectedAction.EDIT_LAYOUT), "Layout edit requires PIN when layout locked")
    assertTrue(!configured.requiresPinFor(ProtectedAction.MANAGE_SETTINGS), "Settings allowed when settings lock off")
    assertTrue(configured.requiresPinFor(ProtectedAction.CHANGE_LOCKS), "Changing locks always requires PIN")
    assertTrue(configured.requiresPinFor(ProtectedAction.MANAGE_HIDDEN_APPS), "Hidden apps always require PIN")
    assertTrue(configured.requiresPinFor(ProtectedAction.MANAGE_SHORTCUTS), "Shortcuts always require PIN")
    assertTrue(configured.requiresPinFor(ProtectedAction.IMPORT_BACKUP), "Import backup always requires PIN")
    assertTrue(!configured.toString().contains(configured.credential!!.hashHex), "PrivacyState toString redacts hash")

    // 4. Rate limiting and progressive lockout, reset on valid PIN.
    var s = configured
    for (attempt in 1..4) {
        val result = s.verifyPin("0000", nowMs = 10_000L)
        assertTrue(result is PinCheckResult.Invalid, "Attempt $attempt returns Invalid")
        val invalid = result as PinCheckResult.Invalid
        assertEquals(5 - attempt, invalid.remainingAttempts, "Remaining attempts decremented")
        s = invalid.state
    }
    val lockout1 = s.verifyPin("0000", nowMs = 10_000L)
    assertTrue(lockout1 is PinCheckResult.LockedOut, "5th failed attempt triggers lockout")
    s = (lockout1 as PinCheckResult.LockedOut).state
    assertEquals(30_000L, lockout1.retryAfterMs, "First lockout duration is 30s")

    // Even the correct PIN is blocked during cooldown.
    val duringCooldown = s.verifyPin("2468", nowMs = 20_000L)
    assertTrue(duringCooldown is PinCheckResult.LockedOut, "Correct PIN blocked during lockout")

    // After cooldown expires, correct PIN succeeds and resets failure count.
    val recovered = s.verifyPin("2468", nowMs = 50_000L)
    assertTrue(recovered is PinCheckResult.Success, "Correct PIN succeeds after cooldown")
    val resetState = (recovered as PinCheckResult.Success).state
    assertEquals(0, resetState.failedAttempts, "Failed attempts reset on success")
    assertEquals(0L, resetState.lockoutUntilMs, "Lockout cleared on success")

    // 5. Progressive backoff on repeated lockouts (60s after 6th failure).
    val lockout2 = s.verifyPin("9999", nowMs = 50_000L)
    assertTrue(lockout2 is PinCheckResult.LockedOut, "6th failure triggers longer lockout")
    assertEquals(60_000L, (lockout2 as PinCheckResult.LockedOut).retryAfterMs, "Second lockout doubles to 60s")

    // 6. PrivacyCodec round-trip & corrupt/unsupported input safety.
    val encoded = PrivacyCodec.encode(s)
    assertTrue(!encoded.contains("2468"), "Encoded privacy state never contains plaintext PIN")
    val decoded = PrivacyCodec.decode(encoded)
    assertEquals(s, decoded, "PrivacyState round-trips through PrivacyCodec")
    assertEquals(null, PrivacyCodec.decode("{bad"), "Malformed privacy JSON returns null")
    assertEquals(null, PrivacyCodec.decode("""{"schemaVersion":99}"""), "Future privacy schema returns null")
    assertTrue(
        PrivacyCodec.decode("""{"credential":null,"layoutLocked":true,"settingsLocked":true,"lockedApps":["a/b"]}""")
            ?.let { !it.layoutLocked && !it.settingsLocked && it.lockedApps.isEmpty() } == true,
        "Locks cannot be active without a credential on decode"
    )

    // 7. Layout backup JSON never contains credentials.
    val layoutJson = LayoutCodec.encode(LayoutState(pinnedApps = listOf("com.video/.Main")))
    assertTrue(!layoutJson.contains("hashHex") && !layoutJson.contains("saltHex"), "LayoutCodec excludes PIN credentials")

    // 8. Removing PIN clears all locks and credential.
    val removed = configured.removePin()
    assertTrue(!removed.hasPin && removed.lockedApps.isEmpty() && !removed.layoutLocked && !removed.settingsLocked, "removePin clears all state")

    println("PASS: $passed privacy assertions succeeded.")
}
