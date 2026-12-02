package com.vaehl.solace

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.net.Uri
import android.os.Build
import java.io.File
import java.io.FileOutputStream
import kotlin.math.max
import kotlin.math.roundToInt

object ImageUtils {

    fun saveResizedAttachment(context: Context, sourceUri: Uri, maxEdgePx: Int = 896): Result<File> {
        return runCatching {
            val dir = File(context.filesDir, "attachments").apply { mkdirs() }
            val outFile = File(dir, "img_${System.currentTimeMillis()}.jpg")

            val bmp: Bitmap = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                val src = ImageDecoder.createSource(context.contentResolver, sourceUri)
                ImageDecoder.decodeBitmap(src) { decoder, info, _ ->
                    decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                    val w = info.size.width.coerceAtLeast(1)
                    val h = info.size.height.coerceAtLeast(1)
                    val maxDim = max(w, h)
                    if (maxDim > maxEdgePx) {
                        val ratio = maxEdgePx.toFloat() / maxDim.toFloat()
                        decoder.setTargetSize(
                            (w * ratio).roundToInt().coerceAtLeast(1),
                            (h * ratio).roundToInt().coerceAtLeast(1),
                        )
                    }
                }
            } else {
                // Single-read fallback so streams that cannot be reopened still succeed
                val bytes = context.contentResolver.openInputStream(sourceUri)?.use { it.readBytes() }
                    ?: error("Could not read image stream")
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
                val maxDim = max(bounds.outWidth, bounds.outHeight).coerceAtLeast(1)
                var sample = 1
                while (maxDim / (sample * 2) >= maxEdgePx) sample *= 2
                val decoded = BitmapFactory.decodeByteArray(
                    bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = sample }
                ) ?: error("Failed to decode image bytes")
                val scaled = scaleDownIfNeeded(decoded, maxEdgePx)
                if (scaled !== decoded) decoded.recycle()
                scaled
            }

            try {
                FileOutputStream(outFile).use { fos ->
                    bmp.compress(Bitmap.CompressFormat.JPEG, 88, fos)
                }
            } finally {
                bmp.recycle()
            }
            outFile
        }
    }

    fun saveResizedFile(context: Context, sourceFile: File, maxEdgePx: Int = 896): Result<File> {
        return runCatching {
            if (!sourceFile.exists() || sourceFile.length() <= 0L) {
                error("Captured photo file is empty")
            }
            saveResizedAttachment(context, Uri.fromFile(sourceFile), maxEdgePx).getOrThrow()
        }
    }

    private fun scaleDownIfNeeded(src: Bitmap, maxEdgePx: Int): Bitmap {
        val maxDim = max(src.width, src.height)
        if (maxDim <= maxEdgePx) return src
        val ratio = maxEdgePx.toFloat() / maxDim.toFloat()
        val w = (src.width * ratio).roundToInt().coerceAtLeast(1)
        val h = (src.height * ratio).roundToInt().coerceAtLeast(1)
        return Bitmap.createScaledBitmap(src, w, h, true)
    }

    fun decodeThumbnail(path: String, maxEdgePx: Int = 512): Bitmap? {
        return runCatching {
            val f = File(path)
            if (!f.exists()) return null
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(path, bounds)
            val maxDim = max(bounds.outWidth, bounds.outHeight).coerceAtLeast(1)
            var sample = 1
            while (maxDim / (sample * 2) >= maxEdgePx) sample *= 2
            BitmapFactory.decodeFile(path, BitmapFactory.Options().apply { inSampleSize = sample })
        }.getOrNull()
    }
}
