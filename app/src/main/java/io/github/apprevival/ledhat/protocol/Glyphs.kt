package io.github.apprevival.ledhat.protocol

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface

/** Draws 16x16 glyphs with the phone's own font: the hat has no font of its own. */
object Glyphs {
    private const val SIZE = 16

    fun render(ch: Char): ByteArray {
        val bmp = Bitmap.createBitmap(SIZE, SIZE, Bitmap.Config.ARGB_8888)
        val paint = Paint().apply {
            typeface = Typeface.DEFAULT_BOLD
            textSize = 15f
            color = Color.WHITE
            isAntiAlias = false
        }
        val s = ch.toString()
        val w = paint.measureText(s)
        val fm = paint.fontMetrics
        val baseline = (SIZE - (fm.descent - fm.ascent)) / 2 - fm.ascent
        Canvas(bmp).drawText(s, (SIZE - w) / 2, baseline, paint)

        val out = ByteArray(SIZE * 2)
        for (y in 0 until SIZE) for (x in 0 until SIZE) {
            if (Color.alpha(bmp.getPixel(x, y)) > 127) {
                val i = y * 2 + x / 8
                out[i] = (out[i].toInt() or (0x80 shr (x % 8))).toByte()
            }
        }
        bmp.recycle()
        return out
    }

    /** One glyph per position, repeated letters included: the hat pairs them by position. */
    fun wordStockFor(text: String): ByteArray =
        Packets.wordStock(text.map { Packets.glyph(it, render(it)) })
}
