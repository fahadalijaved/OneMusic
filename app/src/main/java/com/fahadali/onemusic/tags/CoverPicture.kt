package com.fahadali.onemusic.tags

import android.content.ContentResolver
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.graphics.Matrix
import android.media.ExifInterface
import android.net.Uri
import android.os.Build
import android.util.Log
import java.io.ByteArrayOutputStream
import java.io.InputStream
import kotlin.math.max
import kotlin.math.roundToInt
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** A picture from the phone made ready to go into a song's file: at most [MAX_PX] a side, as JPEG. */
object CoverPicture {

    const val MAX_PX = 1000
    private const val QUALITY = 90

    /** The picture at [uri]; null when it can't be read. */
    suspend fun from(resolver: ContentResolver, uri: Uri, io: CoroutineDispatcher = Dispatchers.IO): ByteArray? = withContext(io) {
        runCatching { decode(resolver, uri)?.let(::jpeg) }.onFailure { Log.w("CoverPicture", "couldn't read the picture", it) }.getOrNull()
    }

    private fun decode(resolver: ContentResolver, uri: Uri): Bitmap? {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            // Upright by itself, unlike BitmapFactory.
            return ImageDecoder.decodeBitmap(ImageDecoder.createSource(resolver, uri)) { decoder, info, _ ->
                val (w, h) = fitted(info.size.width, info.size.height)
                decoder.setTargetSize(w, h)
                decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            }
        }
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
        val options = BitmapFactory.Options().apply { inSampleSize = (max(bounds.outWidth, bounds.outHeight) / MAX_PX).coerceAtLeast(1) }
        val picture = resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, options) } ?: return null
        val turn = resolver.openInputStream(uri)?.use(::turnOf) ?: 0f
        if (turn == 0f) return picture
        return Bitmap.createBitmap(picture, 0, 0, picture.width, picture.height, Matrix().apply { postRotate(turn) }, true)
    }

    /** How far a photo has to be turned to stand upright: the camera only notes how it was held. */
    private fun turnOf(photo: InputStream): Float =
        when (ExifInterface(photo).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)) {
            ExifInterface.ORIENTATION_ROTATE_90 -> 90f
            ExifInterface.ORIENTATION_ROTATE_180 -> 180f
            ExifInterface.ORIENTATION_ROTATE_270 -> 270f
            else -> 0f
        }

    private fun jpeg(picture: Bitmap): ByteArray {
        val (w, h) = fitted(picture.width, picture.height)
        // JPEG has no transparency: what was see-through becomes white.
        val flat = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        android.graphics.Canvas(flat).apply {
            drawColor(android.graphics.Color.WHITE)
            drawBitmap(picture, null, android.graphics.Rect(0, 0, w, h), android.graphics.Paint(android.graphics.Paint.FILTER_BITMAP_FLAG))
        }
        return ByteArrayOutputStream().also { flat.compress(Bitmap.CompressFormat.JPEG, QUALITY, it) }.toByteArray()
    }

    /** [width] by [height] made to fit [MAX_PX], its shape kept; a smaller picture stays as it is. */
    fun fitted(width: Int, height: Int): Pair<Int, Int> {
        val long = max(width, height)
        if (long <= MAX_PX) return width to height
        val scale = MAX_PX.toFloat() / long
        return (width * scale).roundToInt().coerceAtLeast(1) to (height * scale).roundToInt().coerceAtLeast(1)
    }
}
