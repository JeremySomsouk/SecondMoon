package app.secondmoon.tv

/** User-selectable timeout options for the optional OLED idle scene. */
enum class IdleTimeoutOption(
    val id: String,
    val label: String,
    val timeoutMs: Long
) {
    OFF("off", "Off", 0L),
    TWO_MINUTES("2m", "2 minutes", 120_000L),
    FIVE_MINUTES("5m", "5 minutes", 300_000L),
    TEN_MINUTES("10m", "10 minutes", 600_000L);

    val enabled: Boolean
        get() = timeoutMs > 0L

    companion object {
        fun fromId(id: String?): IdleTimeoutOption? =
            if (id == null) null else entries.firstOrNull { it.id == id }
    }
}

/** Persisted preference for the optional OLED idle scene. */
data class IdlePreference(
    val schemaVersion: Int = CURRENT_SCHEMA_VERSION,
    val timeout: IdleTimeoutOption = IdleTimeoutOption.OFF
) {
    companion object {
        const val CURRENT_SCHEMA_VERSION = 1
    }

    val enabled: Boolean
        get() = timeout.enabled
}

/** Pure-Kotlin JSON codec for IdlePreference with strict bounds validation. */
internal object IdleCodec {
    private const val MAX_JSON_LENGTH = 4096

    fun encode(pref: IdlePreference): String = buildString {
        append('{')
        append("\"schemaVersion\":"); append(pref.schemaVersion); append(',')
        append("\"timeout\":"); MiniJson.appendQuoted(this, pref.timeout.id)
        append('}')
    }

    fun decode(json: String): IdlePreference? {
        if (json.isEmpty() || json.length > MAX_JSON_LENGTH) return null
        val root = MiniJson.parseObjectOrNull(json) ?: return null
        val rawSchema = root["schemaVersion"]
        if (rawSchema != null && rawSchema !is Number) return null
        val schema = (rawSchema as? Number)?.toInt() ?: IdlePreference.CURRENT_SCHEMA_VERSION
        if (schema < 1 || schema > IdlePreference.CURRENT_SCHEMA_VERSION) return null
        val rawTimeout = root["timeout"]
        if (rawTimeout != null && rawTimeout !is String) return null
        val timeout = IdleTimeoutOption.fromId(rawTimeout as? String) ?: IdleTimeoutOption.OFF
        return IdlePreference(schemaVersion = schema, timeout = timeout)
    }
}

enum class IdlePhase {
    ACTIVE,
    IDLE,
    SUSPENDED
}

enum class KeyPhase {
    DOWN,
    UP,
    OTHER
}

enum class WakeAction {
    NONE,
    PASS_THROUGH,
    CONSUME_WAKE
}

data class IdleSnapshot(
    val phase: IdlePhase,
    val uiAlpha: Float,
    val shouldRenderScene: Boolean,
    val shouldScheduleTimer: Boolean,
    val nextTimeoutDelayMs: Long,
    val fadeDurationMs: Long
)

/**
 * Pure-Kotlin state machine governing OLED idle fade, ambient/sleep suspension,
 * rendering gating, and wake-key consumption without activating focused tiles.
 */
class IdleStateMachine(
    initialTimeout: IdleTimeoutOption = IdleTimeoutOption.OFF,
    initialMotionEnabled: Boolean = true
) {
    companion object {
        const val FADE_OUT_MS = 600L
        const val FADE_IN_MS = 180L
        const val INSTANT_MS = 0L
    }

    var timeout: IdleTimeoutOption = initialTimeout
        private set

    var motionEnabled: Boolean = initialMotionEnabled
        private set

    private var activityResumed = false
    private var hasWindowFocus = false
    private var isScreenOff = false
    private var isDreaming = false
    private var isObscured = false
    private var isIdle = false
    private var lastInteractionMs = 0L
    private val consumedWakeKeyCodes = mutableSetOf<Int>()

    fun setTimeout(next: IdleTimeoutOption, nowMs: Long): IdleSnapshot {
        timeout = next
        if (!next.enabled) {
            isIdle = false
            consumedWakeKeyCodes.clear()
        } else {
            lastInteractionMs = nowMs
        }
        return snapshot(nowMs)
    }

    fun setMotionEnabled(enabled: Boolean, nowMs: Long): IdleSnapshot {
        motionEnabled = enabled
        return snapshot(nowMs)
    }

    fun setObscured(obscured: Boolean, nowMs: Long): IdleSnapshot {
        isObscured = obscured
        return snapshot(nowMs)
    }

    fun onResume(nowMs: Long, interactive: Boolean = true): IdleSnapshot {
        activityResumed = true
        isScreenOff = !interactive
        if (!isScreenOff && !isDreaming) {
            lastInteractionMs = nowMs
            isIdle = false
        }
        consumedWakeKeyCodes.clear()
        return snapshot(nowMs)
    }

    fun onPause(nowMs: Long): IdleSnapshot {
        activityResumed = false
        isIdle = false
        consumedWakeKeyCodes.clear()
        return snapshot(nowMs)
    }

    fun onStop(nowMs: Long): IdleSnapshot {
        activityResumed = false
        hasWindowFocus = false
        isIdle = false
        consumedWakeKeyCodes.clear()
        return snapshot(nowMs)
    }

    fun onWindowFocusChanged(focused: Boolean, nowMs: Long): IdleSnapshot {
        hasWindowFocus = focused
        if (focused && activityResumed && !isScreenOff && !isDreaming) {
            lastInteractionMs = nowMs
        } else if (!focused) {
            consumedWakeKeyCodes.clear()
        }
        return snapshot(nowMs)
    }

    fun onScreenOff(nowMs: Long): IdleSnapshot {
        isScreenOff = true
        isIdle = false
        consumedWakeKeyCodes.clear()
        return snapshot(nowMs)
    }

    fun onScreenOn(nowMs: Long): IdleSnapshot {
        isScreenOff = false
        if (activityResumed && hasWindowFocus && !isDreaming) {
            lastInteractionMs = nowMs
        }
        return snapshot(nowMs)
    }

    fun onDreamingStarted(nowMs: Long): IdleSnapshot {
        isDreaming = true
        isIdle = false
        consumedWakeKeyCodes.clear()
        return snapshot(nowMs)
    }

    fun onDreamingStopped(nowMs: Long): IdleSnapshot {
        isDreaming = false
        if (activityResumed && hasWindowFocus && !isScreenOff) {
            lastInteractionMs = nowMs
        }
        return snapshot(nowMs)
    }

    fun onTimeoutTick(nowMs: Long): IdleSnapshot {
        if (!canCountIdle()) return snapshot(nowMs)
        val elapsed = (nowMs - lastInteractionMs).coerceAtLeast(0L)
        if (elapsed >= timeout.timeoutMs) {
            isIdle = true
        }
        return snapshot(nowMs)
    }

    /**
     * Handles a key event. If the UI is idle and the key is eligible to wake,
     * wakes immediately and consumes DOWN (including repeats) and matching UP
     * so OK/Enter never activates or launches the focused tile.
     */
    fun onKeyEvent(
        phase: KeyPhase,
        keyCode: Int,
        nowMs: Long,
        isSystemKey: Boolean = false
    ): Pair<WakeAction, IdleSnapshot> {
        if (isSystemKey) {
            return WakeAction.PASS_THROUGH to snapshot(nowMs)
        }
        when (phase) {
            KeyPhase.DOWN -> {
                if (keyCode in consumedWakeKeyCodes) {
                    return WakeAction.CONSUME_WAKE to snapshot(nowMs)
                }
                if (isIdle) {
                    isIdle = false
                    lastInteractionMs = nowMs
                    consumedWakeKeyCodes.add(keyCode)
                    return WakeAction.CONSUME_WAKE to snapshot(nowMs)
                }
                if (canCountIdle()) {
                    lastInteractionMs = nowMs
                }
                return WakeAction.PASS_THROUGH to snapshot(nowMs)
            }
            KeyPhase.UP -> {
                if (consumedWakeKeyCodes.remove(keyCode)) {
                    return WakeAction.CONSUME_WAKE to snapshot(nowMs)
                }
                return WakeAction.PASS_THROUGH to snapshot(nowMs)
            }
            KeyPhase.OTHER -> {
                if (isIdle) {
                    isIdle = false
                    lastInteractionMs = nowMs
                    return WakeAction.CONSUME_WAKE to snapshot(nowMs)
                }
                if (canCountIdle()) {
                    lastInteractionMs = nowMs
                }
                return WakeAction.PASS_THROUGH to snapshot(nowMs)
            }
        }
    }

    /** Handles non-key user interactions (pointer/touch/trackball). */
    fun onUserInteraction(nowMs: Long): Pair<WakeAction, IdleSnapshot> {
        if (isIdle) {
            isIdle = false
            lastInteractionMs = nowMs
            return WakeAction.CONSUME_WAKE to snapshot(nowMs)
        }
        if (canCountIdle()) {
            lastInteractionMs = nowMs
        }
        return WakeAction.PASS_THROUGH to snapshot(nowMs)
    }

    fun isInIdle(): Boolean = isIdle && !isSuspended()

    fun isSuspended(): Boolean = !activityResumed || !hasWindowFocus || isScreenOff || isDreaming

    private fun canCountIdle(): Boolean = timeout.enabled && !isSuspended() && !isIdle

    fun snapshot(nowMs: Long): IdleSnapshot {
        val suspended = isSuspended()
        val phase = when {
            suspended -> IdlePhase.SUSPENDED
            isIdle && timeout.enabled -> IdlePhase.IDLE
            else -> IdlePhase.ACTIVE
        }
        val uiAlpha = if (phase == IdlePhase.IDLE) 0f else 1f
        val shouldRenderScene = phase == IdlePhase.ACTIVE && !isObscured && motionEnabled
        val shouldScheduleTimer = canCountIdle()
        val remaining = if (shouldScheduleTimer) {
            val elapsed = (nowMs - lastInteractionMs).coerceAtLeast(0L)
            (timeout.timeoutMs - elapsed).coerceAtLeast(0L)
        } else {
            0L
        }
        val fadeDuration = when {
            !motionEnabled -> INSTANT_MS
            phase == IdlePhase.IDLE -> FADE_OUT_MS
            phase == IdlePhase.ACTIVE -> FADE_IN_MS
            else -> INSTANT_MS
        }
        return IdleSnapshot(
            phase = phase,
            uiAlpha = uiAlpha,
            shouldRenderScene = shouldRenderScene,
            shouldScheduleTimer = shouldScheduleTimer,
            nextTimeoutDelayMs = remaining,
            fadeDurationMs = fadeDuration
        )
    }
}
