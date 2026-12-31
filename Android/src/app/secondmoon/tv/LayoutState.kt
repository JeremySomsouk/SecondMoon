package app.secondmoon.tv

enum class GridDensity(val columns: Int, val label: String) {
    COMFORTABLE(3, "Comfortable (3 columns)"),
    STANDARD(4, "Standard (4 columns)"),
    COMPACT(5, "Compact (5 columns)")
}

data class LaunchStats(
    val count: Int = 0,
    val lastLaunchedAt: Long = 0L
)

data class AppFolder(
    val id: String,
    val name: String,
    val apps: List<String> = emptyList(),
    val sortMode: SortMode = SortMode.MANUAL
)

sealed interface PinResult {
    data class Updated(val state: LayoutState) : PinResult
    data class DockFull(val currentPins: List<String>) : PinResult
}

data class LayoutState(
    val schemaVersion: Int = CURRENT_SCHEMA_VERSION,
    val initialized: Boolean = false,
    val pinnedApps: List<String> = emptyList(),
    val dockCapacity: Int = DEFAULT_DOCK_CAPACITY,
    val gridDensity: GridDensity = GridDensity.STANDARD,
    val allAppsOrder: List<String> = emptyList(),
    val allAppsSort: SortMode = SortMode.ALPHABETICAL,
    val hiddenApps: Set<String> = emptySet(),
    val folders: List<AppFolder> = emptyList(),
    val customLabels: Map<String, String> = emptyMap(),
    val customArtwork: Map<String, String> = emptyMap(),
    val includeSideloaded: Boolean = false,
    val showGamesCategory: Boolean = true,
    val launchHistory: Map<String, LaunchStats> = emptyMap()
) {
    companion object {
        const val CURRENT_SCHEMA_VERSION = 1
        const val DEFAULT_DOCK_CAPACITY = 5
        const val MIN_DOCK_CAPACITY = 3
        const val MAX_DOCK_CAPACITY = 10
    }

    fun seedIfNeeded(catalog: List<CatalogEntry>): LayoutState {
        if (initialized || catalog.isEmpty()) return this
        val capacity = dockCapacity.coerceIn(MIN_DOCK_CAPACITY, MAX_DOCK_CAPACITY)
        val seedPins = catalog
            .filter { it.id !in hiddenApps }
            .distinctBy { it.id }
            .take(capacity)
            .map { it.id }
        return copy(initialized = true, pinnedApps = seedPins, dockCapacity = capacity)
    }

    fun resolvedDock(catalog: List<CatalogEntry>): List<CatalogEntry> {
        val byId = catalog.associateBy { it.id }
        val limit = dockCapacity.coerceIn(MIN_DOCK_CAPACITY, MAX_DOCK_CAPACITY)
        val seen = mutableSetOf<String>()
        val result = ArrayList<CatalogEntry>(limit)
        for (id in pinnedApps) {
            if (id in hiddenApps || !seen.add(id)) continue
            val entry = byId[id] ?: continue
            result.add(entry)
            if (result.size >= limit) break
        }
        return result
    }

    fun isPinned(componentId: String): Boolean = componentId in pinnedApps

    fun pinApp(componentId: String, availableIds: Set<String>? = null): PinResult {
        if (componentId in hiddenApps) return PinResult.Updated(this)
        if (availableIds != null && componentId !in availableIds) return PinResult.Updated(this)
        if (componentId in pinnedApps) return PinResult.Updated(this)
        val capacity = dockCapacity.coerceIn(MIN_DOCK_CAPACITY, MAX_DOCK_CAPACITY)
        val count = if (availableIds != null) {
            pinnedApps.count { it !in hiddenApps && it in availableIds }
        } else {
            pinnedApps.size
        }
        if (count >= capacity) {
            return PinResult.DockFull(pinnedApps)
        }
        return PinResult.Updated(copy(initialized = true, pinnedApps = pinnedApps + componentId))
    }

    fun expandAndPin(componentId: String, catalog: List<CatalogEntry>): LayoutState {
        if (dockCapacity >= MAX_DOCK_CAPACITY || componentId in hiddenApps || isPinned(componentId)) return this
        if (catalog.none { it.id == componentId }) return this
        val visible = resolvedDock(catalog).map { it.id }
        val missing = pinnedApps.filterNot { it in visible || it in hiddenApps }
        return copy(
            initialized = true,
            dockCapacity = dockCapacity + 1,
            pinnedApps = visible + componentId + missing
        )
    }

    fun replacePin(targetId: String, newId: String): LayoutState {
        if (newId in hiddenApps || targetId == newId) return this
        val targetIndex = pinnedApps.indexOf(targetId)
        if (targetIndex < 0) return this
        val updated = pinnedApps.toMutableList()
        val existingNewIndex = updated.indexOf(newId)
        if (existingNewIndex >= 0) {
            updated[targetIndex] = newId
            updated[existingNewIndex] = targetId
        } else {
            updated[targetIndex] = newId
        }
        return copy(initialized = true, pinnedApps = updated)
    }

    fun unpinApp(componentId: String): LayoutState {
        if (componentId !in pinnedApps) return this
        return copy(initialized = true, pinnedApps = pinnedApps.filter { it != componentId })
    }

    fun movePin(componentId: String, delta: Int, visibleIds: List<String>? = null): LayoutState {
        if (delta == 0) return this
        val from = pinnedApps.indexOf(componentId)
        if (from < 0) return this
        val updated = pinnedApps.toMutableList()
        if (visibleIds != null) {
            val visibleFrom = visibleIds.indexOf(componentId)
            if (visibleFrom < 0) return this
            val visibleTo = (visibleFrom + delta).coerceIn(0, visibleIds.lastIndex)
            if (visibleTo == visibleFrom) return this
            val partnerId = visibleIds[visibleTo]
            val to = updated.indexOf(partnerId)
            if (to < 0) return this
            updated.removeAt(from)
            updated.add(to, componentId)
        } else {
            val to = (from + delta).coerceIn(0, updated.lastIndex)
            if (to == from) return this
            updated.removeAt(from)
            updated.add(to, componentId)
        }
        return copy(initialized = true, pinnedApps = updated)
    }

    fun setDockCapacity(capacity: Int): LayoutState {
        val clamped = capacity.coerceIn(MIN_DOCK_CAPACITY, MAX_DOCK_CAPACITY)
        val trimmed = if (pinnedApps.size > clamped) pinnedApps.take(clamped) else pinnedApps
        return copy(dockCapacity = clamped, pinnedApps = trimmed)
    }

    fun setGridDensity(density: GridDensity): LayoutState = copy(gridDensity = density)

    fun setAllAppsSort(mode: SortMode): LayoutState = copy(allAppsSort = mode)

    fun moveInAllApps(componentId: String, delta: Int, visibleIds: List<String>): LayoutState {
        if (delta == 0) return this
        val currentIndex = visibleIds.indexOf(componentId)
        if (currentIndex < 0) return this
        val targetIndex = (currentIndex + delta).coerceIn(0, visibleIds.lastIndex)
        if (targetIndex == currentIndex) return this
        val reorderedVisible = visibleIds.toMutableList()
        reorderedVisible.removeAt(currentIndex)
        reorderedVisible.add(targetIndex, componentId)
        val visibleSet = visibleIds.toSet()
        val preserved = allAppsOrder.filter { it !in visibleSet }
        return copy(
            allAppsSort = SortMode.MANUAL,
            allAppsOrder = reorderedVisible + preserved
        )
    }

    fun hideApp(componentId: String): LayoutState {
        val updatedFolders = folders.map { folder ->
            if (componentId in folder.apps) folder.copy(apps = folder.apps.filter { it != componentId }) else folder
        }
        return copy(
            initialized = true,
            hiddenApps = hiddenApps + componentId,
            pinnedApps = pinnedApps.filter { it != componentId },
            folders = updatedFolders
        )
    }

    fun restoreApp(componentId: String): LayoutState {
        if (componentId !in hiddenApps) return this
        return copy(hiddenApps = hiddenApps - componentId)
    }

    fun restoreAllHidden(): LayoutState {
        if (hiddenApps.isEmpty()) return this
        return copy(hiddenApps = emptySet())
    }

    fun createFolder(name: String, initialAppId: String? = null): LayoutState {
        val trimmed = name.trim()
        if (trimmed.isEmpty()) return this
        val existingIds = folders.mapTo(mutableSetOf()) { it.id }
        var nextNum = 1
        while ("folder_$nextNum" in existingIds) nextNum++
        val initialApps = if (initialAppId != null && initialAppId !in hiddenApps) listOf(initialAppId) else emptyList()
        return copy(folders = folders + AppFolder("folder_$nextNum", trimmed, initialApps, SortMode.MANUAL))
    }

    fun renameFolder(folderId: String, newName: String): LayoutState {
        val trimmed = newName.trim()
        if (trimmed.isEmpty()) return this
        return copy(folders = folders.map { if (it.id == folderId) it.copy(name = trimmed) else it })
    }

    fun deleteFolder(folderId: String): LayoutState =
        copy(folders = folders.filter { it.id != folderId })

    fun addAppToFolder(folderId: String, componentId: String): LayoutState {
        if (componentId in hiddenApps) return this
        return copy(folders = folders.map { folder ->
            if (folder.id == folderId && componentId !in folder.apps) {
                folder.copy(apps = folder.apps + componentId)
            } else {
                folder
            }
        })
    }

    fun removeAppFromFolder(folderId: String, componentId: String): LayoutState =
        copy(folders = folders.map { folder ->
            if (folder.id == folderId) folder.copy(apps = folder.apps.filter { it != componentId }) else folder
        })

    fun setFolderSort(folderId: String, mode: SortMode): LayoutState =
        copy(folders = folders.map { folder ->
            if (folder.id == folderId) folder.copy(sortMode = mode) else folder
        })

    fun moveInFolder(folderId: String, componentId: String, delta: Int, visibleIds: List<String>): LayoutState {
        if (delta == 0) return this
        val folder = folders.firstOrNull { it.id == folderId } ?: return this
        val currentIndex = visibleIds.indexOf(componentId)
        if (currentIndex < 0) return this
        val targetIndex = (currentIndex + delta).coerceIn(0, visibleIds.lastIndex)
        if (targetIndex == currentIndex) return this
        val reorderedVisible = visibleIds.toMutableList()
        reorderedVisible.removeAt(currentIndex)
        reorderedVisible.add(targetIndex, componentId)
        val visibleSet = visibleIds.toSet()
        val preserved = folder.apps.filter { it !in visibleSet }
        return copy(folders = folders.map {
            if (it.id == folderId) it.copy(apps = reorderedVisible + preserved, sortMode = SortMode.MANUAL) else it
        })
    }

    fun setCustomLabel(componentId: String, label: String?): LayoutState {
        val trimmed = label?.trim()
        val next = if (trimmed.isNullOrEmpty()) customLabels - componentId else customLabels + (componentId to trimmed)
        return copy(customLabels = next)
    }

    fun setCustomArtwork(componentId: String, path: String?): LayoutState {
        val trimmed = path?.trim()
        val next = if (trimmed.isNullOrEmpty()) customArtwork - componentId else customArtwork + (componentId to trimmed)
        return copy(customArtwork = next)
    }

    fun setIncludeSideloaded(enabled: Boolean): LayoutState = copy(includeSideloaded = enabled)

    fun setShowGamesCategory(enabled: Boolean): LayoutState = copy(showGamesCategory = enabled)

    fun recordLaunch(componentId: String, timestampMs: Long): LayoutState {
        val prev = launchHistory[componentId] ?: LaunchStats()
        val updated = LaunchStats(count = prev.count + 1, lastLaunchedAt = timestampMs)
        return copy(launchHistory = launchHistory + (componentId to updated))
    }

    fun clearLaunchHistory(): LayoutState = copy(launchHistory = emptyMap())
}

/** An isolated draft. Back discards it and Save merges only the dock into the latest layout. */
internal class HomeSelection(layout: LayoutState, entries: List<CatalogEntry>) {
    private val choices = entries.mapTo(mutableSetOf()) { it.id } - layout.hiddenApps
    private val original = layout.resolvedDock(entries).map { it.id }
    var order: List<String> = original
        private set

    fun toggle(id: String): Boolean {
        if (id !in choices) return false
        order = when {
            id in order -> order - id
            order.size < LayoutState.MAX_DOCK_CAPACITY -> order + id
            else -> return false
        }
        return true
    }

    fun clear() { order = emptyList() }

    fun save(current: LayoutState): LayoutState {
        if (order == original) return current
        val selected = order.filterNot { it in current.hiddenApps }
        // Packages temporarily missing during an update must not displace the new choices.
        val missing = current.pinnedApps.filterNot { it in choices || it in current.hiddenApps }
        return current.copy(
            initialized = true,
            pinnedApps = selected + missing,
            dockCapacity = maxOf(current.dockCapacity, selected.size)
        )
    }
}
