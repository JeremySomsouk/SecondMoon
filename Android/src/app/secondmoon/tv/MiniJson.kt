package app.secondmoon.tv

/**
 * Shared pure-Kotlin JSON reader and writer used by all Second Moon codecs.
 *
 * Enforces a strict recursion depth ceiling (preventing StackOverflowError on malformed inputs),
 * avoids per-character heap allocations while skipping whitespace, and optionally rejects
 * duplicate object keys (for strict backup validation).
 */
internal object MiniJson {
    const val DEFAULT_MAX_DEPTH = 64

    fun parseObject(
        src: String,
        strictDuplicateKeys: Boolean = false,
        maxDepth: Int = DEFAULT_MAX_DEPTH,
    ): Map<String, Any?> {
        val parser = Parser(src, strictDuplicateKeys, maxDepth)
        parser.skipWhitespace()
        val obj = parser.parseObject(depth = 0)
        parser.skipWhitespace()
        if (!parser.isAtEnd()) throw IllegalArgumentException("Trailing data after JSON object")
        return obj
    }

    fun parseObjectOrNull(
        src: String,
        strictDuplicateKeys: Boolean = false,
        maxDepth: Int = DEFAULT_MAX_DEPTH,
    ): Map<String, Any?>? = try {
        parseObject(src, strictDuplicateKeys, maxDepth)
    } catch (_: Exception) {
        null
    }

    fun appendQuoted(sb: StringBuilder, text: String) {
        sb.append('"')
        for (i in 0 until text.length) {
            when (val ch = text[i]) {
                '"' -> sb.append("\\\"")
                '\\' -> sb.append("\\\\")
                '\b' -> sb.append("\\b")
                '\u000C' -> sb.append("\\f")
                '\n' -> sb.append("\\n")
                '\r' -> sb.append("\\r")
                '\t' -> sb.append("\\t")
                else -> if (ch.code < 0x20) {
                    sb.append("\\u")
                    val hex = ch.code.toString(16)
                    for (pad in hex.length until 4) sb.append('0')
                    sb.append(hex)
                } else {
                    sb.append(ch)
                }
            }
        }
        sb.append('"')
    }

    fun encodeValue(value: Any?): String = buildString { appendValue(this, value) }

    fun appendValue(sb: StringBuilder, value: Any?) {
        when (value) {
            null -> sb.append("null")
            is Boolean -> sb.append(if (value) "true" else "false")
            is Number -> sb.append(value.toString())
            is String -> appendQuoted(sb, value)
            is List<*> -> {
                sb.append('[')
                value.forEachIndexed { idx, item ->
                    if (idx > 0) sb.append(',')
                    appendValue(sb, item)
                }
                sb.append(']')
            }
            is Map<*, *> -> {
                sb.append('{')
                var first = true
                for ((k, v) in value) {
                    if (k !is String) continue
                    if (!first) sb.append(',')
                    first = false
                    appendQuoted(sb, k)
                    sb.append(':')
                    appendValue(sb, v)
                }
                sb.append('}')
            }
            else -> appendQuoted(sb, value.toString())
        }
    }

    /** Counts UTF-8 encoded byte length of [text] without allocating a ByteArray. */
    fun utf8ByteLength(text: String): Int {
        var bytes = 0
        var i = 0
        val len = text.length
        while (i < len) {
            val c = text[i].code
            when {
                c < 0x80 -> bytes += 1
                c < 0x800 -> bytes += 2
                c in 0xD800..0xDBFF && i + 1 < len && text[i + 1].code in 0xDC00..0xDFFF -> {
                    bytes += 4
                    i++
                }
                else -> bytes += 3
            }
            i++
        }
        return bytes
    }

    private class Parser(
        private val src: String,
        private val strictDuplicateKeys: Boolean,
        private val maxDepth: Int,
    ) {
        private var pos = 0

        fun isAtEnd(): Boolean = pos >= src.length

        fun parseObject(depth: Int): Map<String, Any?> {
            if (depth > maxDepth) throw IllegalArgumentException("JSON nesting exceeds $maxDepth")
            expect('{')
            skipWhitespace()
            val map = LinkedHashMap<String, Any?>()
            if (peek() == '}') {
                pos++
                return map
            }
            while (true) {
                skipWhitespace()
                val key = parseString()
                if (strictDuplicateKeys && map.containsKey(key)) {
                    throw IllegalArgumentException("Duplicate key: $key")
                }
                skipWhitespace()
                expect(':')
                skipWhitespace()
                map[key] = parseValue(depth + 1)
                skipWhitespace()
                when (peek()) {
                    ',' -> pos++
                    '}' -> {
                        pos++
                        return map
                    }
                    else -> throw IllegalArgumentException("Expected ',' or '}' at $pos")
                }
            }
        }

        private fun parseArray(depth: Int): List<Any?> {
            if (depth > maxDepth) throw IllegalArgumentException("JSON nesting exceeds $maxDepth")
            expect('[')
            skipWhitespace()
            val list = ArrayList<Any?>()
            if (peek() == ']') {
                pos++
                return list
            }
            while (true) {
                skipWhitespace()
                list.add(parseValue(depth + 1))
                skipWhitespace()
                when (peek()) {
                    ',' -> pos++
                    ']' -> {
                        pos++
                        return list
                    }
                    else -> throw IllegalArgumentException("Expected ',' or ']' at $pos")
                }
            }
        }

        private fun parseValue(depth: Int): Any? = when (peek()) {
            '{' -> parseObject(depth)
            '[' -> parseArray(depth)
            '"' -> parseString()
            't' -> consumeLiteral("true", true)
            'f' -> consumeLiteral("false", false)
            'n' -> consumeLiteral("null", null)
            '-', in '0'..'9' -> parseNumber()
            else -> throw IllegalArgumentException("Unexpected character at $pos")
        }

        private fun consumeLiteral(expected: String, result: Any?): Any? {
            if (!src.startsWith(expected, pos)) {
                throw IllegalArgumentException("Expected '$expected' at $pos")
            }
            pos += expected.length
            return result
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
                                if (pos + 4 > src.length) throw IllegalArgumentException("Invalid unicode escape")
                                val code = src.substring(pos, pos + 4).toInt(16)
                                sb.append(code.toChar())
                                pos += 4
                            }
                            else -> throw IllegalArgumentException("Unknown escape '\\$esc'")
                        }
                    }
                    else -> {
                        if (ch.code < 0x20) throw IllegalArgumentException("Unescaped control character")
                        sb.append(ch)
                    }
                }
            }
            throw IllegalArgumentException("Unterminated string")
        }

        private fun parseNumber(): Number {
            val start = pos
            if (pos < src.length && src[pos] == '-') pos++
            var hasDigits = false
            while (pos < src.length && src[pos] in '0'..'9') {
                pos++
                hasDigits = true
            }
            if (!hasDigits) throw IllegalArgumentException("Invalid number at $start")
            var isFloat = false
            if (pos < src.length && src[pos] == '.') {
                isFloat = true
                pos++
                var fracDigits = false
                while (pos < src.length && src[pos] in '0'..'9') {
                    pos++
                    fracDigits = true
                }
                if (!fracDigits) throw IllegalArgumentException("Invalid fraction at $start")
            }
            if (pos < src.length && (src[pos] == 'e' || src[pos] == 'E')) {
                isFloat = true
                pos++
                if (pos < src.length && (src[pos] == '+' || src[pos] == '-')) pos++
                var expDigits = false
                while (pos < src.length && src[pos] in '0'..'9') {
                    pos++
                    expDigits = true
                }
                if (!expDigits) throw IllegalArgumentException("Invalid exponent at $start")
            }
            val token = src.substring(start, pos)
            return if (isFloat) token.toDouble() else token.toLong()
        }

        private fun expect(expected: Char) {
            if (pos >= src.length || src[pos] != expected) {
                throw IllegalArgumentException("Expected '$expected' at $pos")
            }
            pos++
        }

        private fun peek(): Char = if (pos < src.length) src[pos] else '\u0000'

        fun skipWhitespace() {
            while (pos < src.length) {
                when (src[pos]) {
                    ' ', '\t', '\r', '\n' -> pos++
                    else -> return
                }
            }
        }
    }
}
