package app.secondmoon.tv

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import java.io.ByteArrayOutputStream
import java.io.File

internal class LayoutStore(context: Context) {
    private val appContext = context.applicationContext
    private val file = File(appContext.filesDir, "layout.json")
    private val artworkDir = File(appContext.filesDir, "artwork")

    fun load(): LayoutState =
        AtomicFileOps.readWithFallback(file, LayoutCodec::decode, ::LayoutState)

    fun save(state: LayoutState): Boolean =
        AtomicFileOps.writeUtf8(file, LayoutCodec.encode(state))

    fun importArtwork(sourceUri: Uri, componentId: String): String? = runCatching {
        artworkDir.mkdirs()
        val scaled = BitmapDecoder.decodeSampledUri(
            appContext.contentResolver,
            sourceUri,
            maxWidth = 512,
            maxHeight = 288,
        ) ?: return null
        val pngBytes = try {
            ByteArrayOutputStream().use { out ->
                check(scaled.compress(Bitmap.CompressFormat.PNG, 100, out))
                out.toByteArray()
            }
        } finally {
            if (!scaled.isRecycled) scaled.recycle()
        }
        val hash = BitmapDecoder.sha256Short(componentId + ":" + System.currentTimeMillis())
        val outFile = File(artworkDir, "$hash.png")
        if (AtomicFileOps.writeBytes(outFile, pngBytes, keepBackup = false)) {
            outFile.absolutePath
        } else {
            null
        }
    }.getOrNull()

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
}
