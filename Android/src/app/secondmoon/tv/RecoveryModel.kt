package app.secondmoon.tv

data class HomeEnvironment(
    val sdkInt: Int,
    val isRoleAvailable: Boolean,
    val isRoleHeld: Boolean,
    val isResolvedDefaultHome: Boolean,
    val hasHomeSettings: Boolean,
    val hasSystemSettings: Boolean
) {
    val isDefaultHome: Boolean
        get() = isRoleHeld || isResolvedDefaultHome
}

sealed interface SelectHomeAction {
    data object RequestHomeRole : SelectHomeAction
    data class OpenHomeSettings(val alreadyDefault: Boolean) : SelectHomeAction
    data class KeepPreviewWithLimitation(val message: String) : SelectHomeAction
}

sealed interface RestoreHomeAction {
    data object OpenHomeSettings : RestoreHomeAction
    data object OpenSystemSettings : RestoreHomeAction
    data object ShowManualGuidance : RestoreHomeAction
}

/** Pure-Kotlin policy for user-initiated Home selection and restoration. */
object HomeSelectionLogic {
    const val MIN_ROLE_API = 29
    const val RESTRICTED_PREVIEW_MESSAGE =
        "This device does not allow changing the default Home app from Second Moon. " +
            "Your original launcher stays untouched, and Second Moon remains available in standalone preview mode."

    fun shouldOfferHome(
        alreadyOffered: Boolean,
        isHomeIntent: Boolean,
        startup: StartupTargetType
    ): Boolean = !alreadyOffered && !isHomeIntent && startup == StartupTargetType.DOCK

    fun planSelectHome(env: HomeEnvironment): SelectHomeAction {
        if (env.isDefaultHome) {
            return if (env.hasHomeSettings) {
                SelectHomeAction.OpenHomeSettings(alreadyDefault = true)
            } else {
                SelectHomeAction.KeepPreviewWithLimitation(
                    "Second Moon is already set as Home. Open Android TV settings → Apps → Default apps to switch back."
                )
            }
        }
        if (env.sdkInt >= MIN_ROLE_API && env.isRoleAvailable) {
            return SelectHomeAction.RequestHomeRole
        }
        if (env.hasHomeSettings) {
            return SelectHomeAction.OpenHomeSettings(alreadyDefault = false)
        }
        return SelectHomeAction.KeepPreviewWithLimitation(RESTRICTED_PREVIEW_MESSAGE)
    }

    fun planRestoreOriginalHome(env: HomeEnvironment): RestoreHomeAction {
        if (env.hasHomeSettings) return RestoreHomeAction.OpenHomeSettings
        if (env.hasSystemSettings) return RestoreHomeAction.OpenSystemSettings
        return RestoreHomeAction.ShowManualGuidance
    }

    fun statusLabel(env: HomeEnvironment): String = when {
        env.isDefaultHome -> "Active"
        env.sdkInt >= MIN_ROLE_API && env.isRoleAvailable -> "Preview"
        env.hasHomeSettings -> "Preview"
        else -> "Preview only"
    }
}

data class RecoveryState(
    val schemaVersion: Int = CURRENT_SCHEMA_VERSION,
    val pendingStartEpochMs: Long? = null,
    val consecutiveFailures: Int = 0,
    val lastFailureEpochMs: Long = 0L,
    val recoveryActive: Boolean = false,
    val lastFailureReason: String? = null,
    val lastKnownGoodEpochMs: Long = 0L
) {
    companion object {
        const val CURRENT_SCHEMA_VERSION = 1
    }
}

data class ConfigSnapshot(
    val layoutJson: String?,
    val appearanceJson: String?,
    val startupJson: String?
)

data class RollbackPlan(
    val appearance: AppearanceState,
    val startup: StartupPreference,
    val layoutOverride: LayoutState?,
    val restoredAppearanceFromSnapshot: Boolean,
    val preservedCurrentLayout: Boolean,
    val summary: String
)

/**
 * Pure-Kotlin crash-loop detector and rollback state machine.
 * Never alters privacy/PIN state and preserves valid app organization whenever possible.
 */
object RecoveryLogic {
    const val FAILURE_THRESHOLD = 3
    const val FAILURE_WINDOW_MS = 120_000L
    const val HEALTHY_UPTIME_MS = 4_000L
    private const val MAX_REASON_LENGTH = 120

    fun onProcessStart(state: RecoveryState, nowMs: Long): RecoveryState {
        if (state.recoveryActive) {
            return state.copy(pendingStartEpochMs = null)
        }
        val pending = state.pendingStartEpochMs
        if (pending != null) {
            val stalePending = state.lastFailureEpochMs == 0L &&
                (nowMs - pending) !in 0L..FAILURE_WINDOW_MS
            if (stalePending) {
                return state.copy(pendingStartEpochMs = nowMs)
            }
            val withinWindow = state.lastFailureEpochMs > 0L &&
                (nowMs - state.lastFailureEpochMs) in 0L..FAILURE_WINDOW_MS
            val nextCount = if (withinWindow) state.consecutiveFailures + 1 else 1
            return if (nextCount >= FAILURE_THRESHOLD) {
                state.copy(
                    pendingStartEpochMs = null,
                    consecutiveFailures = nextCount,
                    lastFailureEpochMs = nowMs,
                    recoveryActive = true,
                    lastFailureReason = state.lastFailureReason ?: "Repeated interrupted startups"
                )
            } else {
                state.copy(
                    pendingStartEpochMs = nowMs,
                    consecutiveFailures = nextCount,
                    lastFailureEpochMs = nowMs
                )
            }
        }
        return state.copy(pendingStartEpochMs = nowMs)
    }

    fun onUncaughtCrash(state: RecoveryState, nowMs: Long, reason: String?): RecoveryState {
        val withinWindow = state.lastFailureEpochMs > 0L &&
            (nowMs - state.lastFailureEpochMs) in 0L..FAILURE_WINDOW_MS
        val nextCount = if (withinWindow) state.consecutiveFailures + 1 else 1
        val sanitizedReason = reason
            ?.trim()
            ?.takeIf { it.isNotEmpty() }
            ?.take(MAX_REASON_LENGTH)
            ?: state.lastFailureReason
            ?: "Startup crash"
        return state.copy(
            pendingStartEpochMs = null,
            consecutiveFailures = nextCount,
            lastFailureEpochMs = nowMs,
            recoveryActive = nextCount >= FAILURE_THRESHOLD,
            lastFailureReason = sanitizedReason
        )
    }

    fun onStartupHealthy(state: RecoveryState, nowMs: Long): RecoveryState = state.copy(
        pendingStartEpochMs = null,
        consecutiveFailures = 0,
        lastFailureEpochMs = 0L,
        recoveryActive = false,
        lastFailureReason = null,
        lastKnownGoodEpochMs = nowMs
    )

    fun onNormalExit(state: RecoveryState): RecoveryState = state.copy(
        pendingStartEpochMs = null
    )

    fun exitRecovery(state: RecoveryState): RecoveryState = state.copy(
        pendingStartEpochMs = null,
        consecutiveFailures = 0,
        lastFailureEpochMs = 0L,
        recoveryActive = false,
        lastFailureReason = null
    )

    fun computeAppearanceReset(): AppearanceState = AppearanceState(motionEnabled = false)

    fun computeRollback(current: ConfigSnapshot, lastKnownGood: ConfigSnapshot?): RollbackPlan {
        val currentLayoutValid = current.layoutJson?.let { LayoutCodec.decode(it) } != null
        val lkgLayout = lastKnownGood?.layoutJson?.let { LayoutCodec.decode(it) }
        val layoutOverride = if (!currentLayoutValid && lkgLayout != null) lkgLayout else null
        val preservedCurrentLayout = currentLayoutValid

        val lkgAppearance = lastKnownGood?.appearanceJson?.let { AppearanceCodec.decode(it) }
        val restoredAppearanceFromSnapshot = lkgAppearance != null
        val appearance = lkgAppearance ?: computeAppearanceReset()

        val lkgStartup = lastKnownGood?.startupJson?.let { StartupCodec.decode(it) }
        val startup = lkgStartup ?: StartupPreference(type = StartupTargetType.DOCK)

        val summary = buildString {
            if (restoredAppearanceFromSnapshot) {
                append("Restored last working appearance and startup settings. ")
            } else {
                append("Reset appearance to safe defaults and startup to dock. ")
            }
            when {
                preservedCurrentLayout -> append("App organization and PIN locks preserved.")
                layoutOverride != null -> append("Recovered damaged app layout from last working copy; PIN locks preserved.")
                else -> append("PIN locks preserved.")
            }
        }

        return RollbackPlan(
            appearance = appearance,
            startup = startup,
            layoutOverride = layoutOverride,
            restoredAppearanceFromSnapshot = restoredAppearanceFromSnapshot,
            preservedCurrentLayout = preservedCurrentLayout,
            summary = summary
        )
    }
}
