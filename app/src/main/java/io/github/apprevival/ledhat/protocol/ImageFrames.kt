package io.github.apprevival.ledhat.protocol

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ImageDecoder
import android.graphics.Movie
import android.graphics.Paint
import android.graphics.Rect
import android.net.Uri
import android.os.Build

/** An image or animation already reduced to the hat's 32x16 matrix. */
class HatImage(val frames: List<IntArray>, val frameMs: Int) {
    fun toPayload(): ByteArray =
        Packets.animation(frames.map { Packets.rgbFrame(WIDTH, HEIGHT, it) }, frameMs)

    companion object {
        const val WIDTH = 32
        const val HEIGHT = 16
        const val MAX_FRAMES = 20 // what the hat reports
    }
}

object ImageFrames {

    suspend fun load(context: Context, uri: Uri): HatImage {
        val type = context.contentResolver.getType(uri)
        if (type == "image/gif") loadGif(context, uri)?.let { return it }
        return HatImage(listOf(toMatrix(loadStill(context, uri))), 200)
    }

    private fun loadStill(context: Context, uri: Uri): Bitmap =
        if (Build.VERSION.SDK_INT >= 28) {
            ImageDecoder.decodeBitmap(ImageDecoder.createSource(context.contentResolver, uri)) { d, _, _ ->
                d.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            }
        } else {
            context.contentResolver.openInputStream(uri).use { BitmapFactory.decodeStream(it) }
                ?: throw IllegalArgumentException("Not an image")
        }

    /** Samples up to 20 frames spread over the whole GIF. */
    @Suppress("DEPRECATION")
    private fun loadGif(context: Context, uri: Uri): HatImage? {
        val bytes = context.contentResolver.openInputStream(uri).use { it?.readBytes() } ?: return null
        val movie = Movie.decodeByteArray(bytes, 0, bytes.size) ?: return null
        val duration = movie.duration()
        if (duration <= 0 || movie.width() <= 0) return null
        val count = (duration / 100).coerceIn(1, HatImage.MAX_FRAMES)
        val canvasBmp = Bitmap.createBitmap(movie.width(), movie.height(), Bitmap.Config.ARGB_8888)
        val canvas = Canvas(canvasBmp)
        val frames = (0 until count).map { i ->
            canvas.drawColor(Color.BLACK)
            movie.setTime(i * duration / count)
            movie.draw(canvas, 0f, 0f)
            toMatrix(canvasBmp)
        }
        canvasBmp.recycle()
        return HatImage(frames, (duration / count).coerceIn(50, 1000))
    }

    /** Center crop to 2:1, scale to 32x16, transparent becomes black (LED off). */
    fun toMatrix(src: Bitmap): IntArray {
        val w = HatImage.WIDTH
        val h = HatImage.HEIGHT
        val srcRatio = src.width.toFloat() / src.height
        val crop = if (srcRatio > 2f) {
            val cw = src.height * 2
            Rect((src.width - cw) / 2, 0, (src.width + cw) / 2, src.height)
        } else {
            val ch = src.width / 2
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
