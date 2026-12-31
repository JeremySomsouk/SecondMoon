package app.secondmoon.tv

import android.content.Context
import java.io.File
import java.io.FileOutputStream
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/** Atomic local storage for StartupPreference. */
class StartupStore(private val context: Context) {
    private val file = File(context.filesDir, "startup.json")
    private val tempFile = File(context.filesDir, "startup.json.tmp")

    @Synchronized
    fun load(): StartupPreference {
        if (!file.exists()) return StartupPreference()
        return runCatching {
            StartupCodec.decode(file.readText(Charsets.UTF_8)) ?: StartupPreference()
        }.getOrElse { StartupPreference() }
    }

    @Synchronized
    fun save(preference: StartupPreference): Boolean {
        return runCatching {
            file.parentFile?.mkdirs()
            val encoded = StartupCodec.encode(preference).toByteArray(Charsets.UTF_8)
            FileOutputStream(tempFile).use { out ->
                out.write(encoded)
                out.flush()
                out.fd.sync()
            }
            try {
                Files.move(
                    tempFile.toPath(),
                    file.toPath(),
                    StandardCopyOption.ATOMIC_MOVE,
                    StandardCopyOption.REPLACE_EXISTING
                )
            } catch (_: AtomicMoveNotSupportedException) {
                Files.move(tempFile.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING)
            }
            true
        }.getOrElse {
            tempFile.delete()
            false
        }
    }
}
