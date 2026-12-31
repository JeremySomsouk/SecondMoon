package app.secondmoon.tv

/** Dedicated JSON codec for AppearanceState. Pure Kotlin with no Android dependencies. */
object AppearanceCodec {
    fun encode(state: AppearanceState): String = buildString {
        append('{')
        field("schemaVersion", state.schemaVersion); append(',')
        fieldString("scene", state.scene.id); append(',')
        field("autoDayNight", state.autoDayNight); append(',')
        fieldString("dayScene", state.dayScene.id); append(',')
        fieldString("nightScene", state.nightScene.id); append(',')
        fieldString("wallpaperSource", state.wallpaperSource.id); append(',')
        fieldStringList("localWallpapers", state.localWallpapers); append(',')
        field("activeWallpaperIndex", state.activeWallpaperIndex); append(',')
        fieldString("wallpaperRotation", state.wallpaperRotation.id); append(',')
        field("lastRotationMs", state.lastRotationMs); append(',')
        field("dimmingPercent", state.dimmingPercent); append(',')
        field("glassOpacityPercent", state.glassOpacityPercent); append(',')
        fieldString("accent", state.accent.id); append(',')
        fieldString("focusIntensity", state.focusIntensity.id); append(',')
        field("showAppLabels", state.showAppLabels); append(',')
        field("showHeaderControls", state.showHeaderControls); append(',')
        field("motionEnabled", state.motionEnabled)
        append('}')
    }

    fun decode(json: String): AppearanceState? {
        return try {
            val root = JsonReader(json).parseRoot() as? Map<*, *> ?: return null
            val schema = (root["schemaVersion"] as? Number)?.toInt() ?: AppearanceState.CURRENT_SCHEMA_VERSION
            if (schema < 1 || schema > AppearanceState.CURRENT_SCHEMA_VERSION) return null
            val scene = parseScene(root["scene"]) ?: SceneTheme.ECLIPSE
            val autoDayNight = root["autoDayNight"] as? Boolean ?: false
            val dayScene = parseScene(root["dayScene"]) ?: SceneTheme.DAWN
            val nightScene = parseScene(root["nightScene"]) ?: SceneTheme.MIDNIGHT
            val wallpaperSource = (root["wallpaperSource"] as? String)
                ?.let { id -> WallpaperSource.values().firstOrNull { it.id == id } }
                ?: WallpaperSource.SCENE
            val localWallpapers = (root["localWallpapers"] as? List<*>)
                ?.mapNotNull { it as? String }
                ?.filter { it.isNotBlank() }
                ?.distinct()
                ?: emptyList()
            val rawIndex = (root["activeWallpaperIndex"] as? Number)?.toInt() ?: 0
            val activeIndex = if (localWallpapers.isEmpty()) 0 else rawIndex.coerceIn(0, localWallpapers.lastIndex)
            val rotation = (root["wallpaperRotation"] as? String)
                ?.let { id -> WallpaperRotation.values().firstOrNull { it.id == id } }
                ?: WallpaperRotation.OFF
            val lastRotationMs = ((root["lastRotationMs"] as? Number)?.toLong() ?: 0L).coerceAtLeast(0L)
            val dimming = ((root["dimmingPercent"] as? Number)?.toInt() ?: AppearanceState.DEFAULT_DIMMING_PERCENT)
                .coerceIn(AppearanceState.MIN_DIMMING_PERCENT, AppearanceState.MAX_DIMMING_PERCENT)
            val glassOpacity = ((root["glassOpacityPercent"] as? Number)?.toInt()
                ?: AppearanceState.DEFAULT_GLASS_OPACITY_PERCENT)
                .coerceIn(AppearanceState.MIN_GLASS_OPACITY_PERCENT, AppearanceState.MAX_GLASS_OPACITY_PERCENT)
            val accent = (root["accent"] as? String)
                ?.let { id -> AccentColor.values().firstOrNull { it.id == id } }
                ?: AccentColor.AMBER
            val focusIntensity = (root["focusIntensity"] as? String)
                ?.let { id -> FocusIntensity.values().firstOrNull { it.id == id } }
                ?: FocusIntensity.STANDARD
            val showAppLabels = root["showAppLabels"] as? Boolean ?: true
            val showHeaderControls = root["showHeaderControls"] as? Boolean ?: true
            val motionEnabled = root["motionEnabled"] as? Boolean ?: true

            AppearanceState(
                schemaVersion = schema,
                scene = scene,
                autoDayNight = autoDayNight,
                dayScene = dayScene,
                nightScene = nightScene,
                wallpaperSource = if (localWallpapers.isEmpty()) WallpaperSource.SCENE else wallpaperSource,
                localWallpapers = localWallpapers,
                activeWallpaperIndex = activeIndex,
                wallpaperRotation = rotation,
                lastRotationMs = lastRotationMs,
                dimmingPercent = dimming,
                glassOpacityPercent = glassOpacity,
                accent = accent,
                focusIntensity = focusIntensity,
                showAppLabels = showAppLabels,
                showHeaderControls = showHeaderControls,
                motionEnabled = motionEnabled
            )
        } catch (_: Exception) {
            null
        }
    }

    private fun parseScene(raw: Any?): SceneTheme? =
        (raw as? String)?.let { id -> SceneTheme.values().firstOrNull { it.id == id } }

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

    private class JsonReader(private val src: String) {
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
