package app.secondmoon.tv

/** Physical D-pad directions used by Sandwalk. Never mirrored in RTL layouts. */
enum class SandwalkDirection(val label: String, val arrow: String) {
    UP("Up", "↑"),
    DOWN("Down", "↓"),
    LEFT("Left", "←"),
    RIGHT("Right", "→");

    companion object {
        fun fromKeyName(raw: String): SandwalkDirection? = when (raw) {
            "UP" -> UP
            "DOWN" -> DOWN
            "LEFT" -> LEFT
            "RIGHT" -> RIGHT
            else -> null
        }
    }
}

/** An ordered pair of physical directions (16 total combinations). */
data class SandwalkRoute(
    val first: SandwalkDirection,
    val second: SandwalkDirection
) {
    val key: String
        get() = "${first.name}_${second.name}"

    val displayLabel: String
        get() = "${first.label} → ${second.label}"

    val compactLabel: String
        get() = "${first.arrow}${second.arrow}"

    companion object {
        val ALL: List<SandwalkRoute> = buildList(SandwalkDirection.entries.size * SandwalkDirection.entries.size) {
            for (first in SandwalkDirection.entries) {
                for (second in SandwalkDirection.entries) {
                    add(SandwalkRoute(first, second))
                }
            }
        }

        private val BY_KEY: Map<String, SandwalkRoute> = ALL.associateBy { it.key }
        private val BY_FIRST: List<List<SandwalkRoute>> = SandwalkDirection.entries.map { first ->
            SandwalkDirection.entries.map { second -> SandwalkRoute(first, second) }
        }

        fun fromKey(raw: String): SandwalkRoute? = BY_KEY[raw]

        fun forFirst(first: SandwalkDirection): List<SandwalkRoute> = BY_FIRST[first.ordinal]
    }
}

/** Persisted Sandwalk configuration. Kept completely separate from privacy credentials. */
data class SandwalkState(
    val schemaVersion: Int = CURRENT_SCHEMA_VERSION,
    val enabled: Boolean = false,
    val routes: Map<SandwalkRoute, String> = emptyMap()
) {
    companion object {
        const val CURRENT_SCHEMA_VERSION = 1
    }

    val ready: Boolean get() = enabled && routes.isNotEmpty()

    val assignedCount: Int
        get() = routes.size

    fun componentAt(route: SandwalkRoute): String? = routes[route]

    fun isOccupied(route: SandwalkRoute): Boolean = routes.containsKey(route)

    fun routesFor(componentId: String): List<SandwalkRoute> =
        SandwalkRoute.ALL.filter { routes[it] == componentId }

    fun assign(route: SandwalkRoute, componentId: String): SandwalkState {
        val cleaned = componentId.trim()
        if (cleaned.isEmpty()) return this
        val next = LinkedHashMap(routes)
        next[route] = cleaned
        return copy(routes = next)
    }

    fun clear(route: SandwalkRoute): SandwalkState {
        if (!routes.containsKey(route)) return this
        val next = LinkedHashMap(routes)
        next.remove(route)
        return copy(routes = next)
    }

    fun setEnabled(enabled: Boolean): SandwalkState = copy(enabled = enabled)
}

enum class SandwalkPhase {
    CLOSED,
    MAP,
    PATH,
    LAUNCHING
}

/** Display/launch resolution for a single Sandwalk slot. Never exposes hidden app names. */
sealed interface SandwalkSlotStatus {
    data object Empty : SandwalkSlotStatus
    data class Available(
        val componentId: String,
        val label: String,
        val locked: Boolean
    ) : SandwalkSlotStatus
    data class Unavailable(val componentId: String) : SandwalkSlotStatus
    data object Hidden : SandwalkSlotStatus

    fun displayText(): String = when (this) {
        Empty -> "Empty"
        Hidden -> "Empty"
        is Unavailable -> "Unavailable"
        is Available -> if (locked) "$label · Locked" else label
    }

    fun accessibilityText(): String = when (this) {
        Empty -> "empty slot"
        Hidden -> "empty slot"
        is Unavailable -> "unavailable app"
        is Available -> if (locked) "$label, locked" else label
    }
}

/** Transient UI/input session state for Sandwalk. Always discarded on pause/Home/restart. */
data class SandwalkSession(
    val phase: SandwalkPhase = SandwalkPhase.CLOSED,
    val first: SandwalkDirection? = null,
    val second: SandwalkDirection? = null,
    val practiceMode: Boolean = false,
    val heldDirections: Set<SandwalkDirection> = emptySet(),
    val statusMessage: String? = null
) {
    fun selectedRoute(): SandwalkRoute? =
        if (phase == SandwalkPhase.PATH && first != null && second != null) SandwalkRoute(first, second) else null

    val isOpen: Boolean
        get() = phase != SandwalkPhase.CLOSED
}

sealed interface SandwalkAction {
    data object None : SandwalkAction
    data object Opened : SandwalkAction
    data object Closed : SandwalkAction
    data object ReturnedToMap : SandwalkAction
    data class PathSelected(val first: SandwalkDirection) : SandwalkAction
    data class Launch(val route: SandwalkRoute, val componentId: String) : SandwalkAction
    data class PracticeHit(val route: SandwalkRoute, val status: SandwalkSlotStatus) : SandwalkAction
    data class SlotUnavailable(val route: SandwalkRoute, val status: SandwalkSlotStatus) : SandwalkAction
    data object OpenManagement : SandwalkAction
}

/** Pure state machine and resolution rules for Sandwalk shortcuts. */
object SandwalkLogic {
    fun resolveSlot(
        componentId: String?,
        catalogById: Map<String, CatalogEntry>,
        layout: LayoutState,
        lockedAppIds: Set<String>,
        hasPin: Boolean
    ): SandwalkSlotStatus {
        val id = componentId?.trim()
        if (id.isNullOrEmpty()) return SandwalkSlotStatus.Empty
        if (id in layout.hiddenApps) return SandwalkSlotStatus.Hidden
        val entry = catalogById[id] ?: return SandwalkSlotStatus.Unavailable(id)
        val label = CatalogLogic.effectiveLabel(entry, layout.customLabels)
        return SandwalkSlotStatus.Available(
            componentId = id,
            label = label,
            locked = hasPin && id in lockedAppIds
        )
    }

    fun visibleSlotSummary(
        first: SandwalkDirection,
        state: SandwalkState,
        catalogById: Map<String, CatalogEntry>,
        layout: LayoutState,
        lockedAppIds: Set<String>,
        hasPin: Boolean
    ): List<String> {
        val labels = ArrayList<String>()
        for (route in SandwalkRoute.forFirst(first)) {
            when (val status = resolveSlot(state.routes[route], catalogById, layout, lockedAppIds, hasPin)) {
                is SandwalkSlotStatus.Available -> labels.add("${route.second.arrow} ${status.label}")
                is SandwalkSlotStatus.Unavailable -> labels.add("${route.second.arrow} Unavailable")
                SandwalkSlotStatus.Empty,
                SandwalkSlotStatus.Hidden -> Unit
            }
        }
        return labels
    }

    fun open(
        state: SandwalkState,
        practice: Boolean = false,
        initialHeld: Set<SandwalkDirection> = emptySet()
    ): Pair<SandwalkSession, SandwalkAction> {
        if (!practice && !state.enabled) return SandwalkSession() to SandwalkAction.None
        val session = SandwalkSession(
            phase = SandwalkPhase.MAP,
            first = null,
            second = null,
            practiceMode = practice,
            heldDirections = initialHeld,
            statusMessage = null
        )
        return session to SandwalkAction.Opened
    }

    fun onDirectionDown(
        session: SandwalkSession,
        direction: SandwalkDirection,
        repeatCount: Int,
        state: SandwalkState,
        catalogById: Map<String, CatalogEntry>,
        layout: LayoutState,
        lockedAppIds: Set<String>,
        hasPin: Boolean
    ): Pair<SandwalkSession, SandwalkAction> {
        if (session.phase == SandwalkPhase.CLOSED || session.phase == SandwalkPhase.LAUNCHING) {
            return session to SandwalkAction.None
        }
        if (repeatCount > 0 || direction in session.heldDirections) {
            return session to SandwalkAction.None
        }
        val held = session.heldDirections + direction
        return when (session.phase) {
            SandwalkPhase.MAP -> {
                val next = session.copy(
                    phase = SandwalkPhase.PATH,
                    first = direction,
                    second = null,
                    heldDirections = held,
                    statusMessage = null
                )
                next to SandwalkAction.PathSelected(direction)
            }
            SandwalkPhase.PATH -> {
                val first = session.first ?: return session.copy(heldDirections = held) to SandwalkAction.None
                val route = SandwalkRoute(first, direction)
                val status = resolveSlot(state.routes[route], catalogById, layout, lockedAppIds, hasPin)
                if (session.practiceMode) {
                    val msg = when (status) {
                        is SandwalkSlotStatus.Available ->
                            if (status.locked) "Practice: ${route.displayLabel} → ${status.label} (locked, not launched)"
                            else "Practice: ${route.displayLabel} → ${status.label} (not launched)"
                        is SandwalkSlotStatus.Unavailable ->
                            "Practice: ${route.displayLabel} → Unavailable (saved route kept)"
                        SandwalkSlotStatus.Empty,
                        SandwalkSlotStatus.Hidden ->
                            "Practice: ${route.displayLabel} → Empty slot"
                    }
                    val next = session.copy(
                        second = direction,
                        heldDirections = held,
                        statusMessage = msg
                    )
                    next to SandwalkAction.PracticeHit(route, status)
                } else {
                    when (status) {
                        is SandwalkSlotStatus.Available -> {
                            val next = session.copy(
                                phase = SandwalkPhase.LAUNCHING,
                                second = direction,
                                heldDirections = held,
                                statusMessage = "Opening ${status.label}…"
                            )
                            next to SandwalkAction.Launch(route, status.componentId)
                        }
                        is SandwalkSlotStatus.Unavailable -> {
                            val next = session.copy(
                                second = direction,
                                heldDirections = held,
                                statusMessage = "${route.displayLabel}: Unavailable — saved route kept. Press OK to edit."
                            )
                            next to SandwalkAction.SlotUnavailable(route, status)
                        }
                        SandwalkSlotStatus.Empty,
                        SandwalkSlotStatus.Hidden -> {
                            val next = session.copy(
                                second = direction,
                                heldDirections = held,
                                statusMessage = "${route.displayLabel}: Empty — press OK to assign."
                            )
                            next to SandwalkAction.SlotUnavailable(route, status)
                        }
                    }
                }
            }
            SandwalkPhase.CLOSED,
            SandwalkPhase.LAUNCHING -> session to SandwalkAction.None
        }
    }

    fun onDirectionUp(session: SandwalkSession, direction: SandwalkDirection): SandwalkSession {
        if (direction !in session.heldDirections) return session
        return session.copy(heldDirections = session.heldDirections - direction)
    }

    fun onConfirm(session: SandwalkSession): Pair<SandwalkSession, SandwalkAction> {
        return when (session.phase) {
            SandwalkPhase.MAP,
            SandwalkPhase.PATH -> session to SandwalkAction.OpenManagement
            SandwalkPhase.CLOSED,
            SandwalkPhase.LAUNCHING -> session to SandwalkAction.None
        }
    }

    fun onBack(session: SandwalkSession): Pair<SandwalkSession, SandwalkAction> {
        return when (session.phase) {
            SandwalkPhase.CLOSED -> session to SandwalkAction.None
            SandwalkPhase.PATH -> session.copy(
                phase = SandwalkPhase.MAP,
                first = null,
                second = null,
                statusMessage = null
            ) to SandwalkAction.ReturnedToMap
            SandwalkPhase.MAP,
            SandwalkPhase.LAUNCHING -> SandwalkSession() to SandwalkAction.Closed
        }
    }

    fun onLaunchUnavailable(
        session: SandwalkSession,
        route: SandwalkRoute
    ): SandwalkSession {
        if (session.phase != SandwalkPhase.LAUNCHING) return session
        return session.copy(
            phase = SandwalkPhase.PATH,
            first = route.first,
            second = route.second,
            statusMessage = "${route.displayLabel}: Unavailable — saved route kept. Press OK to edit."
        )
    }

    fun discard(): SandwalkSession = SandwalkSession()

    /** Exports routes using the shared v0.7/v0.8 backup key contract ("<FIRST>_<SECOND>" -> ComponentName). */
    fun toBackupRoutesMap(state: SandwalkState): Map<String, String> {
        val out = LinkedHashMap<String, String>()
        for (route in SandwalkRoute.ALL) {
            val component = state.routes[route] ?: continue
            out[route.key] = component
        }
        return out
    }

    /**
     * Replaces routes in [current] from a validated backup map while preserving the enabled flag.
     * Returns null if any key or component name fails strict validation.
     */
    fun applyBackupRoutesMap(current: SandwalkState, routesMap: Map<String, String>): SandwalkState? {
        val parsed = LinkedHashMap<SandwalkRoute, String>()
        for ((key, component) in routesMap) {
            val route = SandwalkRoute.fromKey(key) ?: return null
            if (component.isBlank() || component.any { it.isWhitespace() || it.code < 0x20 }) return null
            val slash = component.indexOf('/')
            if (slash <= 0 || slash != component.lastIndexOf('/') || slash == component.lastIndex) return null
            parsed[route] = component
        }
        return current.copy(routes = parsed)
    }

    fun pathAnnouncement(
        first: SandwalkDirection,
        state: SandwalkState,
        catalogById: Map<String, CatalogEntry>,
        layout: LayoutState,
        lockedAppIds: Set<String>,
        hasPin: Boolean
    ): String {
        val parts = SandwalkDirection.entries.map { second ->
            val route = SandwalkRoute(first, second)
            val status = resolveSlot(state.routes[route], catalogById, layout, lockedAppIds, hasPin)
            "${second.label}: ${status.accessibilityText()}"
        }
        return "${first.label} path. ${parts.joinToString(", ")}"
    }

    fun mapAnnouncement(
        state: SandwalkState,
        catalogById: Map<String, CatalogEntry>,
        layout: LayoutState,
        lockedAppIds: Set<String>,
        hasPin: Boolean,
        practiceMode: Boolean
    ): String {
        val header = if (practiceMode) "Sandwalk practice mode." else "Sandwalk map."
        val arms = SandwalkDirection.entries.map { dir ->
            val count = SandwalkRoute.forFirst(dir).count { route ->
                val status = resolveSlot(state.routes[route], catalogById, layout, lockedAppIds, hasPin)
                status is SandwalkSlotStatus.Available
            }
            if (count == 0) "${dir.label}: empty" else "${dir.label}: $count assigned"
        }
        return "$header ${arms.joinToString(", ")}. Choose a direction, press OK to edit, or Back to close."
    }
}
