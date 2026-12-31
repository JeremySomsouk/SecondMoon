package app.secondmoon.tv

/** Dedicated JSON codec for PrivacyState, kept separate from LayoutCodec and backups. */
object PrivacyCodec {
    fun encode(state: PrivacyState): String = buildString {
        append('{')
        field("schemaVersion", state.schemaVersion); append(',')
        append("\"credential\":")
        val cred = state.credential
        if (cred == null) {
            append("null")
        } else {
            append('{')
            fieldString("saltHex", cred.saltHex); append(',')
            fieldString("hashHex", cred.hashHex); append(',')
            field("iterations", cred.iterations)
            append('}')
        }
        append(',')
        fieldStringList("lockedApps", state.lockedApps.sorted()); append(',')
        field("layoutLocked", state.layoutLocked); append(',')
        field("settingsLocked", state.settingsLocked); append(',')
        field("failedAttempts", state.failedAttempts); append(',')
        field("lockoutUntilMs", state.lockoutUntilMs)
        append('}')
    }

    fun decode(json: String): PrivacyState? {
        return try {
            val root = SimpleJsonParser(json).parseRoot() as? Map<*, *> ?: return null
            val schema = (root["schemaVersion"] as? Number)?.toInt() ?: PrivacyState.CURRENT_SCHEMA_VERSION
            if (schema < 1 || schema > PrivacyState.CURRENT_SCHEMA_VERSION) return null
            val credObj = root["credential"] as? Map<*, *>
            val credential = if (credObj != null) {
                val saltHex = credObj["saltHex"] as? String ?: return null
                val hashHex = credObj["hashHex"] as? String ?: return null
                val iterations = (credObj["iterations"] as? Number)?.toInt() ?: return null
                if (saltHex.isEmpty() || hashHex.isEmpty() || iterations <= 0) return null
                PinCredential(saltHex, hashHex, iterations)
            } else {
                null
            }
            val lockedApps = (root["lockedApps"] as? List<*>)
                ?.mapNotNull { it as? String }
                ?.filter { it.isNotBlank() }
                ?.toSet()
                ?: emptySet()
            val layoutLocked = (root["layoutLocked"] as? Boolean ?: false) && credential != null
            val settingsLocked = (root["settingsLocked"] as? Boolean ?: false) && credential != null
            val failedAttempts = ((root["failedAttempts"] as? Number)?.toInt() ?: 0).coerceAtLeast(0)
            val lockoutUntilMs = ((root["lockoutUntilMs"] as? Number)?.toLong() ?: 0L).coerceAtLeast(0L)
            PrivacyState(
                schemaVersion = schema,
                credential = credential,
                lockedApps = if (credential != null) lockedApps else emptySet(),
                layoutLocked = layoutLocked,
                settingsLocked = settingsLocked,
                failedAttempts = failedAttempts,
                lockoutUntilMs = lockoutUntilMs
            )
        } catch (_: Exception) {
            null
        }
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

    private class SimpleJsonParser(private val src: String) {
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
                '[' -> parseArray()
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

        private fun parseArray(): List<Any?> {
            expect('[')
            val list = ArrayList<Any?>()
            skipWs()
            if (peek(']')) { pos++; return list }
            while (true) {
                list.add(parseValue())
                skipWs()
                when {
                    peek(',') -> pos++
                    peek(']') -> { pos++; return list }
                    else -> throw IllegalArgumentException("Expected , or ]")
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
            var isFloat = false
            if (peek('.')) {
                isFloat = true; pos++
                if (pos >= src.length || src[pos] !in '0'..'9') throw IllegalArgumentException("Invalid fraction")
                while (pos < src.length && src[pos] in '0'..'9') pos++
            }
            if (peek('e') || peek('E')) {
                isFloat = true; pos++
                if (peek('+') || peek('-')) pos++
                if (pos >= src.length || src[pos] !in '0'..'9') throw IllegalArgumentException("Invalid exp")
                while (pos < src.length && src[pos] in '0'..'9') pos++
            }
            val text = src.substring(start, pos)
            return if (isFloat) text.toDouble() else text.toLong()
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
