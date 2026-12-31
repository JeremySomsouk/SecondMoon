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

sealed interface StartupDecision {
    data object StayOnDock : StartupDecision
    data object OpenAllApps : StartupDecision
    data class LaunchApp(val componentId: String) : StartupDecision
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
internal object StartupCodec {
    fun encode(pref: StartupPreference): String = buildString {
        append('{')
        append("\"schemaVersion\":"); append(pref.schemaVersion); append(',')
        append("\"type\":"); MiniJson.appendQuoted(this, pref.type.id); append(',')
        append("\"appComponentId\":")
        val id = pref.appComponentId
        if (id == null) append("null") else MiniJson.appendQuoted(this, id)
        append('}')
    }

    fun decode(json: String): StartupPreference? =
        MiniJson.parseObjectOrNull(json)?.let(::decodeFromMap)

    fun decodeFromMap(root: Map<*, *>): StartupPreference? {
        val schema = (root["schemaVersion"] as? Number)?.toInt() ?: StartupPreference.CURRENT_SCHEMA_VERSION
        if (schema < 1 || schema > StartupPreference.CURRENT_SCHEMA_VERSION) return null
        val rawType = (root["type"] as? String)
            ?.let { id -> StartupTargetType.entries.firstOrNull { it.id == id } }
            ?: StartupTargetType.DOCK
        val appId = (root["appComponentId"] as? String)?.takeIf { it.isNotBlank() }
        return if (rawType == StartupTargetType.APP && appId == null) {
            StartupPreference(schemaVersion = schema, type = StartupTargetType.DOCK, appComponentId = null)
        } else {
            StartupPreference(schemaVersion = schema, type = rawType, appComponentId = appId)
        }
    }
}
