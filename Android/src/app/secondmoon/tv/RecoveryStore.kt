package app.secondmoon.tv

import android.content.Context
import java.io.File
import java.io.FileOutputStream
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/**
 * Atomic local storage for crash-loop recovery state and last-known-good config snapshots.
 * Intentionally never reads, snapshots, or overwrites privacy.json.
 */
class RecoveryStore(private val context: Context) {
    private val file = File(context.filesDir, "recovery.json")
    private val tempFile = File(context.filesDir, "recovery.json.tmp")
    private val lkgDir = File(context.filesDir, "lkg")

    private val layoutFile = File(context.filesDir, "layout.json")
    private val appearanceFile = File(context.filesDir, "appearance.json")
    private val startupFile = File(context.filesDir, "startup.json")

    private val lkgLayoutFile = File(lkgDir, "layout.json")
    private val lkgAppearanceFile = File(lkgDir, "appearance.json")
    private val lkgStartupFile = File(lkgDir, "startup.json")

    @Synchronized
    fun load(): RecoveryState {
        if (!file.exists()) return RecoveryState()
        return runCatching {
            RecoveryCodec.decode(file.readText(Charsets.UTF_8)) ?: RecoveryState()
        }.getOrElse { RecoveryState() }
    }

    @Synchronized
    fun save(state: RecoveryState): Boolean =
        writeAtomic(file, tempFile, RecoveryCodec.encode(state))

    @Synchronized
    fun recordProcessStart(nowMs: Long): RecoveryState {
        val next = RecoveryLogic.onProcessStart(load(), nowMs)
        save(next)
        return next
    }

    @Synchronized
    fun recordUncaughtCrash(nowMs: Long, reason: String?): RecoveryState {
        val next = RecoveryLogic.onUncaughtCrash(load(), nowMs, reason)
        save(next)
        return next
    }

    @Synchronized
    fun markHealthyAndSnapshot(nowMs: Long): RecoveryState {
        val next = RecoveryLogic.onStartupHealthy(load(), nowMs)
        save(next)
        snapshotValidConfigs()
        return next
    }

    @Synchronized
    fun markNormalExit(): RecoveryState {
        val next = RecoveryLogic.onNormalExit(load())
        save(next)
        return next
    }

    @Synchronized
    fun clearRecovery(): RecoveryState {
        val next = RecoveryLogic.exitRecovery(load())
        save(next)
        return next
    }

    @Synchronized
    fun loadCurrentConfigs(): ConfigSnapshot = ConfigSnapshot(
        layoutJson = readTextOrNull(layoutFile),
        appearanceJson = readTextOrNull(appearanceFile),
        startupJson = readTextOrNull(startupFile)
    )

    @Synchronized
    fun loadLastKnownGood(): ConfigSnapshot? {
        if (!lkgDir.isDirectory) return null
        val snapshot = ConfigSnapshot(
            layoutJson = readTextOrNull(lkgLayoutFile),
            appearanceJson = readTextOrNull(lkgAppearanceFile),
            startupJson = readTextOrNull(lkgStartupFile)
        )
        return if (snapshot.layoutJson == null && snapshot.appearanceJson == null && snapshot.startupJson == null) {
            null
        } else {
            snapshot
        }
    }

    @Synchronized
    fun applyRollback(
        plan: RollbackPlan,
        layoutStore: LayoutStore,
        appearanceStore: AppearanceStore,
        startupStore: StartupStore
    ) {
        if (plan.layoutOverride != null) {
            layoutStore.save(plan.layoutOverride)
        }
        appearanceStore.save(plan.appearance)
        startupStore.save(plan.startup)
        clearRecovery()
    }

    @Synchronized
    fun applyAppearanceReset(appearanceStore: AppearanceStore) {
        appearanceStore.save(RecoveryLogic.computeAppearanceReset())
        clearRecovery()
    }

    private fun snapshotValidConfigs() {
        runCatching { lkgDir.mkdirs() }
        readTextOrNull(layoutFile)?.takeIf { LayoutCodec.decode(it) != null }?.let {
            writeAtomic(lkgLayoutFile, File(lkgDir, "layout.json.tmp"), it)
        }
        readTextOrNull(appearanceFile)?.takeIf { AppearanceCodec.decode(it) != null }?.let {
            writeAtomic(lkgAppearanceFile, File(lkgDir, "appearance.json.tmp"), it)
        }
        readTextOrNull(startupFile)?.takeIf { StartupCodec.decode(it) != null }?.let {
            writeAtomic(lkgStartupFile, File(lkgDir, "startup.json.tmp"), it)
        }
    }

    private fun readTextOrNull(target: File): String? {
        if (!target.isFile) return null
        return runCatching { target.readText(Charsets.UTF_8) }.getOrNull()
    }

    private fun writeAtomic(target: File, temp: File, content: String): Boolean {
        return runCatching {
            target.parentFile?.mkdirs()
            val encoded = content.toByteArray(Charsets.UTF_8)
            FileOutputStream(temp).use { out ->
                out.write(encoded)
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
                Files.move(temp.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING)
            }
            true
        }.getOrElse {
            temp.delete()
            false
        }
    }
}
