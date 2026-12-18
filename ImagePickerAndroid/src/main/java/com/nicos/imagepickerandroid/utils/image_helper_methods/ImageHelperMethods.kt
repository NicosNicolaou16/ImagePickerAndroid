package com.nicos.imagepickerandroid.utils.image_helper_methods

import android.content.ContentResolver
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.net.Uri
import android.os.Build
import android.util.Base64
import androidx.annotation.VisibleForTesting
import androidx.core.graphics.scale
import com.nicos.imagepickerandroid.model.DecodedImages
import com.nicos.imagepickerandroid.utils.extensions.getUriWithFileProvider
import com.nicos.imagepickerandroid.utils.extensions.rotateIfNeeded
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

internal class ImageHelperMethods {

    companion object {
        private const val PATTERN_DATE_FORMAT: String = "yyyyMMdd_HHmmss_SSS"
    }

    /**
     * Converts a Uri into a Bitmap, upright on every API level.
     *
     * When [scaleBitmapModel] is given, the image is decoded directly at (or close to) the target
     * size, so the full-size bitmap is never created in memory. The final exact size is still
     * applied by scaleBitmap / scaleBitmapList afterwards.
     *
     * @param contentResolver content resolver from Activity/Context
     * @param uri the image Uri returned by the picker or camera
     * @param scaleBitmapModel optional target size, null decodes at full size
     * @return the decoded bitmap, or null if the Uri is null or the image could not be read
     * */
    internal fun convertUriToBitmap(
        contentResolver: ContentResolver,
        uri: Uri?,
        scaleBitmapModel: ScaleBitmapModel? = null,
    ): Bitmap? {
        if (uri == null) return null
        return try {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) {
                decodeSampledBitmap(contentResolver, uri, scaleBitmapModel)
                    ?.let { contentResolver.rotateIfNeeded(uri, it) }
            } else {
                ImageDecoder.decodeBitmap(
                    ImageDecoder.createSource(
                        contentResolver,
                        uri
                    )
                ) { decoder, info, _ ->
                    decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                    if (scaleBitmapModel != null) {
                        val (w, h) = targetSize(info.size.width, info.size.height, scaleBitmapModel)
                        if (w != info.size.width || h != info.size.height) decoder.setTargetSize(
                            w,
                            h
                        )
                    }
                }
            }
        } catch (e: Exception) {
            // The image could not be read (corrupted, deleted or unsupported): return null instead of crashing
            e.printStackTrace()
            null
        }
    }

    /**
     * API < 28: decodes the image, using inSampleSize to skip pixels when a target size is given.
     * The file is read twice: first only its size (no pixels), then the pixels at the chosen sample.
     * */
    private fun decodeSampledBitmap(
        contentResolver: ContentResolver,
        uri: Uri,
        scaleBitmapModel: ScaleBitmapModel?,
    ): Bitmap? {
        val options = BitmapFactory.Options()
        if (scaleBitmapModel != null) {
            options.inJustDecodeBounds = true
            contentResolver.openInputStream(uri)
                ?.use { BitmapFactory.decodeStream(it, null, options) }
            options.inSampleSize =
                calculateInSampleSize(options.outWidth, options.outHeight, scaleBitmapModel)
            options.inJustDecodeBounds = false
        }
        return contentResolver.openInputStream(uri)
            ?.use { BitmapFactory.decodeStream(it, null, options) }
    }

    /**
     * Largest power of 2 that still keeps the decoded image at least as big as the target,
     * so the final resize only shrinks. It compares the short side of the image with the long
     * side of the target, so it stays correct whether or not the photo is later rotated by EXIF.
     * */
    @VisibleForTesting
    internal fun calculateInSampleSize(width: Int, height: Int, model: ScaleBitmapModel): Int {
        if (width <= 0 || height <= 0) return 1
        val shortSide = minOf(width, height)
        val target = maxOf(model.width, model.height)
        var sample = 1
        while (shortSide / (sample * 2) >= target) sample *= 2
        return sample
    }

    /**
     * This method return the image from Intent when take with Camera
     * @param intent pass intent instance
     * */
    internal fun getExtrasBitmapAccordingWithSDK(intent: Intent) =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) intent.extras?.getParcelable(
            "data",
            Bitmap::class.java
        ) else intent.extras?.get("data") as? Bitmap

    /**
     * This method converted a bitmap to a base64 value
     * @param bitmap gives a bitmap
     * */
    internal fun convertBitmapToBase64(bitmap: Bitmap?) = flow {
        if (bitmap != null) {
            try {
                val byteArrayOutputStream = ByteArrayOutputStream()
                bitmap.compress(Bitmap.CompressFormat.JPEG, 100, byteArrayOutputStream)
                val bytes: ByteArray = byteArrayOutputStream.toByteArray()
                emit(Base64.encodeToString(bytes, Base64.NO_WRAP))
            } catch (e: Exception) {
                e.printStackTrace()
                emit(null)
            }
        } else
            emit(null)
    }.flowOn(Dispatchers.Default)

    /**
     * This method converted a list of bitmaps to a list of base64 values
     * @param bitmapList list of bitmap
     * */
    internal fun convertListOfBitmapsToListOfBase64(bitmapList: MutableList<Bitmap>?) = flow {
        if (bitmapList != null) {
            try {
                val bitmapListToBase64List = mutableListOf<String>()
                bitmapList.forEach { bitmap ->
                    val byteArrayOutputStream = ByteArrayOutputStream()
                    bitmap.compress(Bitmap.CompressFormat.JPEG, 100, byteArrayOutputStream)
                    val bytes: ByteArray = byteArrayOutputStream.toByteArray()
                    bitmapListToBase64List.add(Base64.encodeToString(bytes, Base64.NO_WRAP))
                }
                emit(bitmapListToBase64List)
            } catch (e: Exception) {
                e.printStackTrace()
                emit(null)
            }
        } else
            emit(null)
    }.flowOn(Dispatchers.Default)

    /**
     * The method is using to change the scale of bitmap
     * @param bitmap gives a bitmap
     * @param scaleBitmapModel set height and width for given bitmap
     * */
    internal fun scaleBitmap(bitmap: Bitmap?, scaleBitmapModel: ScaleBitmapModel) = flow {
        if (bitmap != null) {
            try {
                emit(
                    resize(bitmap, scaleBitmapModel)
                )
            } catch (e: Exception) {
                e.printStackTrace()
                emit(null)
            }
        } else
            emit(null)
    }.flowOn(Dispatchers.Default)

    /**
     * The method is using to change the scale of bitmap
     * @param bitmapList gives a bitmap list
     * @param scaleBitmapModel set height and width for given bitmap
     * */
    internal fun scaleBitmapList(
        bitmapList: MutableList<Bitmap>,
        scaleBitmapModel: ScaleBitmapModel
    ) =
        flow {
            try {
                val bitmapAfterScaleList = mutableListOf<Bitmap>()
                bitmapList.forEach { bitmap ->
                    bitmapAfterScaleList.add(
                        resize(bitmap, scaleBitmapModel)
                    )
                }
                emit(bitmapAfterScaleList)
            } catch (e: Exception) {
                e.printStackTrace()
                emit(null)
            }
        }.flowOn(Dispatchers.Default)

    /**
     * Final size for an image of [width] × [height]:
     * exactly model.width × model.height, or fit inside it (never enlarged) when keepAspectRatio is true.
     * */
    private fun targetSize(width: Int, height: Int, model: ScaleBitmapModel): Pair<Int, Int> {
        if (!model.keepAspectRatio) return model.width to model.height
        val ratio = minOf(model.width.toFloat() / width, model.height.toFloat() / height, 1f)
        return (width * ratio).roundToInt().coerceAtLeast(1) to
                (height * ratio).roundToInt().coerceAtLeast(1)
    }

    /**
     * Resizes a bitmap according to [scaleBitmapModel].
     * Exact size when keepAspectRatio is false; fit inside the box, keeping the shape, when true.
     * */
    private fun resize(bitmap: Bitmap, scaleBitmapModel: ScaleBitmapModel): Bitmap {
        val (w, h) = targetSize(bitmap.width, bitmap.height, scaleBitmapModel)
        return if (w == bitmap.width && h == bitmap.height) bitmap else bitmap.scale(w, h)
    }

    internal fun getUriFromBitmap(context: Context, bitmap: Bitmap): Uri {
        val file = createImageFile(context)
        FileOutputStream(file).use { out ->
            bitmap.compress(Bitmap.CompressFormat.JPEG, 100, out)
        }
        return file.getUriWithFileProvider(context)
    }

    /**
     * Creates a new, unique file for a camera or preview image.
     *
     * @param context context used to find the cache directory
     * @return the new (still empty) file
     * */
    internal fun createImageFile(context: Context): File {
        val timestamp = SimpleDateFormat(PATTERN_DATE_FORMAT, Locale.getDefault()).format(
            Date()
        )
        val fileName = "${timestamp}.jpg"
        return File(context.cacheDir, fileName)
    }

    /**
     * Deletes a camera image file created by the library.
     * Used for files the developer never receives (cancelled photos, Base64 camera),
     * so it never removes a Uri the app might still use. Errors are ignored.
     * @param context context used to access the content resolver
     * @param uri FileProvider Uri of the file to delete
     * */
    internal fun deleteCameraFile(context: Context, uri: Uri) {
        try {
            context.contentResolver.delete(uri, null, null)
        } catch (e: Exception) {
            e.printStackTrace()
        }
    }

    /**
     * Decodes each Uri into a Bitmap, keeping Uris and Bitmaps paired.
     * A Uri that fails to decode is skipped together with its Bitmap, so the two lists never drift apart.
     * Call this from a background dispatcher (it reads files).
     * @param contentResolver content resolver from Activity/Context
     * @param uris list of uris returned by the picker
     * @param scaleBitmapModel optional target size, used to decode each image at a smaller size
     * */
    internal fun decodeUrisToBitmaps(
        contentResolver: ContentResolver,
        uris: List<Uri>,
        scaleBitmapModel: ScaleBitmapModel? = null
    ): DecodedImages {
        val validUris = mutableListOf<Uri>()
        val bitmaps = mutableListOf<Bitmap>()
        uris.forEach { uri ->
            val bitmap = try {
                convertUriToBitmap(
                    contentResolver = contentResolver,
                    uri = uri,
                    scaleBitmapModel = scaleBitmapModel
                )
            } catch (e: Exception) {
                e.printStackTrace()
                null
            }
            if (bitmap != null) {
                validUris.add(uri)
                bitmaps.add(bitmap)
            }
        }
        return DecodedImages(uris = validUris, bitmaps = bitmaps)
    }
}