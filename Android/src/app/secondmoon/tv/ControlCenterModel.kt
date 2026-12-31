package app.secondmoon.tv

enum class ControlSection {
    DEVICE,
    LAUNCHER
}

enum class ControlActionId(
    val id: String,
    val defaultTitle: String,
    val requiresSettingsPin: Boolean,
    val section: ControlSection
) {
    NETWORK("network", "Network", true, ControlSection.DEVICE),
    SOUND("sound", "Sound", true, ControlSection.DEVICE),
    BLUETOOTH("bluetooth", "Accessories", true, ControlSection.DEVICE),
    INPUTS("inputs", "Inputs", true, ControlSection.DEVICE),
    DISPLAY("display", "Display", true, ControlSection.DEVICE),
    SCREENSAVER("screensaver", "Screensaver", true, ControlSection.DEVICE),
    SLEEP_TIMER("sleep_timer", "Sleep timer", true, ControlSection.DEVICE),
    DO_NOT_DISTURB("do_not_disturb", "Do Not Disturb", true, ControlSection.DEVICE),
    UPDATES("updates", "Updates", true, ControlSection.LAUNCHER),
    STARTUP_DESTINATION("startup_destination", "Startup destination", true, ControlSection.LAUNCHER),
    DEFAULT_HOME("default_home", "Default Home", true, ControlSection.LAUNCHER),
    LAUNCHER_SETTINGS("launcher_settings", "Second Moon settings", false, ControlSection.LAUNCHER),
    ANDROID_SETTINGS("android_settings", "Android TV settings", true, ControlSection.LAUNCHER)
}

enum class NetworkStatus(val label: String?) {
    ETHERNET("Ethernet"),
    WIFI("Wi-Fi"),
    OFFLINE("Offline"),
    UNVALIDATED("No internet"),
    UNKNOWN(null)
}

data class TvInputOption(
    val inputId: String,
    val label: String
)

data class ControlRow(
    val id: ControlActionId,
    val title: String,
    val value: String? = null,
    val available: Boolean = true
) {
    fun accessibilityLabel(): String =
        if (!value.isNullOrBlank()) "$title, $value" else title
}

enum class StartupTargetType(val id: String, val label: String) {
    DOCK("dock", "Dock (default)"),
    ALL_APPS("all_apps", "All apps"),
    APP("app", "App")
}

data class StartupPreference(
    val schemaVersion: Int = CURRENT_SCHEMA_VERSION,
    val type: StartupTargetType = StartupTargetType.DOCK,
    val appComponentId: String? = null
) {
    companion object {
        const val CURRENT_SCHEMA_VERSION = 1
    }

    fun summary(catalog: List<CatalogEntry>, customLabels: Map<String, String>): String = when (type) {
        StartupTargetType.DOCK -> "Dock"
        StartupTargetType.ALL_APPS -> "All apps"
        StartupTargetType.APP -> {
            val id = appComponentId ?: return "Dock"
            val entry = catalog.firstOrNull { it.id == id }
            if (entry != null) CatalogLogic.effectiveLabel(entry, customLabels) else "Unavailable"
        }
    }
}

sealed class StartupDecision {
    object StayOnDock : StartupDecision()
    object OpenAllApps : StartupDecision()
    data class LaunchApp(val componentId: String) : StartupDecision()
}

/** Ensures automatic startup action runs at most once per deliberate cold entry. */
class StartupCoordinator {
    private var consumed = false

    fun suppress() {
        consumed = true
    }

    fun isConsumed(): Boolean = consumed

    fun evaluate(
        preference: StartupPreference,
        isColdEntry: Boolean,
        isInRecovery: Boolean,
        catalogIds: Set<String>,
        hiddenApps: Set<String>,
        lockedApps: Set<String>,
        hasPin: Boolean
    ): StartupDecision {
        if (consumed || !isColdEntry || isInRecovery) return StartupDecision.StayOnDock
        consumed = true
        return when (preference.type) {
            StartupTargetType.DOCK -> StartupDecision.StayOnDock
            StartupTargetType.ALL_APPS -> StartupDecision.OpenAllApps
            StartupTargetType.APP -> {
                val targetId = preference.appComponentId ?: return StartupDecision.StayOnDock
                if (targetId !in catalogIds) return StartupDecision.StayOnDock
                if (targetId in hiddenApps) return StartupDecision.StayOnDock
                if (hasPin && targetId in lockedApps) return StartupDecision.StayOnDock
                StartupDecision.LaunchApp(targetId)
            }
        }
    }
}

object ControlCenterLogic {
    fun visibleRows(rows: List<ControlRow>): List<ControlRow> = rows.filter { it.available }

    fun resolveFocusAfterRefresh(
        previousFocusedId: ControlActionId?,
        previousIndex: Int,
        nextRows: List<ControlRow>
    ): ControlActionId? {
        val visible = visibleRows(nextRows)
        if (visible.isEmpty()) return null
        if (previousFocusedId != null && visible.any { it.id == previousFocusedId }) {
            return previousFocusedId
        }
        val clamped = previousIndex.coerceIn(0, visible.lastIndex)
        return visible[clamped].id
    }

    fun revalidateInput(selectedInputId: String, currentInputs: List<TvInputOption>): TvInputOption? =
        currentInputs.firstOrNull { it.inputId == selectedInputId }
}

/** Backup-ready JSON codec for StartupPreference. Pure Kotlin with no Android dependencies. */
object StartupCodec {
    fun encode(pref: StartupPreference): String = buildString {
        append('{')
        append("\"schemaVersion\":"); append(pref.schemaVersion); append(',')
        append("\"type\":"); appendQuote(pref.type.id); append(',')
        append("\"appComponentId\":")
        val id = pref.appComponentId
        if (id == null) append("null") else appendQuote(id)
        append('}')
    }

    fun decode(json: String): StartupPreference? {
        return try {
            val root = MinimalJson(json).parseRoot() as? Map<*, *> ?: return null
            val schema = (root["schemaVersion"] as? Number)?.toInt() ?: StartupPreference.CURRENT_SCHEMA_VERSION
            if (schema < 1 || schema > StartupPreference.CURRENT_SCHEMA_VERSION) return null
            val rawType = (root["type"] as? String)
                ?.let { id -> StartupTargetType.values().firstOrNull { it.id == id } }
                ?: StartupTargetType.DOCK
            val appId = (root["appComponentId"] as? String)?.takeIf { it.isNotBlank() }
            if (rawType == StartupTargetType.APP && appId == null) {
                StartupPreference(schemaVersion = schema, type = StartupTargetType.DOCK, appComponentId = null)
            } else {
                StartupPreference(schemaVersion = schema, type = rawType, appComponentId = appId)
            }
        } catch (_: Exception) {
            null
        }
    }

    private fun StringBuilder.appendQuote(value: String) {
        append('"')
        for (ch in value) {
            when (ch) {
                '"' -> append("\\\"")
                '\\' -> append("\\\\")
                '\b' -> append("\\b")
                '\u000C' -> append("\\f")
                '\n' -> append("\\n")
                '\r' -> append("\\r")
                '\t' -> append("\\t")
                else -> if (ch.code < 0x20) {
                    append("\\u")
                    append(ch.code.toString(16).padStart(4, '0'))
                } else {
                    append(ch)
                }
            }
        }
        append('"')
    }

    private class MinimalJson(private val src: String) {
        private var pos = 0

        fun parseRoot(): Any? {
            skipWs()
            val value = parseValue()
            skipWs()
            if (pos != src.length) throw IllegalArgumentException("Trailing data")
            return value
        }

        private fun parseValue(): Any? {
            skipWs()
            if (pos >= src.length) throw IllegalArgumentException("Unexpected end")
            return when (src[pos]) {
                '{' -> parseObject()
                '"' -> parseString()
                't' -> parseLiteral("true", true)
                'f' -> parseLiteral("false", false)
                'n' -> parseLiteral("null", null)
                '-', in '0'..'9' -> parseNumber()
                else -> throw IllegalArgumentException("Unexpected char")
            }
        }

        private fun parseObject(): Map<String, Any?> {
            expect('{')
            val map = LinkedHashMap<String, Any?>()
            skipWs()
            if (peek('}')) { pos++; return map }
            while (true) {
                skipWs()
                val key = parseString()
                skipWs()
                expect(':')
                map[key] = parseValue()
                skipWs()
                when {
                    peek(',') -> pos++
                    peek('}') -> { pos++; return map }
                    else -> throw IllegalArgumentException("Expected , or }")
                }
            }
        }

        private fun parseString(): String {
            expect('"')
            val sb = StringBuilder()
            while (pos < src.length) {
                val ch = src[pos++]
                when (ch) {
                    '"' -> return sb.toString()
                    '\\' -> {
                        if (pos >= src.length) throw IllegalArgumentException("Unterminated escape")
                        when (val esc = src[pos++]) {
                            '"' -> sb.append('"')
                            '\\' -> sb.append('\\')
                            '/' -> sb.append('/')
                            'b' -> sb.append('\b')
                            'f' -> sb.append('\u000C')
                            'n' -> sb.append('\n')
                            'r' -> sb.append('\r')
                            't' -> sb.append('\t')
                            'u' -> {
                                if (pos + 4 > src.length) throw IllegalArgumentException("Bad unicode")
                                sb.append(src.substring(pos, pos + 4).toInt(16).toChar())
                                pos += 4
                            }
                            else -> throw IllegalArgumentException("Invalid escape '\\$esc'")
                        }
                    }
                    else -> {
                        if (ch.code < 0x20) throw IllegalArgumentException("Control char")
                        sb.append(ch)
                    }
                }
            }
            throw IllegalArgumentException("Unterminated string")
        }

        private fun parseLiteral(literal: String, value: Any?): Any? {
            if (!src.startsWith(literal, pos)) throw IllegalArgumentException("Expected $literal")
            pos += literal.length
            return value
        }

        private fun parseNumber(): Number {
            val start = pos
            if (peek('-')) pos++
            if (pos >= src.length || src[pos] !in '0'..'9') throw IllegalArgumentException("Invalid number")
            if (src[pos] == '0') pos++ else while (pos < src.length && src[pos] in '0'..'9') pos++
            val text = src.substring(start, pos)
            return text.toLong()
        }

        private fun skipWs() {
            while (pos < src.length && src[pos] in charArrayOf(' ', '\t', '\r', '\n')) pos++
        }

        private fun peek(c: Char): Boolean = pos < src.length && src[pos] == c

        private fun expect(c: Char) {
            if (!peek(c)) throw IllegalArgumentException("Expected $c")
            pos++
        }
    }
}
