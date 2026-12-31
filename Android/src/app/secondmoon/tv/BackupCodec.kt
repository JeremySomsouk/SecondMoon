package app.secondmoon.tv

import java.util.TreeMap

/**
 * Versioned JSON codec for Second Moon backups. Pure Kotlin with no Android dependencies.
 * Never encodes or imports privacy credentials, PIN hashes, salts, or lock flags.
 */
object BackupCodec {
    fun encode(payload: BackupPayload): String {
        val sortedSandwalk = TreeMap<String, String>()
        for ((key, component) in payload.sandwalk) {
            if (!SandwalkRouteRules.isValidKey(key)) {
                throw IllegalArgumentException("Invalid Sandwalk direction key: $key")
            }
            if (!SandwalkRouteRules.isValidComponentName(component)) {
                throw IllegalArgumentException("Invalid Sandwalk component name for $key")
            }
            sortedSandwalk[key] = component
        }

        return buildString {
            append('{')
            append("\"schemaVersion\":"); append(payload.schemaVersion); append(',')
            append("\"metadata\":{")
            append("\"appVersion\":")
            val appVersion = payload.metadata.appVersion
            if (appVersion == null) append("null") else appendQuote(appVersion)
            append(',')
            append("\"exportedAtEpochMs\":")
            val exportedAt = payload.metadata.exportedAtEpochMs
            if (exportedAt == null) append("null") else append(exportedAt)
            append("},")
            append("\"layout\":"); append(LayoutCodec.encode(payload.layout)); append(',')
            append("\"appearance\":"); append(AppearanceCodec.encode(payload.appearance)); append(',')
            append("\"startup\":"); append(StartupCodec.encode(payload.startup)); append(',')
            append("\"sandwalk\":{")
            var first = true
            for ((k, v) in sortedSandwalk) {
                if (!first) append(',')
                first = false
                appendQuote(k); append(':'); appendQuote(v)
            }
            append('}')
            append('}')
        }
    }

    fun decode(json: String): BackupDecodeResult {
        if (json.isBlank()) {
            return BackupDecodeResult.Error(BackupErrorCode.EMPTY_INPUT, "Backup file is empty.")
        }
        val byteSize = json.toByteArray(Charsets.UTF_8).size
        if (byteSize > BackupPayload.MAX_BACKUP_BYTES) {
            return BackupDecodeResult.Error(
                BackupErrorCode.INPUT_TOO_LARGE,
                "Backup file exceeds the maximum supported size."
            )
        }

        val root = try {
            StrictJsonParser(json).parseRoot()
        } catch (error: Exception) {
            return BackupDecodeResult.Error(
                BackupErrorCode.MALFORMED_JSON,
                "Backup JSON is malformed: ${error.message ?: "parse error"}"
            )
        }

        val rootMap = root as? Map<*, *> ?: return BackupDecodeResult.Error(
            BackupErrorCode.MALFORMED_JSON,
            "Backup root must be a JSON object."
        )

        // Collect names (never values) of any forbidden privacy/credential keys at any depth.
        val strippedKeys = linkedSetOf<String>()
        collectForbiddenKeys(rootMap, strippedKeys)

        val warnings = mutableListOf<String>()
        if (strippedKeys.isNotEmpty()) {
            warnings.add(
                "Ignored privacy/credential fields (${strippedKeys.joinToString(", ")}). Existing PIN and locks are preserved."
            )
        }

        // Require explicit, exact integer schemaVersion == CURRENT_SCHEMA_VERSION.
        if (!rootMap.containsKey("schemaVersion") || rootMap["schemaVersion"] == null) {
            return BackupDecodeResult.Error(
                BackupErrorCode.MISSING_SCHEMA_VERSION,
                "Backup is missing required schemaVersion."
            )
        }
        val schemaVersion = parseExactInt(rootMap["schemaVersion"]) ?: return BackupDecodeResult.Error(
            BackupErrorCode.UNSUPPORTED_SCHEMA_VERSION,
            "Backup schemaVersion must be an integer."
        )
        if (schemaVersion < 1 || schemaVersion > BackupPayload.CURRENT_SCHEMA_VERSION) {
            return BackupDecodeResult.Error(
                BackupErrorCode.UNSUPPORTED_SCHEMA_VERSION,
                "Unsupported backup schemaVersion: $schemaVersion (expected 1)."
            )
        }

        val metadata = when (val rawMeta = rootMap["metadata"]) {
            null -> BackupMetadata()
            is Map<*, *> -> {
                val appVersion = (rawMeta["appVersion"] as? String)?.takeIf { it.isNotBlank() }
                val exportedAt = rawMeta["exportedAtEpochMs"]?.let { parseExactLong(it)?.takeIf { v -> v >= 0L } }
                BackupMetadata(appVersion = appVersion, exportedAtEpochMs = exportedAt)
            }
            else -> return BackupDecodeResult.Error(
                BackupErrorCode.INVALID_SECTION,
                "Backup metadata must be a JSON object."
            )
        }

        val layoutObj = rootMap["layout"] as? Map<*, *> ?: return BackupDecodeResult.Error(
            BackupErrorCode.INVALID_SECTION,
            "Backup is missing a valid layout object."
        )
        if (!isValidSubSchema(layoutObj, LayoutState.CURRENT_SCHEMA_VERSION)) {
            return BackupDecodeResult.Error(
                BackupErrorCode.UNSUPPORTED_SCHEMA_VERSION,
                "Unsupported layout schemaVersion."
            )
        }
        val layout = LayoutCodec.decode(encodeValue(stripForbiddenKeys(layoutObj)))
            ?: return BackupDecodeResult.Error(
                BackupErrorCode.INVALID_SECTION,
                "Backup layout section could not be decoded."
            )

        val appearanceObj = rootMap["appearance"] as? Map<*, *> ?: return BackupDecodeResult.Error(
            BackupErrorCode.INVALID_SECTION,
            "Backup is missing a valid appearance object."
        )
        if (!isValidSubSchema(appearanceObj, AppearanceState.CURRENT_SCHEMA_VERSION)) {
            return BackupDecodeResult.Error(
                BackupErrorCode.UNSUPPORTED_SCHEMA_VERSION,
                "Unsupported appearance schemaVersion."
            )
        }
        val appearance = AppearanceCodec.decode(encodeValue(stripForbiddenKeys(appearanceObj)))
            ?: return BackupDecodeResult.Error(
                BackupErrorCode.INVALID_SECTION,
                "Backup appearance section could not be decoded."
            )

        val startupObj = rootMap["startup"] as? Map<*, *> ?: return BackupDecodeResult.Error(
            BackupErrorCode.INVALID_SECTION,
            "Backup is missing a valid startup object."
        )
        if (!isValidSubSchema(startupObj, StartupPreference.CURRENT_SCHEMA_VERSION)) {
            return BackupDecodeResult.Error(
                BackupErrorCode.UNSUPPORTED_SCHEMA_VERSION,
                "Unsupported startup schemaVersion."
            )
        }
        val startup = StartupCodec.decode(encodeValue(stripForbiddenKeys(startupObj)))
            ?: return BackupDecodeResult.Error(
                BackupErrorCode.INVALID_SECTION,
                "Backup startup section could not be decoded."
            )

        val sandwalk = TreeMap<String, String>()
        if (!rootMap.containsKey("sandwalk")) {
            warnings.add("Backup did not include a sandwalk section; routes will be cleared.")
        } else {
            val rawSandwalk = rootMap["sandwalk"] as? Map<*, *> ?: return BackupDecodeResult.Error(
                BackupErrorCode.INVALID_SECTION,
                "Backup sandwalk section must be a JSON object."
            )
            for ((rawKey, rawVal) in rawSandwalk) {
                val key = rawKey as? String ?: return BackupDecodeResult.Error(
                    BackupErrorCode.INVALID_SANDWALK_KEY,
                    "Sandwalk key must be a string."
                )
                if (!SandwalkRouteRules.isValidKey(key)) {
                    return BackupDecodeResult.Error(
                        BackupErrorCode.INVALID_SANDWALK_KEY,
                        "Invalid Sandwalk direction key: $key"
                    )
                }
                val component = rawVal as? String ?: return BackupDecodeResult.Error(
                    BackupErrorCode.INVALID_SANDWALK_COMPONENT,
                    "Sandwalk target for $key must be a component name string."
                )
                if (!SandwalkRouteRules.isValidComponentName(component)) {
                    return BackupDecodeResult.Error(
                        BackupErrorCode.INVALID_SANDWALK_COMPONENT,
                        "Invalid component name for Sandwalk route $key."
                    )
                }
                sandwalk[key] = component
            }
        }

        val payload = BackupPayload(
            schemaVersion = schemaVersion,
            metadata = metadata,
            layout = layout,
            appearance = appearance,
            startup = startup,
            sandwalk = LinkedHashMap(sandwalk)
        )
        return BackupDecodeResult.Success(
            payload = payload,
            strippedPrivacyKeys = strippedKeys.toList(),
            warnings = warnings
        )
    }

    private fun isValidSubSchema(obj: Map<*, *>, maxSchema: Int): Boolean {
        if (!obj.containsKey("schemaVersion") || obj["schemaVersion"] == null) return true
        val schema = parseExactInt(obj["schemaVersion"]) ?: return false
        return schema in 1..maxSchema
    }

    private fun parseExactInt(raw: Any?): Int? {
        val value = raw as? Long ?: return null
        return if (value in Int.MIN_VALUE..Int.MAX_VALUE) value.toInt() else null
    }

    private fun parseExactLong(raw: Any?): Long? = raw as? Long

    private fun collectForbiddenKeys(value: Any?, out: MutableSet<String>) {
        when (value) {
            is Map<*, *> -> {
                for ((k, v) in value) {
                    if (k is String && BackupLogic.isForbiddenPrivacyKey(k)) {
                        out.add(k)
                    } else {
                        collectForbiddenKeys(v, out)
                    }
                }
            }
            is List<*> -> {
                for (item in value) {
                    collectForbiddenKeys(item, out)
                }
            }
        }
    }

    private fun stripForbiddenKeys(map: Map<*, *>): Map<String, Any?> {
        val cleaned = LinkedHashMap<String, Any?>()
        for ((k, v) in map) {
            if (k is String && !BackupLogic.isForbiddenPrivacyKey(k)) {
                cleaned[k] = when (v) {
                    is Map<*, *> -> stripForbiddenKeys(v)
                    is List<*> -> v.map { item -> if (item is Map<*, *>) stripForbiddenKeys(item) else item }
                    else -> v
                }
            }
        }
        return cleaned
    }

    private fun encodeValue(value: Any?): String = buildString {
        appendJsonValue(value)
    }

    private fun StringBuilder.appendJsonValue(value: Any?) {
        when (value) {
            null -> append("null")
            is Boolean -> append(value)
            is Number -> append(value)
            is String -> appendQuote(value)
            is Map<*, *> -> {
                append('{')
                var first = true
                for ((k, v) in value) {
                    if (k !is String) continue
                    if (!first) append(',')
                    first = false
                    appendQuote(k); append(':'); appendJsonValue(v)
                }
                append('}')
            }
            is List<*> -> {
                append('[')
                value.forEachIndexed { i, item ->
                    if (i > 0) append(',')
                    appendJsonValue(item)
                }
                append(']')
            }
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

    private class StrictJsonParser(private val src: String) {
        private var pos = 0

        fun parseRoot(): Any? {
            skipWs()
            val value = parseValue()
            skipWs()
            if (pos != src.length) throw IllegalArgumentException("Trailing data at offset $pos")
            return value
        }

        private fun parseValue(): Any? {
            skipWs()
            if (pos >= src.length) throw IllegalArgumentException("Unexpected end of input")
            return when (src[pos]) {
                '{' -> parseObject()
                '[' -> parseArray()
                '"' -> parseString()
                't' -> parseLiteral("true", true)
                'f' -> parseLiteral("false", false)
                'n' -> parseLiteral("null", null)
                '-', in '0'..'9' -> parseNumber()
                else -> throw IllegalArgumentException("Unexpected character '${src[pos]}' at offset $pos")
            }
        }

        private fun parseObject(): Map<String, Any?> {
            expect('{')
            val map = LinkedHashMap<String, Any?>()
            skipWs()
            if (peek('}')) {
                pos++
                return map
            }
            while (true) {
                skipWs()
                val key = parseString()
                if (map.containsKey(key)) {
                    throw IllegalArgumentException("Duplicate key '$key'")
                }
                skipWs()
                expect(':')
                map[key] = parseValue()
                skipWs()
                when {
                    peek(',') -> pos++
                    peek('}') -> {
                        pos++
                        return map
                    }
                    else -> throw IllegalArgumentException("Expected ',' or '}' at offset $pos")
                }
            }
        }

        private fun parseArray(): List<Any?> {
            expect('[')
            val list = ArrayList<Any?>()
            skipWs()
            if (peek(']')) {
                pos++
                return list
            }
            while (true) {
                list.add(parseValue())
                skipWs()
                when {
                    peek(',') -> pos++
                    peek(']') -> {
                        pos++
                        return list
                    }
                    else -> throw IllegalArgumentException("Expected ',' or ']' at offset $pos")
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
                        if (pos >= src.length) throw IllegalArgumentException("Unterminated escape sequence")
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
                                if (pos + 4 > src.length) throw IllegalArgumentException("Incomplete unicode escape")
                                val hex = src.substring(pos, pos + 4)
                                sb.append(hex.toInt(16).toChar())
                                pos += 4
                            }
                            else -> throw IllegalArgumentException("Invalid escape '\\$esc'")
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

        private fun parseLiteral(literal: String, value: Any?): Any? {
            if (!src.startsWith(literal, pos)) {
                throw IllegalArgumentException("Expected $literal at offset $pos")
            }
            pos += literal.length
            return value
        }

        private fun parseNumber(): Number {
            val start = pos
            if (peek('-')) pos++
            if (pos >= src.length || src[pos] !in '0'..'9') {
                throw IllegalArgumentException("Invalid number at offset $start")
            }
            if (src[pos] == '0') {
                pos++
            } else {
                while (pos < src.length && src[pos] in '0'..'9') pos++
            }
            var isFloat = false
            if (peek('.')) {
                isFloat = true
                pos++
                if (pos >= src.length || src[pos] !in '0'..'9') {
                    throw IllegalArgumentException("Invalid fraction at offset $pos")
                }
                while (pos < src.length && src[pos] in '0'..'9') pos++
            }
            if (peek('e') || peek('E')) {
                isFloat = true
                pos++
                if (peek('+') || peek('-')) pos++
                if (pos >= src.length || src[pos] !in '0'..'9') {
                    throw IllegalArgumentException("Invalid exponent at offset $pos")
                }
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
            if (!peek(c)) throw IllegalArgumentException("Expected '$c' at offset $pos")
            pos++
        }
    }
}
