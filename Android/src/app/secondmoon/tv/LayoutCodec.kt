package app.secondmoon.tv

object LayoutCodec {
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
            appendQuote(id)
            append(":{")
            field("count", stats.count); comma()
            field("lastLaunchedAt", stats.lastLaunchedAt)
            append('}')
        }
        append('}')
        append('}')
    }

    fun decode(json: String): LayoutState? {
        return try {
            val root = JsonParser(json).parseRoot() as? Map<*, *> ?: return null
            val schema = (root["schemaVersion"] as? Number)?.toInt() ?: LayoutState.CURRENT_SCHEMA_VERSION
            if (schema > LayoutState.CURRENT_SCHEMA_VERSION || schema < 1) return null
            val initialized = root["initialized"] as? Boolean ?: false
            val pinnedApps = asStringList(root["pinnedApps"]).distinct()
            val dockCapacity = ((root["dockCapacity"] as? Number)?.toInt() ?: LayoutState.DEFAULT_DOCK_CAPACITY)
                .coerceIn(LayoutState.MIN_DOCK_CAPACITY, LayoutState.MAX_DOCK_CAPACITY)
            val gridDensity = (root["gridDensity"] as? String)
                ?.let { name -> GridDensity.values().firstOrNull { it.name == name } }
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
                    sortMode = parseSortMode(obj["sortMode"]) ?: SortMode.MANUAL
                )
            } ?: emptyList()
            val customLabels = asStringMap(root["customLabels"])
            val customArtwork = asStringMap(root["customArtwork"])
            val includeSideloaded = root["includeSideloaded"] as? Boolean ?: false
            val showGamesCategory = root["showGamesCategory"] as? Boolean ?: true
            val launchHistory = buildMap<String, LaunchStats> {
                val map = root["launchHistory"] as? Map<*, *> ?: return@buildMap
                for ((k, v) in map) {
                    val key = k as? String ?: continue
                    val obj = v as? Map<*, *> ?: continue
                    val count = ((obj["count"] as? Number)?.toInt() ?: 0).coerceAtLeast(0)
                    val last = ((obj["lastLaunchedAt"] as? Number)?.toLong() ?: 0L).coerceAtLeast(0L)
                    if (count > 0 || last > 0L) put(key, LaunchStats(count, last))
                }
            }
            LayoutState(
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
                launchHistory = launchHistory
            )
        } catch (_: Exception) {
            null
        }
    }

    private fun parseSortMode(raw: Any?): SortMode? =
        (raw as? String)?.let { name -> SortMode.values().firstOrNull { it.name == name } }

    private fun asStringList(raw: Any?): List<String> =
        (raw as? List<*>)?.mapNotNull { it as? String } ?: emptyList()

    private fun asStringMap(raw: Any?): Map<String, String> {
        val map = raw as? Map<*, *> ?: return emptyMap()
        val result = LinkedHashMap<String, String>()
        for ((k, v) in map) {
            if (k is String && v is String) result[k] = v
        }
        return result
    }

    private fun StringBuilder.comma() {
        append(',')
    }

    private fun StringBuilder.field(key: String, value: Int) {
        appendQuote(key); append(':'); append(value)
    }

    private fun StringBuilder.field(key: String, value: Long) {
        appendQuote(key); append(':'); append(value)
    }

    private fun StringBuilder.field(key: String, value: Boolean) {
        appendQuote(key); append(':'); append(value)
    }

    private fun StringBuilder.fieldString(key: String, value: String) {
        appendQuote(key); append(':'); appendQuote(value)
    }

    private fun StringBuilder.fieldStringList(key: String, values: List<String>) {
        appendQuote(key); append(":[")
        values.forEachIndexed { i, v ->
            if (i > 0) append(',')
            appendQuote(v)
        }
        append(']')
    }

    private fun StringBuilder.fieldStringMap(key: String, map: Map<String, String>) {
        appendQuote(key); append(":{")
        var first = true
        for ((k, v) in map.toSortedMap()) {
            if (!first) append(',')
            first = false
            appendQuote(k); append(':'); appendQuote(v)
        }
        append('}')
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

    private class JsonParser(private val src: String) {
        private var pos = 0

        fun parseRoot(): Any? {
            skipWhitespace()
            val value = parseValue()
            skipWhitespace()
            if (pos != src.length) throw IllegalArgumentException("Trailing data at $pos")
            return value
        }

        private fun parseValue(): Any? {
            skipWhitespace()
            if (pos >= src.length) throw IllegalArgumentException("Unexpected end of JSON")
            return when (src[pos]) {
                '{' -> parseObject()
                '[' -> parseArray()
                '"' -> parseString()
                't' -> parseLiteral("true", true)
                'f' -> parseLiteral("false", false)
                'n' -> parseLiteral("null", null)
                '-', in '0'..'9' -> parseNumber()
                else -> throw IllegalArgumentException("Unexpected char '${src[pos]}' at $pos")
            }
        }

        private fun parseObject(): Map<String, Any?> {
            expect('{')
            val map = LinkedHashMap<String, Any?>()
            skipWhitespace()
            if (peek('}')) {
                pos++
                return map
            }
            while (true) {
                skipWhitespace()
                val key = parseString()
                skipWhitespace()
                expect(':')
                val value = parseValue()
                map[key] = value
                skipWhitespace()
                when {
                    peek(',') -> pos++
                    peek('}') -> {
                        pos++
                        return map
                    }
                    else -> throw IllegalArgumentException("Expected ',' or '}' at $pos")
                }
            }
        }

        private fun parseArray(): List<Any?> {
            expect('[')
            val list = ArrayList<Any?>()
            skipWhitespace()
            if (peek(']')) {
                pos++
                return list
            }
            while (true) {
                list.add(parseValue())
                skipWhitespace()
                when {
                    peek(',') -> pos++
                    peek(']') -> {
                        pos++
                        return list
                    }
                    else -> throw IllegalArgumentException("Expected ',' or ']' at $pos")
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
                        val esc = src[pos++]
                        when (esc) {
                            '"' -> sb.append('"')
                            '\\' -> sb.append('\\')
                            '/' -> sb.append('/')
                            'b' -> sb.append('\b')
                            'f' -> sb.append('\u000C')
                            'n' -> sb.append('\n')
                            'r' -> sb.append('\r')
                            't' -> sb.append('\t')
                            'u' -> {
                                if (pos + 4 > src.length) throw IllegalArgumentException("Bad unicode escape")
                                val hex = src.substring(pos, pos + 4)
                                sb.append(hex.toInt(16).toChar())
                                pos += 4
                            }
                            else -> throw IllegalArgumentException("Invalid escape '\\$esc'")
                        }
                    }
                    else -> {
                        if (ch.code < 0x20) throw IllegalArgumentException("Unescaped control char")
                        sb.append(ch)
                    }
                }
            }
            throw IllegalArgumentException("Unterminated string")
        }

        private fun parseLiteral(literal: String, result: Any?): Any? {
            if (!src.startsWith(literal, pos)) throw IllegalArgumentException("Expected $literal at $pos")
            pos += literal.length
            return result
        }

        private fun parseNumber(): Number {
            val start = pos
            if (peek('-')) pos++
            if (pos >= src.length || src[pos] !in '0'..'9') throw IllegalArgumentException("Invalid number")
            if (src[pos] == '0') {
                pos++
            } else {
                while (pos < src.length && src[pos] in '0'..'9') pos++
            }
            var isFloat = false
            if (peek('.')) {
                isFloat = true
                pos++
                if (pos >= src.length || src[pos] !in '0'..'9') throw IllegalArgumentException("Invalid fraction")
                while (pos < src.length && src[pos] in '0'..'9') pos++
            }
            if (peek('e') || peek('E')) {
                isFloat = true
                pos++
                if (peek('+') || peek('-')) pos++
                if (pos >= src.length || src[pos] !in '0'..'9') throw IllegalArgumentException("Invalid exponent")
                while (pos < src.length && src[pos] in '0'..'9') pos++
            }
            val text = src.substring(start, pos)
            return if (isFloat) text.toDouble() else text.toLong()
        }

        private fun skipWhitespace() {
            while (pos < src.length && src[pos] in charArrayOf(' ', '\t', '\r', '\n')) pos++
        }

        private fun peek(expected: Char): Boolean = pos < src.length && src[pos] == expected

        private fun expect(expected: Char) {
            if (!peek(expected)) throw IllegalArgumentException("Expected '$expected' at $pos")
            pos++
        }
    }
}
