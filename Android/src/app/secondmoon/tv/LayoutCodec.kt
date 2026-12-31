package app.secondmoon.tv

internal object LayoutCodec {
    fun encode(state: LayoutState): String = buildString {
        append('{')
        field("schemaVersion", state.schemaVersion); comma()
        field("initialized", state.initialized); comma()
        fieldStringList("pinnedApps", state.pinnedApps); comma()
        field("dockCapacity", state.dockCapacity); comma()
        fieldString("gridDensity", state.gridDensity.name); comma()
        fieldStringList("allAppsOrder", state.allAppsOrder); comma()
        fieldString("allAppsSort", state.allAppsSort.name); comma()
        fieldStringList("hiddenApps", state.hiddenApps.sorted()); comma()
        append("\"folders\":[")
        state.folders.forEachIndexed { i, folder ->
            if (i > 0) append(',')
            append('{')
            fieldString("id", folder.id); comma()
            fieldString("name", folder.name); comma()
            fieldStringList("apps", folder.apps); comma()
            fieldString("sortMode", folder.sortMode.name)
            append('}')
        }
        append(']'); comma()
        fieldStringMap("customLabels", state.customLabels); comma()
        fieldStringMap("customArtwork", state.customArtwork); comma()
        field("includeSideloaded", state.includeSideloaded); comma()
        field("showGamesCategory", state.showGamesCategory); comma()
        append("\"launchHistory\":{")
        var first = true
        for ((id, stats) in state.launchHistory.toSortedMap()) {
            if (!first) append(',')
            first = false
            MiniJson.appendQuoted(this, id)
            append(":{")
            field("count", stats.count); comma()
            field("lastLaunchedAt", stats.lastLaunchedAt)
            append('}')
        }
        append('}')
        append('}')
    }

    fun decode(json: String): LayoutState? =
        MiniJson.parseObjectOrNull(json)?.let(::decodeFromMap)

    fun decodeFromMap(root: Map<*, *>): LayoutState? {
        val schema = (root["schemaVersion"] as? Number)?.toInt() ?: LayoutState.CURRENT_SCHEMA_VERSION
        if (schema > LayoutState.CURRENT_SCHEMA_VERSION || schema < 1) return null
        val initialized = root["initialized"] as? Boolean ?: false
        val pinnedApps = asStringList(root["pinnedApps"]).distinct()
        val dockCapacity = ((root["dockCapacity"] as? Number)?.toInt() ?: LayoutState.DEFAULT_DOCK_CAPACITY)
            .coerceIn(LayoutState.MIN_DOCK_CAPACITY, LayoutState.MAX_DOCK_CAPACITY)
        val gridDensity = (root["gridDensity"] as? String)
            ?.let { name -> GridDensity.entries.firstOrNull { it.name == name } }
            ?: GridDensity.STANDARD
        val allAppsOrder = asStringList(root["allAppsOrder"]).distinct()
        val allAppsSort = parseSortMode(root["allAppsSort"]) ?: SortMode.ALPHABETICAL
        val hiddenApps = asStringList(root["hiddenApps"]).toSet()
        val folders = (root["folders"] as? List<*>)?.mapNotNull { raw ->
            val obj = raw as? Map<*, *> ?: return@mapNotNull null
            val id = obj["id"] as? String ?: return@mapNotNull null
            val name = obj["name"] as? String ?: return@mapNotNull null
            if (id.isBlank() || name.isBlank()) return@mapNotNull null
            AppFolder(
                id = id,
                name = name,
                apps = asStringList(obj["apps"]).distinct(),
                sortMode = parseSortMode(obj["sortMode"]) ?: SortMode.MANUAL,
            )
        } ?: emptyList()
        val customLabels = asStringMap(root["customLabels"])
        val customArtwork = asStringMap(root["customArtwork"])
        val includeSideloaded = root["includeSideloaded"] as? Boolean ?: false
        val showGamesCategory = root["showGamesCategory"] as? Boolean ?: true
        val launchHistory = buildMap {
            val map = root["launchHistory"] as? Map<*, *> ?: return@buildMap
            for ((k, v) in map) {
                val key = k as? String ?: continue
                val obj = v as? Map<*, *> ?: continue
                val count = ((obj["count"] as? Number)?.toInt() ?: 0).coerceAtLeast(0)
                val last = ((obj["lastLaunchedAt"] as? Number)?.toLong() ?: 0L).coerceAtLeast(0L)
                if (count > 0 || last > 0L) put(key, LaunchStats(count, last))
            }
        }
        return LayoutState(
            schemaVersion = schema,
            initialized = initialized,
            pinnedApps = pinnedApps,
            dockCapacity = dockCapacity,
            gridDensity = gridDensity,
            allAppsOrder = allAppsOrder,
            allAppsSort = allAppsSort,
            hiddenApps = hiddenApps,
            folders = folders,
            customLabels = customLabels,
            customArtwork = customArtwork,
            includeSideloaded = includeSideloaded,
            showGamesCategory = showGamesCategory,
            launchHistory = launchHistory,
        )
    }

    private fun parseSortMode(raw: Any?): SortMode? =
        (raw as? String)?.let { name -> SortMode.entries.firstOrNull { it.name == name } }

    private fun asStringList(raw: Any?): List<String> =
        (raw as? List<*>)?.mapNotNull { it as? String } ?: emptyList()

    private fun asStringMap(raw: Any?): Map<String, String> = buildMap {
        val map = raw as? Map<*, *> ?: return@buildMap
        for ((k, v) in map) {
            if (k is String && v is String) put(k, v)
        }
    }

    private fun StringBuilder.comma() {
        append(',')
    }

    private fun StringBuilder.field(key: String, value: Int) {
        MiniJson.appendQuoted(this, key); append(':'); append(value)
    }

    private fun StringBuilder.field(key: String, value: Long) {
        MiniJson.appendQuoted(this, key); append(':'); append(value)
    }

    private fun StringBuilder.field(key: String, value: Boolean) {
        MiniJson.appendQuoted(this, key); append(':'); append(value)
    }

    private fun StringBuilder.fieldString(key: String, value: String) {
        MiniJson.appendQuoted(this, key); append(':'); MiniJson.appendQuoted(this, value)
    }

    private fun StringBuilder.fieldStringList(key: String, values: List<String>) {
        MiniJson.appendQuoted(this, key); append(":[")
        values.forEachIndexed { i, v ->
            if (i > 0) append(',')
            MiniJson.appendQuoted(this, v)
        }
        append(']')
    }

    private fun StringBuilder.fieldStringMap(key: String, map: Map<String, String>) {
        MiniJson.appendQuoted(this, key); append(":{")
        var first = true
        for ((k, v) in map.toSortedMap()) {
            if (!first) append(',')
            first = false
            MiniJson.appendQuoted(this, k); append(':'); MiniJson.appendQuoted(this, v)
        }
        append('}')
    }
}
