package app.secondmoon.tv

import android.content.Context
import java.io.File
import java.io.FileOutputStream
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/** Atomic persistence for SandwalkState. Never stores credentials or PIN hashes. */
class SandwalkStore(private val context: Context) {
    private val file = File(context.filesDir, "sandwalk.json")
    private val tempFile = File(context.filesDir, "sandwalk.json.tmp")

    @Synchronized
    fun load(): SandwalkState {
        if (!file.exists()) return SandwalkState()
        return runCatching {
            SandwalkCodec.decode(file.readText(Charsets.UTF_8)) ?: SandwalkState()
        }.getOrElse { SandwalkState() }
    }

    @Synchronized
    fun save(state: SandwalkState): Boolean {
        return runCatching {
            file.parentFile?.mkdirs()
            val encoded = SandwalkCodec.encode(state).toByteArray(Charsets.UTF_8)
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
                Files.move(
                    tempFile.toPath(),
                    file.toPath(),
                    StandardCopyOption.REPLACE_EXISTING
                )
            }
            true
        }.getOrElse {
            tempFile.delete()
            false
        }
    }
}
