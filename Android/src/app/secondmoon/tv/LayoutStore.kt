package app.secondmoon.tv

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import java.io.File
import java.io.FileOutputStream
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest

class LayoutStore(private val context: Context) {
    private val file = File(context.filesDir, "layout.json")
    private val tempFile = File(context.filesDir, "layout.json.tmp")
    private val artworkDir = File(context.filesDir, "artwork")

    @Synchronized
    fun load(): LayoutState {
        if (!file.exists()) return LayoutState()
        return runCatching {
            LayoutCodec.decode(file.readText(Charsets.UTF_8)) ?: LayoutState()
        }.getOrElse { LayoutState() }
    }

    @Synchronized
    fun save(state: LayoutState): Boolean {
        return runCatching {
            file.parentFile?.mkdirs()
            val encoded = LayoutCodec.encode(state).toByteArray(Charsets.UTF_8)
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

    fun importArtwork(sourceUri: Uri, componentId: String): String? {
        return runCatching {
            artworkDir.mkdirs()
            val decoded = decodeSampled(sourceUri, maxWidth = 320, maxHeight = 180) ?: return null
            val scaled = fitWithin(decoded, maxWidth = 320, maxHeight = 180)
            if (scaled !== decoded) decoded.recycle()
            val hash = sha256Short(componentId + ":" + System.currentTimeMillis())
            val outFile = File(artworkDir, "$hash.png")
            val tmp = File(artworkDir, "$hash.png.tmp")
            try {
                FileOutputStream(tmp).use { out ->
                    check(scaled.compress(Bitmap.CompressFormat.PNG, 90, out))
                    out.flush()
                    out.fd.sync()
                }
                scaled.recycle()
                try {
                    Files.move(
                        tmp.toPath(),
                        outFile.toPath(),
                        StandardCopyOption.ATOMIC_MOVE,
                        StandardCopyOption.REPLACE_EXISTING
                    )
                } catch (_: AtomicMoveNotSupportedException) {
                    Files.move(tmp.toPath(), outFile.toPath(), StandardCopyOption.REPLACE_EXISTING)
                }
                outFile.absolutePath
            } catch (error: Exception) {
                tmp.delete()
                if (!scaled.isRecycled) scaled.recycle()
                throw error
            }
        }.getOrNull()
    }

    fun deleteArtwork(path: String?) {
        if (path.isNullOrBlank()) return
        runCatching {
            val target = File(path).canonicalFile
            val root = artworkDir.canonicalFile
            if (target.path.startsWith(root.path + File.separator)) {
                target.delete()
            }
        }
    }

    private fun decodeSampled(uri: Uri, maxWidth: Int, maxHeight: Int): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        context.contentResolver.openInputStream(uri)?.use { stream ->
            BitmapFactory.decodeStream(stream, null, bounds)
        } ?: return null
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        var sample = 1
        while (bounds.outWidth / (sample * 2) >= maxWidth && bounds.outHeight / (sample * 2) >= maxHeight) {
            sample *= 2
        }
        val options = BitmapFactory.Options().apply { inSampleSize = sample }
        return context.contentResolver.openInputStream(uri)?.use { stream ->
            BitmapFactory.decodeStream(stream, null, options)
        }
    }

    private fun fitWithin(source: Bitmap, maxWidth: Int, maxHeight: Int): Bitmap {
        val w = source.width
        val h = source.height
        if (w <= maxWidth && h <= maxHeight) return source
        val scale = minOf(maxWidth.toFloat() / w, maxHeight.toFloat() / h)
        val tw = (w * scale).toInt().coerceAtLeast(1)
        val th = (h * scale).toInt().coerceAtLeast(1)
        return Bitmap.createScaledBitmap(source, tw, th, true)
    }

    private fun sha256Short(text: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(text.toByteArray(Charsets.UTF_8))
        return digest.take(12).joinToString("") { "%02x".format(it) }
    }
}
