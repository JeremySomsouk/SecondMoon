package app.secondmoon.tv

import android.content.Context

/** Centralized Context helpers resolving pure-Kotlin model enums/errors to localized R.string values. */
internal fun Context.label(dir: SandwalkDirection): String = when (dir) {
    SandwalkDirection.UP -> getString(R.string.sandwalk_dir_up)
    SandwalkDirection.DOWN -> getString(R.string.sandwalk_dir_down)
    SandwalkDirection.LEFT -> getString(R.string.sandwalk_dir_left)
    SandwalkDirection.RIGHT -> getString(R.string.sandwalk_dir_right)
}

internal fun Context.routeLabel(route: SandwalkRoute): String =
    getString(R.string.sandwalk_route_label, label(route.first), label(route.second))

internal fun Context.statusText(status: SandwalkSlotStatus): String = when (status) {
    SandwalkSlotStatus.Empty,
    SandwalkSlotStatus.Hidden -> getString(R.string.sandwalk_empty_slot)
    is SandwalkSlotStatus.Unavailable -> getString(R.string.action_unavailable)
    is SandwalkSlotStatus.Available ->
        if (status.locked) getString(R.string.sandwalk_slot_locked, status.label) else status.label
}

internal fun Context.statusAccessibilityText(status: SandwalkSlotStatus): String = when (status) {
    SandwalkSlotStatus.Empty,
    SandwalkSlotStatus.Hidden -> getString(R.string.sandwalk_slot_empty_a11y)
    is SandwalkSlotStatus.Unavailable -> getString(R.string.sandwalk_slot_unavailable_a11y)
    is SandwalkSlotStatus.Available ->
        if (status.locked) getString(R.string.sandwalk_slot_locked_a11y, status.label) else status.label
}

internal fun Context.label(sort: SortMode): String = when (sort) {
    SortMode.MANUAL -> getString(R.string.library_sort_manual)
    SortMode.ALPHABETICAL -> getString(R.string.library_sort_alphabetical)
    SortMode.RECENTLY_LAUNCHED -> getString(R.string.library_sort_recently_launched)
    SortMode.MOST_USED -> getString(R.string.library_sort_most_used)
}

internal fun Context.label(filter: LibraryFilter): String = when (filter) {
    LibraryFilter.ALL -> getString(R.string.library_filter_all)
    LibraryFilter.RECENTLY_LAUNCHED -> getString(R.string.library_filter_recent)
    LibraryFilter.RECENTLY_INSTALLED -> getString(R.string.library_filter_installed)
    LibraryFilter.GAMES -> getString(R.string.library_filter_games)
}

internal fun Context.label(density: GridDensity): String = when (density) {
    GridDensity.COMFORTABLE -> getString(R.string.app_action_density_comfortable)
    GridDensity.STANDARD -> getString(R.string.app_action_density_standard)
    GridDensity.COMPACT -> getString(R.string.app_action_density_compact)
}

internal fun Context.label(scene: SceneTheme): String = when (scene) {
    SceneTheme.ECLIPSE -> getString(R.string.appearance_scene_eclipse)
    SceneTheme.BLUE_HOUR -> getString(R.string.appearance_scene_blue_hour)
    SceneTheme.SOLAR_STORM -> getString(R.string.appearance_scene_solar_storm)
    SceneTheme.MIDNIGHT -> getString(R.string.appearance_scene_midnight)
    SceneTheme.DAWN -> getString(R.string.appearance_scene_dawn)
}

internal fun Context.label(accent: AccentColor): String = when (accent) {
    AccentColor.AMBER -> getString(R.string.appearance_accent_amber)
    AccentColor.MOON_SILVER -> getString(R.string.appearance_accent_moon_silver)
    AccentColor.TWILIGHT_CYAN -> getString(R.string.appearance_accent_twilight_cyan)
    AccentColor.DESERT_ROSE -> getString(R.string.appearance_accent_desert_rose)
    AccentColor.DUNE_SAGE -> getString(R.string.appearance_accent_dune_sage)
}

internal fun Context.label(intensity: FocusIntensity): String = when (intensity) {
    FocusIntensity.SUBTLE -> getString(R.string.appearance_focus_subtle)
    FocusIntensity.STANDARD -> getString(R.string.appearance_focus_standard)
    FocusIntensity.HIGH_CONTRAST -> getString(R.string.appearance_focus_high_contrast)
}

internal fun Context.label(rotation: WallpaperRotation): String = when (rotation) {
    WallpaperRotation.OFF -> getString(R.string.appearance_rotation_off)
    WallpaperRotation.RANDOM -> getString(R.string.appearance_rotation_random)
    WallpaperRotation.ON_RESUME -> getString(R.string.appearance_rotation_on_resume)
    WallpaperRotation.HOURLY -> getString(R.string.appearance_rotation_hourly)
    WallpaperRotation.DAILY -> getString(R.string.appearance_rotation_daily)
}

internal fun Context.label(status: NetworkStatus): String? = when (status) {
    NetworkStatus.ETHERNET -> getString(R.string.cc_network_ethernet)
    NetworkStatus.WIFI -> getString(R.string.cc_network_wifi)
    NetworkStatus.OFFLINE -> getString(R.string.cc_network_offline)
    NetworkStatus.UNVALIDATED -> getString(R.string.cc_network_unvalidated)
    NetworkStatus.UNKNOWN -> null
}

internal fun Context.label(action: ControlActionId): String = when (action) {
    ControlActionId.NETWORK -> getString(R.string.cc_network)
    ControlActionId.SOUND -> getString(R.string.cc_sound)
    ControlActionId.BLUETOOTH -> getString(R.string.cc_bluetooth)
    ControlActionId.INPUTS -> getString(R.string.cc_inputs)
    ControlActionId.DISPLAY -> getString(R.string.cc_display)
    ControlActionId.SCREENSAVER -> getString(R.string.cc_screensaver)
    ControlActionId.SLEEP_TIMER -> getString(R.string.cc_sleep_timer)
    ControlActionId.DO_NOT_DISTURB -> getString(R.string.cc_do_not_disturb)
    ControlActionId.UPDATES -> getString(R.string.cc_updates)
    ControlActionId.STARTUP_DESTINATION -> getString(R.string.cc_startup_destination)
    ControlActionId.DEFAULT_HOME -> getString(R.string.cc_default_home)
    ControlActionId.LAUNCHER_SETTINGS -> getString(R.string.cc_launcher_settings)
    ControlActionId.ANDROID_SETTINGS -> getString(R.string.cc_android_settings)
}

internal fun Context.label(timeout: IdleTimeoutOption): String = when (timeout) {
    IdleTimeoutOption.OFF -> getString(R.string.idle_mode_off)
    IdleTimeoutOption.TWO_MINUTES -> getString(R.string.idle_timeout_2m)
    IdleTimeoutOption.FIVE_MINUTES -> getString(R.string.idle_timeout_5m)
    IdleTimeoutOption.TEN_MINUTES -> getString(R.string.idle_timeout_10m)
}

internal fun Context.homeStatusLabel(env: HomeEnvironment): String = when {
    env.isDefaultHome -> getString(R.string.action_active)
    env.sdkInt >= HomeSelectionLogic.MIN_ROLE_API && env.isRoleAvailable -> getString(R.string.action_preview)
    env.hasHomeSettings -> getString(R.string.action_preview)
    else -> getString(R.string.action_preview_only)
}

internal fun Context.startupSummary(
    pref: StartupPreference,
    catalog: List<CatalogEntry>,
    customLabels: Map<String, String>
): String = when (pref.type) {
    StartupTargetType.DOCK -> getString(R.string.cc_startup_dock)
    StartupTargetType.ALL_APPS -> getString(R.string.cc_startup_all_apps)
    StartupTargetType.APP -> {
        val id = pref.appComponentId ?: return getString(R.string.cc_startup_dock)
        val entry = catalog.firstOrNull { it.id == id }
        if (entry != null) CatalogLogic.effectiveLabel(entry, customLabels) else getString(R.string.action_unavailable)
    }
}

internal fun Context.rowAccessibilityLabel(row: ControlRow): String =
    if (!row.value.isNullOrBlank()) getString(R.string.cc_row_accessibility, row.title, row.value) else row.title

internal fun Context.appTileAccessibilityLabel(app: TvApp, locked: Boolean): String {
    val touch = app.entry.mayRequireTouch
    return when {
        touch && locked -> getString(R.string.dock_a11y_tile_touch_locked, app.name)
        locked -> getString(R.string.dock_a11y_tile_locked, app.name)
        touch -> getString(R.string.dock_a11y_tile_touch, app.name)
        else -> app.name
    }
}

internal fun Context.backupErrorMessage(error: BackupDecodeResult.Error): String = when (error.code) {
    BackupErrorCode.EMPTY_INPUT -> getString(R.string.backup_error_empty)
    BackupErrorCode.INPUT_TOO_LARGE -> getString(R.string.backup_error_file_too_large)
    BackupErrorCode.MALFORMED_JSON -> getString(R.string.backup_error_malformed_json)
    BackupErrorCode.MISSING_SCHEMA_VERSION -> getString(R.string.backup_error_missing_schema)
    BackupErrorCode.UNSUPPORTED_SCHEMA_VERSION -> getString(R.string.backup_error_unsupported_schema, error.message)
    BackupErrorCode.INVALID_SECTION -> getString(R.string.backup_error_invalid_section)
    BackupErrorCode.INVALID_SANDWALK_KEY -> getString(R.string.backup_error_invalid_sandwalk_key)
    BackupErrorCode.INVALID_SANDWALK_COMPONENT -> getString(R.string.backup_error_invalid_sandwalk_component)
}
