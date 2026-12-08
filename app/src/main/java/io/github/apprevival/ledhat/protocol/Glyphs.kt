package io.github.apprevival.ledhat.protocol

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface

/**
 * Draws square glyphs with the phone's own font: the device has no font of its own.
 * The side is the short side of the matrix (16 on a 32x16 hat).
 */
object Glyphs {

    fun render(ch: Char, size: Int): ByteArray {
        val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val paint = Paint().apply {
            typeface = Typeface.DEFAULT_BOLD
            textSize = size * 0.94f
            color = Color.WHITE
            isAntiAlias = false
        }
        val s = ch.toString()
        val w = paint.measureText(s)
        val fm = paint.fontMetrics
        val baseline = (size - (fm.descent - fm.ascent)) / 2 - fm.ascent
        Canvas(bmp).drawText(s, (size - w) / 2, baseline, paint)

        val bytesPerRow = (size + 7) / 8
        val out = ByteArray(bytesPerRow * size)
        for (y in 0 until size) for (x in 0 until size) {
            if (Color.alpha(bmp.getPixel(x, y)) > 127) {
                val i = y * bytesPerRow + x / 8
                out[i] = (out[i].toInt() or (0x80 shr (x % 8))).toByte()
            }
        }
        bmp.recycle()
        return out
    }

    /** One glyph per position, repeated letters included: the device pairs them by position. */
    fun wordStockFor(text: String, size: Int): ByteArray =
        Packets.wordStock(text.map { Packets.glyph(it, size, render(it, size)) })
}
