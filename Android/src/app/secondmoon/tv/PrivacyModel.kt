package app.secondmoon.tv

data class PinCredential(
    val saltHex: String,
    val hashHex: String,
    val iterations: Int
) {
    override fun toString(): String = "PinCredential(redacted)"
}

enum class ProtectedAction {
    LAUNCH_APP,
    EDIT_LAYOUT,
    CHANGE_LOCKS,
    MANAGE_HIDDEN_APPS,
    MANAGE_SETTINGS,
    MANAGE_SHORTCUTS,
    IMPORT_BACKUP
}

sealed interface PinCheckResult {
    data class Success(val state: PrivacyState) : PinCheckResult
    data class Invalid(val state: PrivacyState, val remainingAttempts: Int) : PinCheckResult
    data class LockedOut(val state: PrivacyState, val retryAfterMs: Long) : PinCheckResult
    data object NoPinConfigured : PinCheckResult
}

data class PrivacyState(
    val schemaVersion: Int = CURRENT_SCHEMA_VERSION,
    val credential: PinCredential? = null,
    val lockedApps: Set<String> = emptySet(),
    val layoutLocked: Boolean = false,
    val settingsLocked: Boolean = false,
    val failedAttempts: Int = 0,
    val lockoutUntilMs: Long = 0L
) {
    companion object {
        const val CURRENT_SCHEMA_VERSION = 1
        const val MAX_ATTEMPTS_BEFORE_LOCKOUT = 5
        private const val BASE_LOCKOUT_MS = 30_000L
        private const val MAX_LOCKOUT_MS = 300_000L
    }

    override fun toString(): String =
        "PrivacyState(schemaVersion=$schemaVersion, hasPin=$hasPin, lockedApps=${lockedApps.size}, " +
            "layoutLocked=$layoutLocked, settingsLocked=$settingsLocked, failedAttempts=$failedAttempts)"

    val hasPin: Boolean
        get() = credential != null

    fun isAppLocked(componentId: String): Boolean = hasPin && componentId in lockedApps

    fun isLayoutEditBlocked(): Boolean = hasPin && layoutLocked

    fun isSettingsRestricted(): Boolean = hasPin && settingsLocked

    fun remainingLockoutMs(nowMs: Long): Long =
        (lockoutUntilMs - nowMs).coerceIn(0L, MAX_LOCKOUT_MS)

    fun requiresPinFor(action: ProtectedAction, componentId: String? = null): Boolean {
        if (!hasPin) return false
        return when (action) {
            ProtectedAction.LAUNCH_APP -> componentId != null && componentId in lockedApps
            ProtectedAction.EDIT_LAYOUT -> layoutLocked
            ProtectedAction.MANAGE_SETTINGS -> settingsLocked
            ProtectedAction.CHANGE_LOCKS,
            ProtectedAction.MANAGE_HIDDEN_APPS,
            ProtectedAction.MANAGE_SHORTCUTS,
            ProtectedAction.IMPORT_BACKUP -> true
        }
    }

    fun setPin(newPin: String, iterations: Int = PinHasher.DEFAULT_ITERATIONS): PrivacyState = copy(
        credential = PinHasher.create(newPin, iterations),
        failedAttempts = 0,
        lockoutUntilMs = 0L
    )

    fun removePin(): PrivacyState = PrivacyState(schemaVersion = CURRENT_SCHEMA_VERSION)

    fun lockApp(componentId: String): PrivacyState {
        if (!hasPin || componentId.isBlank()) return this
        return copy(lockedApps = lockedApps + componentId)
    }

    fun unlockApp(componentId: String): PrivacyState {
        if (componentId !in lockedApps) return this
        return copy(lockedApps = lockedApps - componentId)
    }

    fun setLayoutLocked(locked: Boolean): PrivacyState {
        if (locked && !hasPin) return this
        return copy(layoutLocked = locked)
    }

    fun setSettingsLocked(locked: Boolean): PrivacyState {
        if (locked && !hasPin) return this
        return copy(settingsLocked = locked)
    }

    fun verifyPin(candidate: String, nowMs: Long): PinCheckResult {
        val cred = credential ?: return PinCheckResult.NoPinConfigured
        val remainingLock = remainingLockoutMs(nowMs)
        if (remainingLock > 0L) {
            return PinCheckResult.LockedOut(this, remainingLock)
        }
        return if (PinHasher.verify(candidate, cred)) {
            PinCheckResult.Success(copy(failedAttempts = 0, lockoutUntilMs = 0L))
        } else {
            val attempts = failedAttempts + 1
            if (attempts >= MAX_ATTEMPTS_BEFORE_LOCKOUT) {
                val shift = (attempts - MAX_ATTEMPTS_BEFORE_LOCKOUT).coerceAtMost(4)
                val cooldownMs = (BASE_LOCKOUT_MS shl shift).coerceAtMost(MAX_LOCKOUT_MS)
                val updated = copy(failedAttempts = attempts, lockoutUntilMs = nowMs + cooldownMs)
                PinCheckResult.LockedOut(updated, cooldownMs)
            } else {
                val updated = copy(failedAttempts = attempts)
                PinCheckResult.Invalid(updated, MAX_ATTEMPTS_BEFORE_LOCKOUT - attempts)
            }
        }
    }
}
