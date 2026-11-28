package com.mohdrozaimi.lensa

import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.RadialGradient
import android.graphics.Rect
import android.graphics.Shader
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import android.util.Size
import com.google.android.gms.tasks.Task
import com.google.common.util.concurrent.ListenableFuture
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.segmentation.Segmentation
import com.google.mlkit.vision.segmentation.selfie.SelfieSegmenterOptions
import androidx.core.content.ContextCompat
import kotlinx.coroutines.suspendCancellableCoroutine
import java.nio.ByteOrder
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.roundToInt

suspend fun <T> ListenableFuture<T>.awaitResult(context: Context): T =
    suspendCancellableCoroutine { cont ->
        addListener({
            try {
                cont.resume(get())
            } catch (e: Exception) {
                cont.resumeWithException(e.cause ?: e)
            }
        }, ContextCompat.getMainExecutor(context))
    }

suspend fun <T> Task<T>.awaitTask(): T = suspendCancellableCoroutine { cont ->
    addOnSuccessListener { cont.resume(it) }
    addOnFailureListener { cont.resumeWithException(it) }
}

object ImageTools {

    private val filterPaint get() = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)

    fun fileName(prefix: String): String =
        prefix + SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())

    fun rotate(src: Bitmap, degrees: Int, mirror: Boolean): Bitmap {
        if (degrees == 0 && !mirror) return src
        val m = Matrix()
        if (degrees != 0) m.postRotate(degrees.toFloat())
        if (mirror) m.postScale(-1f, 1f)
        val out = Bitmap.createBitmap(src, 0, 0, src.width, src.height, m, true)
        if (out != src) src.recycle()
        return out
    }

    /**
     * Center-crop to a long:short ratio (keeps orientation of the bitmap)
     * then crops again by [extraZoom] for digital zoom beyond the lens limit.
     */
    fun cropToRatio(src: Bitmap, longOverShort: Float, extraZoom: Float): Bitmap {
        val w = src.width
        val h = src.height
        val landscape = w >= h
        var long = if (landscape) w else h
        var short = if (landscape) h else w
        val current = long.toFloat() / short
        if (longOverShort > 0f) {
            if (current > longOverShort) long = (short * longOverShort).roundToInt()
            else short = (long / longOverShort).roundToInt()
        }
        if (extraZoom > 1.01f) {
            long = (long / extraZoom).roundToInt()
            short = (short / extraZoom).roundToInt()
        }
        val cw = (if (landscape) long else short).coerceIn(1, w)
        val ch = (if (landscape) short else long).coerceIn(1, h)
        if (cw == w && ch == h) return src
        val out = Bitmap.createBitmap(src, (w - cw) / 2, (h - ch) / 2, cw, ch)
        if (out != src) src.recycle()
        return out
    }

    fun applyMatrix(src: Bitmap, m: ColorMatrix): Bitmap {
        val out = Bitmap.createBitmap(src.width, src.height, Bitmap.Config.ARGB_8888)
        Canvas(out).drawBitmap(src, 0f, 0f, Paint().apply { colorFilter = ColorMatrixColorFilter(m) })
        src.recycle()
        return out
    }

    fun vignette(src: Bitmap): Bitmap {
        val out = if (src.isMutable) src else src.copy(Bitmap.Config.ARGB_8888, true).also { src.recycle() }
        val w = out.width.toFloat()
        val h = out.height.toFloat()
        val paint = Paint().apply {
            shader = RadialGradient(
                w / 2f, h / 2f, hypot(w / 2f, h / 2f),
                intArrayOf(Color.TRANSPARENT, Color.TRANSPARENT, 0x70000000),
                floatArrayOf(0f, 0.55f, 1f), Shader.TileMode.CLAMP
            )
        }
        Canvas(out).drawRect(0f, 0f, w, h, paint)
        return out
    }

    /** Cheap but smooth blur: shrink a lot, then scale back up with filtering (two passes). */
    private fun softBlur(src: Bitmap, strength: Float): Bitmap {
        val factor = (4f + strength * 3f)
        val sw = max(1, (src.width / factor).roundToInt())
        val sh = max(1, (src.height / factor).roundToInt())
        val small = Bitmap.createScaledBitmap(src, sw, sh, true)
        val tiny = Bitmap.createScaledBitmap(small, max(1, sw / 2), max(1, sh / 2), true)
        val mid = Bitmap.createBitmap(sw, sh, Bitmap.Config.ARGB_8888)
        Canvas(mid).drawBitmap(tiny, null, Rect(0, 0, sw, sh), filterPaint)
        // mix the two passes for a rounder bokeh
        Canvas(mid).drawBitmap(small, 0f, 0f, Paint().apply { alpha = 110 })
        small.recycle(); tiny.recycle()
        val out = Bitmap.createBitmap(src.width, src.height, Bitmap.Config.ARGB_8888)
        Canvas(out).drawBitmap(mid, null, Rect(0, 0, src.width, src.height), filterPaint)
        mid.recycle()
        return out
    }

    /** Portrait: find the person with ML Kit selfie segmentation and blur the background. */
    suspend fun portrait(src: Bitmap, strength: Float): Bitmap {
        val segSize = 768f
        val scale = segSize / max(src.width, src.height)
        val small = Bitmap.createScaledBitmap(
            src, max(1, (src.width * scale).roundToInt()), max(1, (src.height * scale).roundToInt()), true
        )
        val segmenter = Segmentation.getClient(
            SelfieSegmenterOptions.Builder()
                .setDetectorMode(SelfieSegmenterOptions.SINGLE_IMAGE_MODE)
                .build()
        )
        val mask = try {
            segmenter.process(InputImage.fromBitmap(small, 0)).awaitTask()
        } finally {
            segmenter.close()
            small.recycle()
        }
        val mw = mask.width
        val mh = mask.height
        val buf = mask.buffer
        buf.order(ByteOrder.nativeOrder())
        buf.rewind()
        val px = IntArray(mw * mh)
        for (i in px.indices) {
            val c = buf.float
            // smooth edge: 0.35..0.75 -> 0..1
            val t = ((c - 0.35f) / 0.4f).coerceIn(0f, 1f)
            val a = (t * t * (3 - 2 * t) * 255f).roundToInt()
            px[i] = a shl 24
        }
        val maskSmall = Bitmap.createBitmap(px, mw, mh, Bitmap.Config.ARGB_8888)
        val maskFull = Bitmap.createScaledBitmap(maskSmall, src.width, src.height, true)
        maskSmall.recycle()

        val result = softBlur(src, strength)
        val fg = src.copy(Bitmap.Config.ARGB_8888, true)
        src.recycle()
        Canvas(fg).drawBitmap(maskFull, 0f, 0f, Paint().apply {
            xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_IN)
        })
        maskFull.recycle()
        Canvas(result).drawBitmap(fg, 0f, 0f, null)
        fg.recycle()
        return result
    }

    fun saveJpeg(context: Context, bmp: Bitmap, quality: Int): Uri {
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, fileName("LENSA_") + ".jpg")
            put(MediaStore.MediaColumns.MIME_TYPE, "image/jpeg")
            if (Build.VERSION.SDK_INT >= 29) {
                put(MediaStore.MediaColumns.RELATIVE_PATH, "Pictures/Lensa")
                put(MediaStore.MediaColumns.IS_PENDING, 1)
            }
        }
        val resolver = context.contentResolver
        val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
            ?: throw IllegalStateException("Tak dapat cipta fail")
        resolver.openOutputStream(uri)?.use { bmp.compress(Bitmap.CompressFormat.JPEG, quality, it) }
            ?: throw IllegalStateException("Tak dapat tulis fail")
        if (Build.VERSION.SDK_INT >= 29) {
            values.clear()
            values.put(MediaStore.MediaColumns.IS_PENDING, 0)
            resolver.update(uri, values, null, null)
        }
        bmp.recycle()
        return uri
    }

    fun thumbnail(context: Context, uri: Uri, isVideo: Boolean): Bitmap? = runCatching {
        if (Build.VERSION.SDK_INT >= 29) {
            context.contentResolver.loadThumbnail(uri, Size(240, 240), null)
        } else if (isVideo) {
            MediaMetadataRetriever().run {
                setDataSource(context, uri)
                val f = frameAtTime
                release()
                f
            }
        } else {
            context.contentResolver.openInputStream(uri)?.use {
                BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = 8 })
            }
        }
    }.getOrNull()

    /** Newest photo/video saved by this app (Android 10+). Returns uri + isVideo. */
    fun latestMedia(context: Context): Pair<Uri, Boolean>? {
        if (Build.VERSION.SDK_INT < 29) return null
        fun query(collection: Uri, path: String): Pair<Uri, Long>? = runCatching {
            context.contentResolver.query(
                collection,
                arrayOf(MediaStore.MediaColumns._ID, MediaStore.MediaColumns.DATE_ADDED),
                "${MediaStore.MediaColumns.RELATIVE_PATH} LIKE ?",
                arrayOf("$path%"),
                "${MediaStore.MediaColumns.DATE_ADDED} DESC"
            )?.use { c ->
                if (c.moveToFirst()) ContentUris.withAppendedId(collection, c.getLong(0)) to c.getLong(1) else null
            }
        }.getOrNull()

        val img = query(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, "Pictures/Lensa")
        val vid = query(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, "Movies/Lensa")
        return when {
            img == null && vid == null -> null
            vid == null -> img!!.first to false
            img == null -> vid.first to true
            vid.second > img.second -> vid.first to true
            else -> img.first to false
        }
    }
}
