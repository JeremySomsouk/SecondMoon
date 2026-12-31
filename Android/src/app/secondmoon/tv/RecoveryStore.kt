package app.secondmoon.tv

import android.content.Context
import java.io.File

/**
 * Atomic local storage for crash-loop recovery state and last-known-good config snapshots.
 * Uses process-wide file locks via [AtomicFileOps] so MainActivity and RecoveryActivity never race.
 * Intentionally never reads, snapshots, or overwrites privacy.json.
 */
internal class RecoveryStore(context: Context) {
    private val filesDir = context.applicationContext.filesDir
    private val file = File(filesDir, "recovery.json")
    private val lkgDir = File(filesDir, "lkg")

    private val layoutFile = File(filesDir, "layout.json")
    private val appearanceFile = File(filesDir, "appearance.json")
    private val startupFile = File(filesDir, "startup.json")

    private val lkgLayoutFile = File(lkgDir, "layout.json")
    private val lkgAppearanceFile = File(lkgDir, "appearance.json")
    private val lkgStartupFile = File(lkgDir, "startup.json")

    fun load(): RecoveryState =
        AtomicFileOps.readWithFallback(file, RecoveryCodec::decode, ::RecoveryState)

    fun save(state: RecoveryState): Boolean =
        AtomicFileOps.writeUtf8(file, RecoveryCodec.encode(state))

    fun recordProcessStart(nowMs: Long): RecoveryState = synchronized(AtomicFileOps.lockFor(file)) {
        val next = RecoveryLogic.onProcessStart(load(), nowMs)
        save(next)
        next
    }

    fun recordUncaughtCrash(nowMs: Long, reason: String?): RecoveryState = synchronized(AtomicFileOps.lockFor(file)) {
        val next = RecoveryLogic.onUncaughtCrash(load(), nowMs, reason)
        save(next)
        next
    }

    fun markHealthyAndSnapshot(nowMs: Long): RecoveryState = synchronized(AtomicFileOps.lockFor(file)) {
        val next = RecoveryLogic.onStartupHealthy(load(), nowMs)
        save(next)
        snapshotValidConfigs()
        next
    }

    fun markNormalExit(): RecoveryState = synchronized(AtomicFileOps.lockFor(file)) {
        val next = RecoveryLogic.onNormalExit(load())
        save(next)
        next
    }

    fun clearRecovery(): RecoveryState = synchronized(AtomicFileOps.lockFor(file)) {
        val next = RecoveryLogic.exitRecovery(load())
        save(next)
        next
    }

    fun loadCurrentConfigs(): ConfigSnapshot = ConfigSnapshot(
        layoutJson = AtomicFileOps.readRawUtf8(layoutFile),
        appearanceJson = AtomicFileOps.readRawUtf8(appearanceFile),
        startupJson = AtomicFileOps.readRawUtf8(startupFile),
    )

    fun loadLastKnownGood(): ConfigSnapshot? {
        if (!lkgDir.isDirectory) return null
        val snapshot = ConfigSnapshot(
            layoutJson = AtomicFileOps.readRawUtf8(lkgLayoutFile),
            appearanceJson = AtomicFileOps.readRawUtf8(lkgAppearanceFile),
            startupJson = AtomicFileOps.readRawUtf8(lkgStartupFile),
        )
        return if (snapshot.layoutJson == null && snapshot.appearanceJson == null && snapshot.startupJson == null) {
            null
        } else {
            snapshot
        }
    }

    fun applyRollback(
        plan: RollbackPlan,
        layoutStore: LayoutStore,
        appearanceStore: AppearanceStore,
        startupStore: StartupStore,
    ): Boolean = synchronized(AtomicFileOps.lockFor(file)) {
        val layoutOk = plan.layoutOverride == null || layoutStore.save(plan.layoutOverride)
        val appearanceOk = appearanceStore.save(plan.appearance)
        val startupOk = startupStore.save(plan.startup)
        clearRecovery()
        layoutOk && appearanceOk && startupOk
    }

    fun applyAppearanceReset(appearanceStore: AppearanceStore): Boolean = synchronized(AtomicFileOps.lockFor(file)) {
        val ok = appearanceStore.save(RecoveryLogic.computeAppearanceReset())
        clearRecovery()
        ok
    }

    private fun snapshotValidConfigs() {
        runCatching { lkgDir.mkdirs() }
        AtomicFileOps.readRawUtf8(layoutFile)?.takeIf { LayoutCodec.decode(it) != null }?.let {
            AtomicFileOps.writeUtf8(lkgLayoutFile, it, keepBackup = false)
        }
        AtomicFileOps.readRawUtf8(appearanceFile)?.takeIf { AppearanceCodec.decode(it) != null }?.let {
            AtomicFileOps.writeUtf8(lkgAppearanceFile, it, keepBackup = false)
        }
        AtomicFileOps.readRawUtf8(startupFile)?.takeIf { StartupCodec.decode(it) != null }?.let {
            AtomicFileOps.writeUtf8(lkgStartupFile, it, keepBackup = false)
        }
    }
}
