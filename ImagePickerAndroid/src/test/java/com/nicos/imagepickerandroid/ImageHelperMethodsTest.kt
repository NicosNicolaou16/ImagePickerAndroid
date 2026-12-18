package com.nicos.imagepickerandroid

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.util.Base64
import androidx.test.core.app.ApplicationProvider
import com.nicos.imagepickerandroid.utils.extensions.isCameraPermissionDeclared
import com.nicos.imagepickerandroid.utils.image_helper_methods.ImageHelperMethods
import com.nicos.imagepickerandroid.utils.image_helper_methods.ScaleBitmapModel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE) // real pixels, so compress/decode really work
@Config(sdk = [37])
class ImageHelperMethodsTest {

    private val context: Context = ApplicationProvider.getApplicationContext()
    private val helper = ImageHelperMethods()

    private fun bitmap(width: Int, height: Int) =
        Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)

    /** Creates a JPEG in memory and makes it readable through a content:// Uri, like the Photo Picker returns. */
    private fun jpegUri(width: Int, height: Int): Uri {
        val bytes = ByteArrayOutputStream().also {
            bitmap(width, height).compress(Bitmap.CompressFormat.JPEG, 90, it)
        }.toByteArray()
        val uri = Uri.parse("content://com.nicos.imagepickerandroid.test/images/${width}x$height")
        // A supplier, not a single stream: the library opens the Uri more than once
        // (size first, then pixels, then EXIF)
        shadowOf(context.contentResolver).registerInputStreamSupplier(uri) { ByteArrayInputStream(bytes) }
        return uri
    }

    // ---------- #1 / #16: scaling ----------

    @Test
    fun scaleBitmap_keepAspectRatio_fitsInsideBox() = runTest {
        val result = helper.scaleBitmap(bitmap(4000, 3000), ScaleBitmapModel(500, 500, keepAspectRatio = true)).first()
        assertEquals(500, result!!.width)
        assertEquals(375, result.height)
    }

    @Test
    fun scaleBitmap_keepAspectRatio_neverEnlargesSmallImage() = runTest {
        val original = bitmap(400, 300)
        val result = helper.scaleBitmap(original, ScaleBitmapModel(500, 500, keepAspectRatio = true)).first()
        assertSame(original, result) // unchanged, not copied
    }

    @Test
    fun scaleBitmap_withoutKeepAspectRatio_usesExactSize() = runTest {
        val result = helper.scaleBitmap(bitmap(4000, 3000), ScaleBitmapModel(500, 500)).first()
        assertEquals(500, result!!.width)
        assertEquals(500, result.height)
    }

    @Test
    fun scaleBitmap_nullBitmap_emitsNull() = runTest {
        assertNull(helper.scaleBitmap(null, ScaleBitmapModel(500, 500)).first())
    }

    // ---------- #19: decode at target size ----------

    @Test
    fun calculateInSampleSize_largeImage_returnsPowerOfTwo() {
        assertEquals(2, helper.calculateInSampleSize(4000, 3000, ScaleBitmapModel(1080, 1080)))
    }

    @Test
    fun calculateInSampleSize_smallImage_returnsOne() {
        assertEquals(1, helper.calculateInSampleSize(800, 600, ScaleBitmapModel(1080, 1080)))
    }

    @Test
    @Config(sdk = [27]) // ImageDecoder (API 28+) isn't supported by Robolectric on Windows: test the BitmapFactory path
    fun convertUriToBitmap_withScaleModel_decodesAtTargetSize() {
        val result = helper.convertUriToBitmap(
            context.contentResolver, jpegUri(4000, 3000), ScaleBitmapModel(500, 500, keepAspectRatio = true)
        )
        assertNotNull(result)
        // inSampleSize = 4 → decoded at 1000 × 750 instead of 4000 × 3000 (#19)
        assertEquals(1000, result!!.width)
        assertEquals(750, result.height)
    }

    // ---------- #18: no crash on bad images ----------

    @Test
    fun convertUriToBitmap_nullUri_returnsNull() {
        assertNull(helper.convertUriToBitmap(context.contentResolver, null))
    }

    @Test
    fun convertUriToBitmap_missingImage_returnsNull() {
        val missing = Uri.parse("content://media/external/images/media/999999")
        assertNull(helper.convertUriToBitmap(context.contentResolver, missing))
    }

    // ---------- #10: Uris and bitmaps stay paired ----------

    @Test
    @Config(sdk = [27]) // ImageDecoder (API 28+) isn't supported by Robolectric on Windows: test the BitmapFactory path
    fun decodeUrisToBitmaps_skipsBadUri_keepsListsPaired() {
        val good1 = jpegUri(100, 100)
        val bad = Uri.parse("content://media/external/images/media/999999")
        val good2 = jpegUri(200, 100)

        val decoded = helper.decodeUrisToBitmaps(context.contentResolver, listOf(good1, bad, good2))

        assertEquals(listOf(good1, good2), decoded.uris)
        assertEquals(2, decoded.bitmaps.size)
        assertEquals(200, decoded.bitmaps[1].width) // bitmaps[1] belongs to uris[1]
    }

    // ---------- #17: Base64 ----------

    @Test
    fun convertBitmapToBase64_roundTrip_noLineBreaks() = runTest {
        val base64 = helper.convertBitmapToBase64(bitmap(120, 80)).first()!!
        assertFalse(base64.contains('\n')) // NO_WRAP

        val bytes = Base64.decode(base64, Base64.NO_WRAP)
        val decoded = BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
        assertEquals(120, decoded.width)
        assertEquals(80, decoded.height)
    }

    @Test
    fun convertBitmapToBase64_nullBitmap_emitsNull() = runTest {
        assertNull(helper.convertBitmapToBase64(null).first())
    }

    // ---------- #23: camera permission check ----------

    @Test
    fun isCameraPermissionDeclared_libraryManifest_returnsTrue() {
        // The library's own manifest declares CAMERA
        assertTrue(context.isCameraPermissionDeclared())
    }

    // ---------- #26: unique camera file names ----------

    @Test
    fun createImageFile_isInCacheDirAndUnique() {
        val first = helper.createImageFile(context)
        Thread.sleep(5)
        val second = helper.createImageFile(context)
        assertEquals(context.cacheDir, first.parentFile)
        assertTrue(first.name != second.name)
    }
}