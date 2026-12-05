package se.familjekalender.app

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.ImageDecoder
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.net.Uri
import android.os.Build
import android.util.AtomicFile
import java.io.File
import kotlin.math.max
import kotlin.math.roundToInt

/** A shallow widget keeps the calendar usable instead of squeezing it under the portrait. */
internal fun loppanPortraitFits(minHeightDp: Int): Boolean = minHeightDp == 0 || minHeightDp >= 350

/** A bounded portrait derivative. The original, URI and pixels never enter sync or backups. */
internal object LoppanWidgetPhoto {
    private const val WIDTH = 560
    private const val HEIGHT = 282
    private const val MAX_INPUT_PIXELS = 120_000_000L
    private const val MAX_DECODE_SIDE = 1600
    private const val OLIVE = 0xff283322.toInt()

    private fun file(context: Context) =
        AtomicFile(File(context.noBackupFilesDir, "widget_loppan_portrait.png"))

    fun exists(context: Context) = file(context).baseFile.isFile

    @Synchronized
    fun load(context: Context): Bitmap? =
        runCatching { file(context).openRead().use { BitmapFactory.decodeStream(it) } }.getOrNull()

    fun import(context: Context, uri: Uri) {
        val source = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            ImageDecoder.decodeBitmap(ImageDecoder.createSource(context.contentResolver, uri)) {
                decoder, info, _ ->
                requireDimensions(info.size.width, info.size.height)
                val divisor = max(1.0, max(info.size.width, info.size.height) / MAX_DECODE_SIDE.toDouble())
                decoder.setTargetSize(
                    (info.size.width / divisor).roundToInt().coerceAtLeast(1),
                    (info.size.height / divisor).roundToInt().coerceAtLeast(1),
                )
                decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            }
        } else {
            val resolver = context.contentResolver
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
            requireDimensions(bounds.outWidth, bounds.outHeight)
            var sample = 1
            while (max(bounds.outWidth, bounds.outHeight) / sample > MAX_DECODE_SIDE) sample *= 2
            val options = BitmapFactory.Options().apply { inSampleSize = sample }
            requireNotNull(resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, options) })
        }

        val rendered = try {
            val result = Bitmap.createBitmap(WIDTH, HEIGHT, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(result)
            canvas.clipPath(Path().apply {
                addRoundRect(RectF(0f, 0f, WIDTH.toFloat(), HEIGHT.toFloat()), 13f, 13f, Path.Direction.CW)
            })
            canvas.drawColor(OLIVE)
            val right = WIDTH.toFloat()
            val bottom = HEIGHT.toFloat()
            val panelLeft = right * .292f
            val photoScale = max((right-panelLeft) / source.width, bottom / source.height)
            val w = source.width * photoScale
            val h = source.height * photoScale
            val top = if (h - bottom > 24f) -24f else 0f
            canvas.save()
            canvas.clipRect(panelLeft, 0f, right, bottom)
            canvas.drawBitmap(
                source, null,
                RectF(right-w, top, right, top+h),
                Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG),
            )
            canvas.restore()
            val fade = LinearGradient(
                0f, 0f, right, 0f,
                intArrayOf(OLIVE, OLIVE, 0xa6283322.toInt(), 0x00283322),
                floatArrayOf(0f, .35f, .50f, .68f), Shader.TileMode.CLAMP,
            )
            canvas.drawRect(0f, 0f, right, bottom, Paint().apply { shader = fade })
            result
        } finally {
            source.recycle()
        }

        try {
            write(context, rendered)
        } finally {
            rendered.recycle()
        }
    }

    private fun requireDimensions(width: Int, height: Int) {
        require(width > 0 && height > 0 && width.toLong() * height <= MAX_INPUT_PIXELS)
    }

    @Synchronized
    private fun write(context: Context, bitmap: Bitmap) {
        val atomic = file(context)
        val out = atomic.startWrite()
        try {
            check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, out))
            atomic.finishWrite(out)
        } catch (error: Exception) {
            atomic.failWrite(out)
            throw error
        }
    }
}
