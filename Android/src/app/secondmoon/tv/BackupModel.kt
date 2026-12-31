package app.secondmoon.tv

/**
 * Pure Kotlin models, validation, preview, and atomic rollback helpers for Second Moon backups.
 * Intentionally contains no Android dependencies and never stores, exports, or imports credentials.
 */
object SandwalkRouteRules {
    val VALID_DIRECTIONS: Set<String> = setOf("UP", "DOWN", "LEFT", "RIGHT")
    private val ROUTE_KEY_REGEX = Regex("^(UP|DOWN|LEFT|RIGHT)_(UP|DOWN|LEFT|RIGHT)$")
    private val PACKAGE_SEGMENT_REGEX = Regex("^[A-Za-z_][A-Za-z0-9_]*$")
    private val CLASS_NAME_REGEX = Regex("^\\.?[A-Za-z_][A-Za-z0-9_.$]*$")

    fun isValidKey(key: String): Boolean = ROUTE_KEY_REGEX.matches(key)

    /**
     * Validates canonical Android ComponentName.flattenToString() values such as
     * "com.example/.MainActivity" or "com.example/com.example.MainActivity".
     */
    fun isValidComponentName(componentName: String): Boolean {
        if (componentName.isBlank()) return false
        if (componentName.any { it.isWhitespace() || it.code < 0x20 }) return false
        val slash = componentName.indexOf('/')
        if (slash <= 0 || slash != componentName.lastIndexOf('/') || slash == componentName.lastIndex) {
            return false
        }
        val pkg = componentName.substring(0, slash)
        val cls = componentName.substring(slash + 1)
        if ('.' !in pkg) return false
        val pkgSegments = pkg.split('.')
        if (pkgSegments.any { !PACKAGE_SEGMENT_REGEX.matches(it) }) return false
        if (cls.endsWith('.') || ".." in cls) return false
        if (!CLASS_NAME_REGEX.matches(cls)) return false
        return true
    }
}

data class BackupMetadata(
    val appVersion: String? = null,
    val exportedAtEpochMs: Long? = null
)

data class BackupPayload(
    val schemaVersion: Int = CURRENT_SCHEMA_VERSION,
    val metadata: BackupMetadata = BackupMetadata(),
    val layout: LayoutState = LayoutState(),
    val appearance: AppearanceState = AppearanceState(),
    val startup: StartupPreference = StartupPreference(),
    val sandwalk: Map<String, String> = emptyMap()
) {
    companion object {
        const val CURRENT_SCHEMA_VERSION = 1
        const val MAX_BACKUP_BYTES = 2 * 1024 * 1024

        /**
         * Keys that represent privacy/lock/PIN credentials (compared case-insensitively).
         * Never exported, imported, logged by value, or passed to PrivacyStore.
         */
        val FORBIDDEN_PRIVACY_KEYS: Set<String> = setOf(
            "privacy",
            "pin",
            "pins",
            "pinhash",
            "pindigest",
            "salt",
            "salthex",
            "hashhex",
            "credential",
            "credentials",
            "lock",
            "locks",
            "lockedapps",
            "layoutlocked",
            "settingslocked",
            "failedattempts",
            "lockoutuntilms"
        )
    }
}

enum class BackupErrorCode {
    EMPTY_INPUT,
    INPUT_TOO_LARGE,
    MALFORMED_JSON,
    MISSING_SCHEMA_VERSION,
    UNSUPPORTED_SCHEMA_VERSION,
    INVALID_SECTION,
    INVALID_SANDWALK_KEY,
    INVALID_SANDWALK_COMPONENT
}

sealed interface BackupDecodeResult {
    data class Success(
        val payload: BackupPayload,
        val strippedPrivacyKeys: List<String> = emptyList(),
        val warnings: List<String> = emptyList()
    ) : BackupDecodeResult

    data class Error(
        val code: BackupErrorCode,
        val message: String
    ) : BackupDecodeResult
}

enum class BackupAppReferenceSource {
    PIN,
    FOLDER,
    CUSTOM_LABEL,
    STARTUP,
    SANDWALK
}

data class MissingAppRef(
    val componentId: String,
    val sources: Set<BackupAppReferenceSource>
)

enum class BackupImageKind {
    ARTWORK,
    WALLPAPER
}

data class InaccessibleImageRef(
    val kind: BackupImageKind,
    val path: String,
    val componentId: String? = null
)

data class BackupReplacementSummary(
    val existingPinnedCount: Int,
    val incomingPinnedCount: Int,
    val pinsChanged: Boolean,
    val existingFolderCount: Int,
    val incomingFolderCount: Int,
    val foldersChanged: Boolean,
    val existingCustomLabelCount: Int,
    val incomingCustomLabelCount: Int,
    val customLabelsChanged: Boolean,
    val existingHiddenCount: Int,
    val incomingHiddenCount: Int,
    val hiddenChanged: Boolean,
    val appearanceChanged: Boolean,
    val startupChanged: Boolean,
    val existingSandwalkCount: Int,
    val incomingSandwalkCount: Int,
    val sandwalkAddedCount: Int,
    val sandwalkReplacedCount: Int,
    val sandwalkRemovedCount: Int,
    val sandwalkChanged: Boolean,
    val layoutOtherChanged: Boolean = false
) {
    val hasAnyChanges: Boolean
        get() = pinsChanged ||
            foldersChanged ||
            customLabelsChanged ||
            hiddenChanged ||
            layoutOtherChanged ||
            appearanceChanged ||
            startupChanged ||
            sandwalkChanged
}

data class BackupPreview(
    val payload: BackupPayload,
    val missingApps: List<MissingAppRef>,
    val inaccessibleImages: List<InaccessibleImageRef>,
    val replacements: BackupReplacementSummary,
    val strippedPrivacyKeys: List<String>,
    val warnings: List<String>,
    val canApply: Boolean = true
)

sealed interface BackupPreviewResult {
    data class Ready(val preview: BackupPreview) : BackupPreviewResult
    data class Invalid(val error: BackupDecodeResult.Error) : BackupPreviewResult
}

data class BackupSnapshot(
    val layout: LayoutState,
    val appearance: AppearanceState,
    val startup: StartupPreference,
    val sandwalk: Map<String, String>
)

data class BackupStoreOps(
    val loadLayout: () -> LayoutState,
    val saveLayout: (LayoutState) -> Boolean,
    val loadAppearance: () -> AppearanceState,
    val saveAppearance: (AppearanceState) -> Boolean,
    val loadStartup: () -> StartupPreference,
    val saveStartup: (StartupPreference) -> Boolean,
    val loadSandwalk: () -> Map<String, String>,
    val saveSandwalk: (Map<String, String>) -> Boolean
)

sealed interface BackupApplyResult {
    data class Applied(val snapshotBefore: BackupSnapshot) : BackupApplyResult
    data class RolledBack(
        val failedStep: String,
        val rollbackFailures: List<String>
    ) : BackupApplyResult
}

object BackupLogic {
    fun isForbiddenPrivacyKey(key: String): Boolean =
        key.lowercase() in BackupPayload.FORBIDDEN_PRIVACY_KEYS

    fun preview(
        payload: BackupPayload,
        current: BackupSnapshot,
        installedComponentIds: Set<String>,
        isFileReadable: (String) -> Boolean,
        strippedPrivacyKeys: List<String> = emptyList(),
        codecWarnings: List<String> = emptyList()
    ): BackupPreview {
        val missingByComponent = linkedMapOf<String, LinkedHashSet<BackupAppReferenceSource>>()

        fun checkApp(id: String, source: BackupAppReferenceSource) {
            if (id !in installedComponentIds) {
                missingByComponent.getOrPut(id) { linkedSetOf() }.add(source)
            }
        }

        payload.layout.pinnedApps.forEach { checkApp(it, BackupAppReferenceSource.PIN) }
        payload.layout.folders.forEach { folder ->
            folder.apps.forEach { checkApp(it, BackupAppReferenceSource.FOLDER) }
        }
        payload.layout.customLabels.keys.forEach { checkApp(it, BackupAppReferenceSource.CUSTOM_LABEL) }
        if (payload.startup.type == StartupTargetType.APP) {
            payload.startup.appComponentId?.let { checkApp(it, BackupAppReferenceSource.STARTUP) }
        }
        payload.sandwalk.values.forEach { checkApp(it, BackupAppReferenceSource.SANDWALK) }

        val missingApps = missingByComponent.entries
            .sortedBy { it.key }
            .map { (id, sources) -> MissingAppRef(id, sources.toSet()) }

        val inaccessibleImages = mutableListOf<InaccessibleImageRef>()
        for ((componentId, path) in payload.layout.customArtwork.toSortedMap()) {
            if (path.isNotBlank() && !safeCheckReadable(path, isFileReadable)) {
                inaccessibleImages.add(InaccessibleImageRef(BackupImageKind.ARTWORK, path, componentId))
            }
        }
        for (wallpaperPath in payload.appearance.localWallpapers) {
            if (wallpaperPath.isNotBlank() && !safeCheckReadable(wallpaperPath, isFileReadable)) {
                inaccessibleImages.add(InaccessibleImageRef(BackupImageKind.WALLPAPER, wallpaperPath, null))
            }
        }

        val currentSandwalk = current.sandwalk
        val incomingSandwalk = payload.sandwalk
        val addedCount = incomingSandwalk.count { (k, _) -> k !in currentSandwalk }
        val replacedCount = incomingSandwalk.count { (k, v) -> k in currentSandwalk && currentSandwalk[k] != v }
        val removedCount = currentSandwalk.count { (k, _) -> k !in incomingSandwalk }

        val replacements = BackupReplacementSummary(
            existingPinnedCount = current.layout.pinnedApps.size,
            incomingPinnedCount = payload.layout.pinnedApps.size,
            pinsChanged = current.layout.pinnedApps != payload.layout.pinnedApps,
            existingFolderCount = current.layout.folders.size,
            incomingFolderCount = payload.layout.folders.size,
            foldersChanged = current.layout.folders != payload.layout.folders,
            existingCustomLabelCount = current.layout.customLabels.size,
            incomingCustomLabelCount = payload.layout.customLabels.size,
            customLabelsChanged = current.layout.customLabels != payload.layout.customLabels,
            existingHiddenCount = current.layout.hiddenApps.size,
            incomingHiddenCount = payload.layout.hiddenApps.size,
            hiddenChanged = current.layout.hiddenApps != payload.layout.hiddenApps,
            appearanceChanged = current.appearance != payload.appearance,
            startupChanged = current.startup != payload.startup,
            existingSandwalkCount = currentSandwalk.size,
            incomingSandwalkCount = incomingSandwalk.size,
            sandwalkAddedCount = addedCount,
            sandwalkReplacedCount = replacedCount,
            sandwalkRemovedCount = removedCount,
            sandwalkChanged = currentSandwalk != incomingSandwalk,
            layoutOtherChanged = current.layout != payload.layout
        )

        val warnings = mutableListOf<String>()
        warnings.addAll(codecWarnings)
        if (strippedPrivacyKeys.isNotEmpty() && codecWarnings.none { "privacy" in it.lowercase() || "ignored" in it.lowercase() }) {
            warnings.add(
                "Ignored privacy/credential fields (${strippedPrivacyKeys.joinToString(", ")}). Existing PIN and locks are preserved."
            )
        }
        if (missingApps.isNotEmpty()) {
            warnings.add("${missingApps.size} referenced app(s) are not installed on this device.")
        }
        if (inaccessibleImages.isNotEmpty()) {
            warnings.add("${inaccessibleImages.size} custom image/wallpaper file(s) are missing or unreadable.")
        }

        return BackupPreview(
            payload = payload,
            missingApps = missingApps,
            inaccessibleImages = inaccessibleImages,
            replacements = replacements,
            strippedPrivacyKeys = strippedPrivacyKeys,
            warnings = warnings,
            canApply = true
        )
    }

    /**
     * Atomically applies layout, appearance, startup, and sandwalk stores using a pre-write snapshot.
     * If any store fails (returns false or throws), all previously updated stores are restored in reverse order.
     * Never touches PrivacyStore or credential data.
     */
    fun applyWithRollback(payload: BackupPayload, ops: BackupStoreOps): BackupApplyResult {
        val snapshot = BackupSnapshot(
            layout = ops.loadLayout(),
            appearance = ops.loadAppearance(),
            startup = ops.loadStartup(),
            sandwalk = LinkedHashMap(ops.loadSandwalk())
        )

        val steps: List<Triple<String, () -> Boolean, () -> Boolean>> = listOf(
            Triple(
                "layout",
                { ops.saveLayout(payload.layout) },
                { ops.saveLayout(snapshot.layout) }
            ),
            Triple(
                "appearance",
                { ops.saveAppearance(payload.appearance) },
                { ops.saveAppearance(snapshot.appearance) }
            ),
            Triple(
                "startup",
                { ops.saveStartup(payload.startup) },
                { ops.saveStartup(snapshot.startup) }
            ),
            Triple(
                "sandwalk",
                { ops.saveSandwalk(LinkedHashMap(payload.sandwalk)) },
                { ops.saveSandwalk(LinkedHashMap(snapshot.sandwalk)) }
            )
        )

        val applied = mutableListOf<Pair<String, () -> Boolean>>()
        for ((name, writeFn, rollbackFn) in steps) {
            val ok = try {
                writeFn()
            } catch (_: Exception) {
                false
            }
            if (!ok) {
                val rollbackFailures = mutableListOf<String>()
                for ((appliedName, restoreFn) in applied.asReversed()) {
                    val restored = try {
                        restoreFn()
                    } catch (_: Exception) {
                        false
                    }
                    if (!restored) {
                        rollbackFailures.add(appliedName)
                    }
                }
                return BackupApplyResult.RolledBack(
                    failedStep = name,
                    rollbackFailures = rollbackFailures
                )
            }
            applied.add(name to rollbackFn)
        }

        return BackupApplyResult.Applied(snapshotBefore = snapshot)
    }

    private fun safeCheckReadable(path: String, predicate: (String) -> Boolean): Boolean =
        try {
            predicate(path)
        } catch (_: Exception) {
            false
        }
}
