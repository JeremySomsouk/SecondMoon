package app.secondmoon.tv

/**
 * Hand-rolled JSON codec for SandwalkState matching the v0.7/v0.8 shared schema contract:
 * routes are stored as a JSON map of "<FIRST>_<SECOND>" (UP/DOWN/LEFT/RIGHT)
 * to canonical Android ComponentName.flattenToString() strings.
 * Pure Kotlin with no Android dependencies.
 */
object SandwalkCodec {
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

    fun decode(json: String): SandwalkState? {
        return try {
            val root = SandwalkJsonReader(json).parseRoot() as? Map<*, *> ?: return null
            if (!root.containsKey("schemaVersion") && !root.containsKey("routes") && !root.containsKey("enabled")) {
                // Support decoding a bare routes map JSON object (e.g. from backup fragments).
                if (root.isEmpty()) return SandwalkState()
                val bareRoutes = decodeRoutesObject(root)
                return SandwalkState(
                    schemaVersion = SandwalkState.CURRENT_SCHEMA_VERSION,
                    enabled = false,
                    routes = bareRoutes
                )
            }
            val schema = (root["schemaVersion"] as? Number)?.toInt() ?: SandwalkState.CURRENT_SCHEMA_VERSION
            if (schema < 1 || schema > SandwalkState.CURRENT_SCHEMA_VERSION) return null
            val enabled = root["enabled"] as? Boolean ?: false
            val routes = decodeRoutesObject(root["routes"] as? Map<*, *>)
            SandwalkState(
                schemaVersion = schema,
                enabled = enabled,
                routes = routes
            )
        } catch (_: Exception) {
            null
        }
    }

    fun decodeRoutesMap(json: String): Map<SandwalkRoute, String>? {
        return try {
            val root = SandwalkJsonReader(json).parseRoot() as? Map<*, *> ?: return null
            decodeRoutesObject(root)
        } catch (_: Exception) {
            null
        }
    }

    private fun decodeRoutesObject(raw: Map<*, *>?): Map<SandwalkRoute, String> {
        if (raw == null) return emptyMap()
        val result = LinkedHashMap<SandwalkRoute, String>()
        for ((k, v) in raw) {
            val key = k as? String ?: continue
            val value = (v as? String)?.trim() ?: continue
            val route = SandwalkRoute.fromKey(key) ?: continue
            if (value.isNotEmpty() && isValidComponentString(value)) {
                result[route] = value
            }
        }
        return result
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
            appendQuote(route.key)
            append(':')
            appendQuote(componentId)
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

    private class SandwalkJsonReader(private val src: String) {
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
