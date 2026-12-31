package app.secondmoon.tv

import android.content.ContentResolver
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.media.ExifInterface
import android.net.Uri
import java.io.ByteArrayOutputStream
import java.io.File
import java.security.MessageDigest

/**
 * Shared bounded bitmap decoding with EXIF orientation correction and extreme-aspect subsampling.
 */
internal object BitmapDecoder {
    private val HEX_CHARS = "0123456789abcdef".toCharArray()

    fun computeInSampleSize(srcWidth: Int, srcHeight: Int, maxWidth: Int, maxHeight: Int): Int {
        if (srcWidth <= 0 || srcHeight <= 0) return 1
        var sample = 1
        val maxPixels = maxWidth.toLong() * maxHeight.toLong() * 2L
        while (
            (srcWidth / (sample * 2) >= maxWidth && srcHeight / (sample * 2) >= maxHeight) ||
            (srcWidth / sample > maxWidth * 2) ||
            (srcHeight / sample > maxHeight * 2) ||
            ((srcWidth / sample).toLong() * (srcHeight / sample).toLong() > maxPixels)
        ) {
            sample *= 2
        }
        return sample
    }

    fun decodeSampledFile(file: File, maxWidth: Int, maxHeight: Int): Bitmap? {
        if (!file.isFile) return null
        return runCatching {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(file.absolutePath, bounds)
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
            val sample = computeInSampleSize(bounds.outWidth, bounds.outHeight, maxWidth, maxHeight)
            val raw = BitmapFactory.decodeFile(
                file.absolutePath,
                BitmapFactory.Options().apply { inSampleSize = sample },
            ) ?: return null
            val oriented = applyExifOrientation(raw, readExifOrientation(file))
            if (oriented !== raw) raw.recycle()
            val fitted = fitWithin(oriented, maxWidth, maxHeight)
            if (fitted !== oriented) oriented.recycle()
            fitted
        }.getOrNull()
    }

    fun decodeSampledUri(
        resolver: ContentResolver,
        uri: Uri,
        maxWidth: Int,
        maxHeight: Int,
        maxSourceBytes: Int = 24 * 1024 * 1024,
    ): Bitmap? = runCatching {
        // Buffer once to handle one-shot document provider streams and allow EXIF + bounds + decode.
        val bytes = resolver.openInputStream(uri)?.use { input ->
            val out = ByteArrayOutputStream()
            val buf = ByteArray(16 * 1024)
            var total = 0
            while (true) {
                val read = input.read(buf)
                if (read < 0) break
                total += read
                if (total > maxSourceBytes) return null
                out.write(buf, 0, read)
            }
            out.toByteArray()
        } ?: return null

        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        val sample = computeInSampleSize(bounds.outWidth, bounds.outHeight, maxWidth, maxHeight)
        val raw = BitmapFactory.decodeByteArray(
            bytes,
            0,
            bytes.size,
            BitmapFactory.Options().apply { inSampleSize = sample },
        ) ?: return null
        val orientation = runCatching {
            bytes.inputStream().use { ExifInterface(it).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL) }
        }.getOrDefault(ExifInterface.ORIENTATION_NORMAL)
        val oriented = applyExifOrientation(raw, orientation)
        if (oriented !== raw) raw.recycle()
        val fitted = fitWithin(oriented, maxWidth, maxHeight)
        if (fitted !== oriented) oriented.recycle()
        fitted
    }.getOrNull()

    fun fitWithin(source: Bitmap, maxWidth: Int, maxHeight: Int): Bitmap {
        val w = source.width
        val h = source.height
        if (w <= maxWidth && h <= maxHeight) return source
        val scale = minOf(maxWidth.toFloat() / w, maxHeight.toFloat() / h)
        val tw = (w * scale).toInt().coerceAtLeast(1)
        val th = (h * scale).toInt().coerceAtLeast(1)
        return Bitmap.createScaledBitmap(source, tw, th, true)
    }

    fun sha256Short(text: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(text.toByteArray(Charsets.UTF_8))
        val out = CharArray(24)
        for (i in 0 until 12) {
            val v = digest[i].toInt() and 0xFF
            out[i * 2] = HEX_CHARS[v ushr 4]
            out[i * 2 + 1] = HEX_CHARS[v and 0x0F]
        }
        return String(out)
    }

    private fun readExifOrientation(file: File): Int = runCatching {
        ExifInterface(file.absolutePath).getAttributeInt(
            ExifInterface.TAG_ORIENTATION,
            ExifInterface.ORIENTATION_NORMAL,
        )
    }.getOrDefault(ExifInterface.ORIENTATION_NORMAL)

    private fun applyExifOrientation(source: Bitmap, orientation: Int): Bitmap {
        val matrix = Matrix()
        when (orientation) {
            ExifInterface.ORIENTATION_ROTATE_90 -> matrix.postRotate(90f)
            ExifInterface.ORIENTATION_ROTATE_180 -> matrix.postRotate(180f)
            ExifInterface.ORIENTATION_ROTATE_270 -> matrix.postRotate(270f)
            ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> matrix.postScale(-1f, 1f)
            ExifInterface.ORIENTATION_FLIP_VERTICAL -> matrix.postScale(1f, -1f)
            ExifInterface.ORIENTATION_TRANSPOSE -> {
                matrix.postRotate(90f)
                matrix.postScale(-1f, 1f)
            }
            ExifInterface.ORIENTATION_TRANSVERSE -> {
                matrix.postRotate(270f)
                matrix.postScale(-1f, 1f)
            }
            else -> return source
        }
        return Bitmap.createBitmap(source, 0, 0, source.width, source.height, matrix, true)
    }
}
