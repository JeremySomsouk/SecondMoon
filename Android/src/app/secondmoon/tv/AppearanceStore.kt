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

/** Atomic persistence for AppearanceState and sampled local wallpapers. */
class AppearanceStore(private val context: Context) {
    private val file = File(context.filesDir, "appearance.json")
    private val tempFile = File(context.filesDir, "appearance.json.tmp")
    private val wallpaperDir = File(context.filesDir, "wallpapers")

    fun exists(): Boolean = file.isFile

    @Synchronized
    fun load(legacyMotionFallback: Boolean = true): AppearanceState {
        if (!file.exists()) {
            return AppearanceState(motionEnabled = legacyMotionFallback)
        }
        return runCatching {
            AppearanceCodec.decode(file.readText(Charsets.UTF_8))
                ?: AppearanceState(motionEnabled = legacyMotionFallback)
        }.getOrElse { AppearanceState(motionEnabled = legacyMotionFallback) }
    }

    @Synchronized
    fun save(state: AppearanceState): Boolean {
        return runCatching {
            file.parentFile?.mkdirs()
            val encoded = AppearanceCodec.encode(state).toByteArray(Charsets.UTF_8)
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

    fun importWallpaper(sourceUri: Uri): String? {
        return runCatching {
            wallpaperDir.mkdirs()
            val decoded = decodeSampled(sourceUri, maxWidth = 1920, maxHeight = 1080) ?: return null
            val scaled = fitWithin(decoded, maxWidth = 1920, maxHeight = 1080)
            if (scaled !== decoded) decoded.recycle()
            val key = sha256Short(sourceUri.toString() + ":" + System.currentTimeMillis())
            val outFile = File(wallpaperDir, "$key.jpg")
            val tmp = File(wallpaperDir, "$key.jpg.tmp")
            try {
                FileOutputStream(tmp).use { out ->
                    check(scaled.compress(Bitmap.CompressFormat.JPEG, 88, out))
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

    fun loadWallpaperBitmap(path: String): Bitmap? {
        val target = File(path)
        if (!target.isFile) return null
        return runCatching {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(target.absolutePath, bounds)
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
            var sample = 1
            while (bounds.outWidth / (sample * 2) >= 1920 && bounds.outHeight / (sample * 2) >= 1080) {
                sample *= 2
            }
            BitmapFactory.decodeFile(target.absolutePath, BitmapFactory.Options().apply { inSampleSize = sample })
        }.getOrNull()
    }

    fun deleteWallpaper(path: String?) {
        if (path.isNullOrBlank()) return
        runCatching {
            val target = File(path).canonicalFile
            val root = wallpaperDir.canonicalFile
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
