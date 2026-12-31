package app.secondmoon.tv

import android.content.ContentResolver
import android.net.Uri
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/**
 * Android helper orchestrating backup export, validation, dry-run preview, and atomic apply with rollback.
 * Intentionally never holds a reference to PrivacyStore and never exports/imports credentials or PIN locks.
 *
 * Accepts optional Sandwalk load/save lambdas so Wave 2 can wire SandwalkStore directly without coupling here.
 */
internal class BackupManager(
    private val layoutStore: LayoutStore,
    private val appearanceStore: AppearanceStore,
    private val startupStore: StartupStore,
    private val loadSandwalk: () -> Map<String, String> = { emptyMap() },
    private val saveSandwalk: (Map<String, String>) -> Boolean = { true },
    private val appVersionProvider: () -> String? = { null },
    private val clockMs: () -> Long = { System.currentTimeMillis() },
    private val isFileReadable: (String) -> Boolean = { path -> defaultIsReadableFile(path) }
) {
    private val storeOps = BackupStoreOps(
        loadLayout = { layoutStore.load() },
        saveLayout = { layoutStore.save(it) },
        loadAppearance = { appearanceStore.load() },
        saveAppearance = { appearanceStore.save(it) },
        loadStartup = { startupStore.load() },
        saveStartup = { startupStore.save(it) },
        loadSandwalk = { loadSandwalk() },
        saveSandwalk = { saveSandwalk(it) }
    )

    fun exportBackup(): BackupPayload = BackupPayload(
        schemaVersion = BackupPayload.CURRENT_SCHEMA_VERSION,
        metadata = BackupMetadata(
            appVersion = appVersionProvider(),
            exportedAtEpochMs = clockMs()
        ),
        layout = layoutStore.load(),
        appearance = appearanceStore.load(),
        startup = startupStore.load(),
        sandwalk = LinkedHashMap(loadSandwalk())
    )

    fun exportJson(): String = BackupCodec.encode(exportBackup())

    fun exportToFile(target: File): Boolean = runCatching {
        target.parentFile?.mkdirs()
        val temp = File(target.parentFile ?: target.absoluteFile.parentFile, "${target.name}.tmp")
        val bytes = exportJson().toByteArray(Charsets.UTF_8)
        try {
            FileOutputStream(temp).use { out ->
                out.write(bytes)
                out.flush()
                out.fd.sync()
            }
            try {
                Files.move(
                    temp.toPath(),
                    target.toPath(),
                    StandardCopyOption.ATOMIC_MOVE,
                    StandardCopyOption.REPLACE_EXISTING
                )
            } catch (_: AtomicMoveNotSupportedException) {
                Files.move(
                    temp.toPath(),
                    target.toPath(),
                    StandardCopyOption.REPLACE_EXISTING
                )
            }
            true
        } catch (error: Exception) {
            temp.delete()
            throw error
        }
    }.getOrElse { false }

    fun exportToUri(contentResolver: ContentResolver, uri: Uri): Boolean = runCatching {
        val bytes = exportJson().toByteArray(Charsets.UTF_8)
        contentResolver.openOutputStream(uri, "wt")?.use { out ->
            out.write(bytes)
            out.flush()
        } ?: return@runCatching false
        true
    }.getOrElse { false }

    fun readFromUri(
        contentResolver: ContentResolver,
        uri: Uri,
        maxBytes: Int = BackupPayload.MAX_BACKUP_BYTES
    ): String? = runCatching {
        contentResolver.openInputStream(uri)?.use { input ->
            val out = ByteArrayOutputStream()
            val buffer = ByteArray(8192)
            var total = 0
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                total += read
                if (total > maxBytes) return@runCatching null
                out.write(buffer, 0, read)
            }
            out.toString(Charsets.UTF_8.name())
        }
    }.getOrNull()

    fun parseAndValidate(json: String): BackupDecodeResult = BackupCodec.decode(json)

    fun preview(
        payload: BackupPayload,
        installedComponentIds: Set<String>,
        strippedPrivacyKeys: List<String> = emptyList(),
        codecWarnings: List<String> = emptyList()
    ): BackupPreview = BackupLogic.preview(
        payload = payload,
        current = currentSnapshot(),
        installedComponentIds = installedComponentIds,
        isFileReadable = isFileReadable,
        strippedPrivacyKeys = strippedPrivacyKeys,
        codecWarnings = codecWarnings
    )

    fun previewJson(json: String, installedComponentIds: Set<String>): BackupPreviewResult =
        when (val decoded = BackupCodec.decode(json)) {
            is BackupDecodeResult.Error -> BackupPreviewResult.Invalid(decoded)
            is BackupDecodeResult.Success -> BackupPreviewResult.Ready(
                preview(
                    payload = decoded.payload,
                    installedComponentIds = installedComponentIds,
                    strippedPrivacyKeys = decoded.strippedPrivacyKeys,
                    codecWarnings = decoded.warnings
                )
            )
        }

    fun apply(payload: BackupPayload): BackupApplyResult =
        BackupLogic.applyWithRollback(payload, storeOps)

    private fun currentSnapshot(): BackupSnapshot = BackupSnapshot(
        layout = layoutStore.load(),
        appearance = appearanceStore.load(),
        startup = startupStore.load(),
        sandwalk = LinkedHashMap(loadSandwalk())
    )

    companion object {
        private fun defaultIsReadableFile(path: String): Boolean = runCatching {
            val file = File(path)
            file.isFile && file.canRead()
        }.getOrElse { false }
    }
}
