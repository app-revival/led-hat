package io.github.apprevival.ledhat.protocol

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Movie
import android.graphics.Paint
import android.graphics.Rect
import android.net.Uri

/** Where an image comes from, kept so it can be converted again for another matrix size. */
class ImageSource(val bytes: ByteArray, val isGif: Boolean)

/** An image or animation already reduced to the device's matrix. */
class HatImage(
    val source: ImageSource,
    val width: Int,
    val height: Int,
    val frames: List<IntArray>,
    val frameMs: Int,
) {
    fun toPayload(): ByteArray =
        Packets.animation(frames.map { Packets.rgbFrame(width, height, it) }, frameMs)

    companion object {
        const val MAX_FRAMES_DEFAULT = 20
    }
}

object ImageFrames {

    fun readUri(context: Context, uri: Uri): ImageSource {
        val bytes = context.contentResolver.openInputStream(uri).use { it?.readBytes() }
            ?: throw IllegalArgumentException("Could not open the file")
        return ImageSource(bytes, context.contentResolver.getType(uri) == "image/gif")
    }

    fun readAsset(context: Context, path: String): ImageSource =
        ImageSource(context.assets.open(path).use { it.readBytes() }, path.endsWith(".gif"))

    fun convert(src: ImageSource, width: Int, height: Int, maxFrames: Int = HatImage.MAX_FRAMES_DEFAULT): HatImage {
        if (src.isGif) convertGif(src, width, height, maxFrames)?.let { return it }
        val bmp = BitmapFactory.decodeByteArray(src.bytes, 0, src.bytes.size)
            ?: throw IllegalArgumentException("Not an image")
        val frame = toMatrix(bmp, width, height)
        bmp.recycle()
        return HatImage(src, width, height, listOf(frame), 200)
    }

    /** Samples up to maxFrames frames spread over the whole GIF. */
    @Suppress("DEPRECATION")
    private fun convertGif(src: ImageSource, width: Int, height: Int, maxFrames: Int): HatImage? {
        val movie = Movie.decodeByteArray(src.bytes, 0, src.bytes.size) ?: return null
        val duration = movie.duration()
        if (duration <= 0 || movie.width() <= 0) return null
        val count = (duration / 100).coerceIn(1, maxFrames)
        val canvasBmp = Bitmap.createBitmap(movie.width(), movie.height(), Bitmap.Config.ARGB_8888)
        val canvas = Canvas(canvasBmp)
        val frames = (0 until count).map { i ->
            canvas.drawColor(Color.BLACK)
            movie.setTime(i * duration / count)
            movie.draw(canvas, 0f, 0f)
            toMatrix(canvasBmp, width, height)
        }
        canvasBmp.recycle()
        return HatImage(src, width, height, frames, (duration / count).coerceIn(50, 1000))
    }

    /** Center crop to the matrix ratio, scale down, transparent becomes black (LED off). */
    fun toMatrix(src: Bitmap, w: Int, h: Int): IntArray {
        val target = w.toFloat() / h
        val srcRatio = src.width.toFloat() / src.height
        val crop = if (srcRatio > target) {
            val cw = (src.height * target).toInt()
            Rect((src.width - cw) / 2, 0, (src.width + cw) / 2, src.height)
        } else {
            val ch = (src.width / target).toInt()
            Rect(0, (src.height - ch) / 2, src.width, (src.height + ch) / 2)
        }
        val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val c = Canvas(out)
        c.drawColor(Color.BLACK)
        c.drawBitmap(src, crop, Rect(0, 0, w, h), Paint(Paint.FILTER_BITMAP_FLAG))
        val px = IntArray(w * h)
        out.getPixels(px, 0, w, 0, 0, w, h)
        out.recycle()
        return IntArray(px.size) { px[it] and 0xFFFFFF }
    }
}
