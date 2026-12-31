package app.secondmoon.tv

/** Backup-ready JSON codec for RecoveryState. Pure Kotlin with no Android dependencies. */
internal object RecoveryCodec {
    fun encode(state: RecoveryState): String = buildString {
        append('{')
        append("\"schemaVersion\":"); append(state.schemaVersion); append(',')
        append("\"pendingStartEpochMs\":")
        val pending = state.pendingStartEpochMs
        if (pending == null) append("null") else append(pending)
        append(',')
        append("\"consecutiveFailures\":"); append(state.consecutiveFailures); append(',')
        append("\"lastFailureEpochMs\":"); append(state.lastFailureEpochMs); append(',')
        append("\"recoveryActive\":"); append(state.recoveryActive); append(',')
        append("\"lastFailureReason\":")
        val reason = state.lastFailureReason
        if (reason == null) append("null") else MiniJson.appendQuoted(this, reason)
        append(',')
        append("\"lastKnownGoodEpochMs\":"); append(state.lastKnownGoodEpochMs)
        append('}')
    }

    fun decode(json: String): RecoveryState? {
        val root = MiniJson.parseObjectOrNull(json) ?: return null
        val schema = (root["schemaVersion"] as? Number)?.toInt() ?: RecoveryState.CURRENT_SCHEMA_VERSION
        if (schema < 1 || schema > RecoveryState.CURRENT_SCHEMA_VERSION) return null
        val pending = (root["pendingStartEpochMs"] as? Number)?.toLong()
        val failures = (root["consecutiveFailures"] as? Number)?.toInt()?.coerceAtLeast(0) ?: 0
        val lastFailure = (root["lastFailureEpochMs"] as? Number)?.toLong()?.coerceAtLeast(0L) ?: 0L
        val active = (root["recoveryActive"] as? Boolean) ?: false
        val reason = (root["lastFailureReason"] as? String)?.takeIf { it.isNotBlank() }
        val lastGood = (root["lastKnownGoodEpochMs"] as? Number)?.toLong()?.coerceAtLeast(0L) ?: 0L
        return RecoveryState(
            schemaVersion = schema,
            pendingStartEpochMs = pending,
            consecutiveFailures = failures,
            lastFailureEpochMs = lastFailure,
            recoveryActive = active,
            lastFailureReason = reason,
            lastKnownGoodEpochMs = lastGood,
        )
    }
}
