package app.secondmoon.tv

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import java.io.ByteArrayOutputStream
import java.io.File

/** Atomic persistence for AppearanceState and sampled local wallpapers. */
internal class AppearanceStore(context: Context) {
    private val appContext = context.applicationContext
    private val file = File(appContext.filesDir, "appearance.json")
    private val wallpaperDir = File(appContext.filesDir, "wallpapers")

    fun exists(): Boolean = file.isFile

    fun load(legacyMotionFallback: Boolean = true): AppearanceState =
        AtomicFileOps.readWithFallback(file, AppearanceCodec::decode) {
            AppearanceState(motionEnabled = legacyMotionFallback)
        }

    fun save(state: AppearanceState): Boolean =
        AtomicFileOps.writeUtf8(file, AppearanceCodec.encode(state))

    fun importWallpaper(sourceUri: Uri): String? = runCatching {
        wallpaperDir.mkdirs()
        val scaled = BitmapDecoder.decodeSampledUri(
            appContext.contentResolver,
            sourceUri,
            maxWidth = 1920,
            maxHeight = 1080,
        ) ?: return null
        val jpegBytes = try {
            ByteArrayOutputStream().use { out ->
                check(scaled.compress(Bitmap.CompressFormat.JPEG, 88, out))
                out.toByteArray()
            }
        } finally {
            if (!scaled.isRecycled) scaled.recycle()
        }
        val key = BitmapDecoder.sha256Short(sourceUri.toString() + ":" + System.currentTimeMillis())
        val outFile = File(wallpaperDir, "$key.jpg")
        if (AtomicFileOps.writeBytes(outFile, jpegBytes, keepBackup = false)) {
            outFile.absolutePath
        } else {
            null
        }
    }.getOrNull()

    fun loadWallpaperBitmap(path: String): Bitmap? =
        BitmapDecoder.decodeSampledFile(File(path), maxWidth = 1920, maxHeight = 1080)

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
}
