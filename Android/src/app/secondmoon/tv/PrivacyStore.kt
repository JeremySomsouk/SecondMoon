package app.secondmoon.tv

import android.content.Context
import java.io.File
import java.io.FileOutputStream
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/** Atomic local storage for PrivacyState, kept separate from layout.json and excluded from backups. */
class PrivacyStore(private val context: Context) {
    private val file = File(context.filesDir, "privacy.json")
    private val tempFile = File(context.filesDir, "privacy.json.tmp")

    @Synchronized
    fun load(): PrivacyState {
        if (!file.exists()) return PrivacyState()
        return runCatching {
            PrivacyCodec.decode(file.readText(Charsets.UTF_8)) ?: PrivacyState()
        }.getOrElse { PrivacyState() }
    }

    @Synchronized
    fun save(state: PrivacyState): Boolean {
        return runCatching {
            file.parentFile?.mkdirs()
            val encoded = PrivacyCodec.encode(state).toByteArray(Charsets.UTF_8)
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
