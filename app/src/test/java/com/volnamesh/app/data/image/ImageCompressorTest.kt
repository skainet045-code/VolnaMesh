package com.volnamesh.app.data.image

import android.graphics.Bitmap
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import android.content.Context
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.io.FileOutputStream
import kotlin.random.Random

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ImageCompressorTest {
    @Test
    fun compressesPhotoToAtMost48KiBAnd800Pixels() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val source = File.createTempFile("volnamesh-image-test", ".jpg", context.cacheDir)
        try {
            val bitmap = Bitmap.createBitmap(1_200, 900, Bitmap.Config.ARGB_8888)
            val pixels = IntArray(1_200 * 900)
            val random = Random(42)
            for (index in pixels.indices) {
                val red = random.nextInt(256)
                val green = random.nextInt(256)
                val blue = random.nextInt(256)
                pixels[index] = (0xff shl 24) or (red shl 16) or (green shl 8) or blue
            }
            bitmap.setPixels(pixels, 0, 1_200, 0, 0, 1_200, 900)
            FileOutputStream(source).use { output ->
                check(bitmap.compress(Bitmap.CompressFormat.JPEG, 95, output))
            }
            bitmap.recycle()

            val result = ImageCompressor(context.contentResolver).compress(Uri.fromFile(source))

            assertTrue(result.bytes.isNotEmpty())
            assertTrue(result.bytes.size <= 48 * 1024)
            assertTrue(result.width <= 800)
            assertTrue(result.height <= 800)
        } finally {
            source.delete()
        }
    }
}
