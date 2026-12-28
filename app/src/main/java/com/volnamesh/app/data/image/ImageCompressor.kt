package com.volnamesh.app.data.image

import android.content.ContentResolver
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.net.Uri
import android.os.Build
import androidx.exifinterface.media.ExifInterface
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.IOException
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Produces a small, orientation-correct WebP image for low-bandwidth Mesh links.
 * The hard wire limit is 48 KiB. A 25 KiB minimum cannot be guaranteed for
 * simple/small images without artificially increasing their size, so this
 * compressor guarantees the upper bound and prefers 45 KiB or less.
 */
class ImageCompressor(
    private val contentResolver: ContentResolver
) {
    suspend fun compress(uri: Uri): CompressedImage = withContext(Dispatchers.IO) {
        require(uri.scheme == ContentResolver.SCHEME_CONTENT || uri.scheme == "file") {
            "Поддерживается только локальное фото из галереи или камеры."
        }
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
            ?: throw IOException("Не удалось открыть выбранное фото.")
        require(bounds.outWidth > 0 && bounds.outHeight > 0) { "Файл не является изображением." }

        val orientation = contentResolver.openInputStream(uri)?.use {
            ExifInterface(it).getAttributeInt(
                ExifInterface.TAG_ORIENTATION,
                ExifInterface.ORIENTATION_NORMAL
            )
        } ?: ExifInterface.ORIENTATION_NORMAL

        var sample = 1
        while (max(bounds.outWidth / sample, bounds.outHeight / sample) > MAX_SIDE * 2) {
            sample *= 2
        }
        val decoded = contentResolver.openInputStream(uri)?.use {
            BitmapFactory.decodeStream(
                it,
                null,
                BitmapFactory.Options().apply {
                    inSampleSize = sample
                    inPreferredConfig = Bitmap.Config.ARGB_8888
                }
            )
        } ?: throw IOException("Не удалось декодировать фото.")

        var bitmap = orientAndScale(decoded, orientation)
        if (bitmap !== decoded) decoded.recycle()
        try {
            var best: ByteArray? = null
            for (attempt in 0 until MAX_SCALE_ATTEMPTS) {
                for (quality in QUALITY_STEPS) {
                    val bytes = encode(bitmap, quality)
                    if (bytes.size <= TARGET_BYTES &&
                        (best == null || best.size > TARGET_BYTES || bytes.size > best.size)
                    ) {
                        best = bytes
                    } else if (bytes.size <= HARD_LIMIT_BYTES && best == null) {
                        best = bytes
                    }
                    if (bytes.size <= TARGET_BYTES) break
                }
                val accepted = best
                if (accepted != null && accepted.size <= HARD_LIMIT_BYTES) {
                    return@withContext CompressedImage(accepted, bitmap.width, bitmap.height)
                }
                if (bitmap.width <= MIN_SIDE && bitmap.height <= MIN_SIDE) break
                val nextWidth = max(1, (bitmap.width * SCALE_FACTOR).roundToInt())
                val nextHeight = max(1, (bitmap.height * SCALE_FACTOR).roundToInt())
                val smaller = Bitmap.createScaledBitmap(bitmap, nextWidth, nextHeight, true)
                if (smaller !== bitmap) bitmap.recycle()
                bitmap = smaller
            }
            val fallback = encode(bitmap, MIN_QUALITY)
            if (fallback.size > HARD_LIMIT_BYTES) {
                throw IOException("Не удалось сжать фото до 48 КБ. Выберите другое изображение.")
            }
            CompressedImage(fallback, bitmap.width, bitmap.height)
        } finally {
            bitmap.recycle()
        }
    }

    private fun orientAndScale(source: Bitmap, orientation: Int): Bitmap {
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
        }
        val rotated = if (!matrix.isIdentity) {
            Bitmap.createBitmap(source, 0, 0, source.width, source.height, matrix, true)
        } else source
        val scale = minOf(1f, MAX_SIDE.toFloat() / max(rotated.width, rotated.height))
        if (scale >= 1f) return rotated
        val resized = Bitmap.createScaledBitmap(
            rotated,
            max(1, (rotated.width * scale).roundToInt()),
            max(1, (rotated.height * scale).roundToInt()),
            true
        )
        if (resized !== rotated && rotated !== source) rotated.recycle()
        return resized
    }

    private fun encode(bitmap: Bitmap, quality: Int): ByteArray {
        val output = ByteArrayOutputStream()
        val format = if (Build.VERSION.SDK_INT >= 30) {
            Bitmap.CompressFormat.WEBP_LOSSY
        } else {
            @Suppress("DEPRECATION")
            Bitmap.CompressFormat.WEBP
        }
        check(bitmap.compress(format, quality, output)) { "WebP encoder failed" }
        return output.toByteArray()
    }

    companion object {
        const val MAX_SIDE = 800
        const val HARD_LIMIT_BYTES = 48 * 1024
        const val TARGET_BYTES = 45 * 1024
        private const val MIN_SIDE = 160
        private const val MAX_SCALE_ATTEMPTS = 10
        private const val SCALE_FACTOR = 0.82f
        private const val MIN_QUALITY = 30
        private val QUALITY_STEPS = (75 downTo 30 step 5).toList()
    }
}

data class CompressedImage(
    val bytes: ByteArray,
    val width: Int,
    val height: Int
) {
    init {
        require(bytes.isNotEmpty() && bytes.size <= ImageCompressor.HARD_LIMIT_BYTES)
        require(width in 1..ImageCompressor.MAX_SIDE)
        require(height in 1..ImageCompressor.MAX_SIDE)
    }
}
