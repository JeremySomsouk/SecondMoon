package app.secondmoon.tv

/** Backup-ready JSON codec for RecoveryState. Pure Kotlin with no Android dependencies. */
object RecoveryCodec {
    fun encode(state: RecoveryState): String = buildString {
        append('{')
        append("\"schemaVersion\":"); append(state.schemaVersion); append(',')
        append("\"pendingStartEpochMs\":")
        val pending = state.pendingStartEpochMs
        if (pending == null) append("null") else append(pending)
        append(',')
        append("\"consecutiveFailures\":"); append(state.consecutiveFailures); append(',')
        append("\"lastFailureEpochMs\":"); append(state.lastFailureEpochMs); append(',')
        append("\"recoveryActive\":"); append(state.recoveryActive); append(',')
        append("\"lastFailureReason\":")
        val reason = state.lastFailureReason
        if (reason == null) append("null") else appendQuote(reason)
        append(',')
        append("\"lastKnownGoodEpochMs\":"); append(state.lastKnownGoodEpochMs)
        append('}')
    }

    fun decode(json: String): RecoveryState? {
        return try {
            val root = MinimalJson(json).parseRoot() as? Map<*, *> ?: return null
            val schema = (root["schemaVersion"] as? Number)?.toInt() ?: RecoveryState.CURRENT_SCHEMA_VERSION
            if (schema < 1 || schema > RecoveryState.CURRENT_SCHEMA_VERSION) return null
            val pending = (root["pendingStartEpochMs"] as? Number)?.toLong()
            val failures = (root["consecutiveFailures"] as? Number)?.toInt()?.coerceAtLeast(0) ?: 0
            val lastFailure = (root["lastFailureEpochMs"] as? Number)?.toLong()?.coerceAtLeast(0L) ?: 0L
            val active = (root["recoveryActive"] as? Boolean) ?: false
            val reason = (root["lastFailureReason"] as? String)?.takeIf { it.isNotBlank() }
            val lastGood = (root["lastKnownGoodEpochMs"] as? Number)?.toLong()?.coerceAtLeast(0L) ?: 0L
            RecoveryState(
                schemaVersion = schema,
                pendingStartEpochMs = pending,
                consecutiveFailures = failures,
                lastFailureEpochMs = lastFailure,
                recoveryActive = active,
                lastFailureReason = reason,
                lastKnownGoodEpochMs = lastGood
            )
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
            return src.substring(start, pos).toLong()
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
