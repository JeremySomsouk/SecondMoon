package app.secondmoon.tv

import java.io.File
import java.io.FileOutputStream
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

/**
 * Process-wide background executors that outlive Activity recreation so in-flight
 * atomic disk saves are never interrupted by Activity.onDestroy().
 */
internal object AppExecutors {
    /** Serial executor dedicated to ordered, crash-safe file persistence. */
    val persistence: ExecutorService = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "secondmoon-io").apply { isDaemon = false }
    }

    /** Background worker for catalog reads, bitmap decoding, PBKDF2 hashing, and capability probes. */
    val background: ExecutorService = Executors.newFixedThreadPool(2) { runnable ->
        Thread(runnable, "secondmoon-bg").apply { isDaemon = true }
    }
}

/**
 * Power-loss-safe atomic file persistence shared by all JSON stores.
 *
 * - Synchronizes per canonical file path across the whole process (preventing multi-instance races
 *   between MainActivity and RecoveryActivity).
 * - Writes to a sibling `.tmp` file, calls `flush()` + `fd.sync()`, and atomically moves into place.
 * - Maintains a `.bak` last-known-good copy and quarantines unreadable primary files as `.corrupt`
 *   so transient corruption never silently wipes user data or fails open on privacy locks.
 */
internal object AtomicFileOps {
    private val pathLocks = ConcurrentHashMap<String, Any>()

    fun lockFor(file: File): Any {
        val key = try {
            file.canonicalPath
        } catch (_: Exception) {
            file.absolutePath
        }
        return pathLocks.computeIfAbsent(key) { Any() }
    }

    fun backupFileFor(file: File): File = File(file.parentFile, "${file.name}.bak")
    fun tempFileFor(file: File): File = File(file.parentFile, "${file.name}.tmp")
    fun corruptFileFor(file: File): File = File(file.parentFile, "${file.name}.corrupt")

    /**
     * Atomically writes [bytes] to [target] with `fd.sync()`.
     * When [keepBackup] is true and [target] already exists, copies the previous version to `.bak`
     * before replacing [target].
     */
    fun writeBytes(target: File, bytes: ByteArray, keepBackup: Boolean = true): Boolean =
        synchronized(lockFor(target)) {
            val temp = tempFileFor(target)
            try {
                target.parentFile?.mkdirs()
                FileOutputStream(temp).use { out ->
                    out.write(bytes)
                    out.flush()
                    out.fd.sync()
                }
                if (keepBackup && target.isFile) {
                    runCatching {
                        val backup = backupFileFor(target)
                        Files.copy(
                            target.toPath(),
                            backup.toPath(),
                            StandardCopyOption.REPLACE_EXISTING,
                        )
                    }
                }
                moveAtomically(temp, target)
                true
            } catch (_: Exception) {
                runCatching { temp.delete() }
                false
            }
        }

    fun writeUtf8(target: File, text: String, keepBackup: Boolean = true): Boolean =
        writeBytes(target, text.toByteArray(Charsets.UTF_8), keepBackup)

    /**
     * Reads and decodes [target] via [decode]. If [target] exists but cannot be read or decoded,
     * quarantines it to `.corrupt` and falls back to `.bak` if available.
     */
    fun <T> readWithFallback(
        target: File,
        decode: (String) -> T?,
        defaultValue: () -> T,
    ): T = synchronized(lockFor(target)) {
        if (target.isFile) {
            val primary = runCatching { target.readText(Charsets.UTF_8) }.getOrNull()?.let(decode)
            if (primary != null) return primary
            // Primary exists but is unreadable or corrupt: quarantine it so we don't blindly overwrite.
            runCatching {
                val corrupt = corruptFileFor(target)
                Files.copy(target.toPath(), corrupt.toPath(), StandardCopyOption.REPLACE_EXISTING)
            }
        }
        val backup = backupFileFor(target)
        if (backup.isFile) {
            val recovered = runCatching { backup.readText(Charsets.UTF_8) }.getOrNull()?.let(decode)
            if (recovered != null) return recovered
        }
        defaultValue()
    }

    fun readRawUtf8(target: File): String? = synchronized(lockFor(target)) {
        if (!target.isFile) return null
        runCatching { target.readText(Charsets.UTF_8) }.getOrNull()
    }

    fun deleteFile(target: File): Boolean = synchronized(lockFor(target)) {
        runCatching { backupFileFor(target).delete() }
        runCatching { tempFileFor(target).delete() }
        runCatching { target.delete() }.getOrDefault(false)
    }

    fun moveAtomically(source: File, target: File) {
        try {
            Files.move(
                source.toPath(),
                target.toPath(),
                StandardCopyOption.REPLACE_EXISTING,
                StandardCopyOption.ATOMIC_MOVE,
            )
        } catch (_: AtomicMoveNotSupportedException) {
            Files.move(
                source.toPath(),
                target.toPath(),
                StandardCopyOption.REPLACE_EXISTING,
            )
        }
    }
}
