package app.secondmoon.tv

/**
 * JSON codec for SandwalkState matching the v0.7/v0.8 shared schema contract:
 * routes are stored as a JSON map of "<FIRST>_<SECOND>" (UP/DOWN/LEFT/RIGHT)
 * to canonical Android ComponentName.flattenToString() strings.
 * Pure Kotlin with no Android dependencies.
 */
internal object SandwalkCodec {
    fun encode(state: SandwalkState): String = buildString {
        append('{')
        append("\"schemaVersion\":"); append(state.schemaVersion); append(',')
        append("\"enabled\":"); append(state.enabled); append(',')
        append("\"routes\":"); appendRoutesObject(state.routes)
        append('}')
    }

    fun encodeRoutesMap(routes: Map<SandwalkRoute, String>): String = buildString {
        appendRoutesObject(routes)
    }

    fun decode(json: String): SandwalkState? =
        MiniJson.parseObjectOrNull(json)?.let(::decodeFromMap)

    fun decodeFromMap(root: Map<*, *>): SandwalkState? {
        if (!root.containsKey("schemaVersion") && !root.containsKey("routes") && !root.containsKey("enabled")) {
            if (root.isEmpty()) return SandwalkState()
            val bareRoutes = decodeRoutesObject(root)
            return SandwalkState(
                schemaVersion = SandwalkState.CURRENT_SCHEMA_VERSION,
                enabled = false,
                routes = bareRoutes,
            )
        }
        val schema = (root["schemaVersion"] as? Number)?.toInt() ?: SandwalkState.CURRENT_SCHEMA_VERSION
        if (schema < 1 || schema > SandwalkState.CURRENT_SCHEMA_VERSION) return null
        val enabled = root["enabled"] as? Boolean ?: false
        val routes = decodeRoutesObject(root["routes"] as? Map<*, *>)
        return SandwalkState(
            schemaVersion = schema,
            enabled = enabled,
            routes = routes,
        )
    }

    fun decodeRoutesMap(json: String): Map<SandwalkRoute, String>? =
        MiniJson.parseObjectOrNull(json)?.let(::decodeRoutesObject)

    private fun decodeRoutesObject(raw: Map<*, *>?): Map<SandwalkRoute, String> {
        if (raw == null) return emptyMap()
        return buildMap {
            for ((k, v) in raw) {
                val key = k as? String ?: continue
                val value = (v as? String)?.trim() ?: continue
                val route = SandwalkRoute.fromKey(key) ?: continue
                if (value.isNotEmpty() && isValidComponentString(value)) {
                    put(route, value)
                }
            }
        }
    }

    private fun isValidComponentString(value: String): Boolean {
        val slash = value.indexOf('/')
        if (slash <= 0 || slash >= value.lastIndex) return false
        if (value.indexOf('/', slash + 1) != -1) return false
        val pkg = value.substring(0, slash)
        val cls = value.substring(slash + 1)
        return pkg.isNotBlank() && cls.isNotBlank() && !value.any { it.isWhitespace() }
    }

    private fun StringBuilder.appendRoutesObject(routes: Map<SandwalkRoute, String>) {
        append('{')
        var first = true
        for (route in SandwalkRoute.ALL) {
            val componentId = routes[route] ?: continue
            if (!first) append(',')
            first = false
            MiniJson.appendQuoted(this, route.key)
            append(':')
            MiniJson.appendQuoted(this, componentId)
        }
        append('}')
    }
}
