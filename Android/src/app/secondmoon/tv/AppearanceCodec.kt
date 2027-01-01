package app.secondmoon.tv

/** Dedicated JSON codec for AppearanceState. Pure Kotlin with no Android dependencies. */
internal object AppearanceCodec {
    private const val MAX_JSON_LENGTH = 262_144

    fun encode(state: AppearanceState): String = buildString {
        append('{')
        field("schemaVersion", state.schemaVersion); append(',')
        fieldString("scene", state.scene.id); append(',')
        state.shuffledScene?.let { fieldString("shuffledScene", it.id); append(',') }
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
        if (json.length > MAX_JSON_LENGTH) return null
        return MiniJson.parseObjectOrNull(json)?.let(::decodeFromMap)
    }

    fun decodeFromMap(root: Map<*, *>): AppearanceState? {
        val schema = (root["schemaVersion"] as? Number)?.toInt() ?: AppearanceState.CURRENT_SCHEMA_VERSION
        if (schema < 1 || schema > AppearanceState.CURRENT_SCHEMA_VERSION) return null
        val scene = parseScene(root["scene"]) ?: SceneTheme.ECLIPSE
        val autoDayNight = root["autoDayNight"] as? Boolean ?: false
        val dayScene = parseScene(root["dayScene"]) ?: SceneTheme.DAWN
        val nightScene = parseScene(root["nightScene"]) ?: SceneTheme.MIDNIGHT
        val wallpaperSource = (root["wallpaperSource"] as? String)
            ?.let { id -> WallpaperSource.entries.firstOrNull { it.id == id } }
            ?: WallpaperSource.SCENE
        val localWallpapers = (root["localWallpapers"] as? List<*>)
            ?.mapNotNull { it as? String }
            ?.filter { it.isNotBlank() }
            ?.distinct()
            ?: emptyList()
        val rawIndex = (root["activeWallpaperIndex"] as? Number)?.toInt() ?: 0
        val activeIndex = if (localWallpapers.isEmpty()) 0 else rawIndex.coerceIn(0, localWallpapers.lastIndex)
        val rotation = (root["wallpaperRotation"] as? String)
            ?.let { id -> WallpaperRotation.entries.firstOrNull { it.id == id } }
            ?: WallpaperRotation.OFF
        val lastRotationMs = ((root["lastRotationMs"] as? Number)?.toLong() ?: 0L).coerceAtLeast(0L)
        val dimming = ((root["dimmingPercent"] as? Number)?.toInt() ?: AppearanceState.DEFAULT_DIMMING_PERCENT)
            .coerceIn(AppearanceState.MIN_DIMMING_PERCENT, AppearanceState.MAX_DIMMING_PERCENT)
        val glassOpacity = ((root["glassOpacityPercent"] as? Number)?.toInt()
            ?: AppearanceState.DEFAULT_GLASS_OPACITY_PERCENT)
            .coerceIn(AppearanceState.MIN_GLASS_OPACITY_PERCENT, AppearanceState.MAX_GLASS_OPACITY_PERCENT)
        val accent = (root["accent"] as? String)
            ?.let { id -> AccentColor.entries.firstOrNull { it.id == id } }
            ?: AccentColor.AMBER
        val focusIntensity = (root["focusIntensity"] as? String)
            ?.let { id -> FocusIntensity.entries.firstOrNull { it.id == id } }
            ?: FocusIntensity.STANDARD
        val showAppLabels = root["showAppLabels"] as? Boolean ?: true
        val showHeaderControls = root["showHeaderControls"] as? Boolean ?: true
        val motionEnabled = root["motionEnabled"] as? Boolean ?: true

        return AppearanceState(
            schemaVersion = schema,
            scene = scene,
            shuffledScene = parseScene(root["shuffledScene"]),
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
            motionEnabled = motionEnabled,
        )
    }

    private fun parseScene(raw: Any?): SceneTheme? =
        (raw as? String)?.let { id -> SceneTheme.entries.firstOrNull { it.id == id } }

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
}
