package io.github.apprevival.ledhat.protocol

import java.io.ByteArrayOutputStream

/**
 * Packet encoder for SPOTLED-compatible LED hats. All numbers are big endian.
 * See tools/protocol.py for the same encoder in Python, with test vectors.
 */
object Packets {
    const val CMD_SET_DATA_OBJECT = 0x8004

    const val SHORT_VERSION = 0x10
    const val SHORT_SCREEN = 0x12
    const val SHORT_RECEIVE_BLOCK = 0x14
    const val SHORT_CAPABILITIES = 0x1A

    const val EFFECT_STILL = 0
    const val EFFECT_SCROLL_LEFT = 3

    fun checksum(data: ByteArray): Byte {
        var sum = 0
        for (b in data) sum += b.toInt() and 0xFF
        if (sum > 255) sum = -sum
        return (sum and 0xFF).toByte()
    }

    private fun u16(v: Int) = byteArrayOf((v shr 8).toByte(), v.toByte())
    private fun u32(v: Int) = byteArrayOf((v shr 24).toByte(), (v shr 16).toByte(), (v shr 8).toByte(), v.toByte())
    private fun rgb(c: Int) = byteArrayOf((c shr 16).toByte(), (c shr 8).toByte(), c.toByte())

    /** Short command on FF21: [length][id][content], or a 2-byte serial when there is no content. */
    fun shortCmd(id: Int, content: ByteArray = ByteArray(0), serial: Int = 0): ByteArray {
        val body = if (content.isNotEmpty()) content else u16(serial)
        return byteArrayOf((body.size + 2).toByte(), id.toByte()) + body
    }

    fun startSending(serial: Int, cmdId: Int, totalLength: Int) =
        shortCmd(0x01, u16(serial) + u16(cmdId) + u32(totalLength))

    fun endSending(transaction: Int, cmdId: Int, totalLength: Int) =
        shortCmd(0x03, u16(transaction) + u16(cmdId) + u32(totalLength))

    /** Object: [length = content+7][id][content][checksum], then sub-objects (not counted). */
    fun obj(id: Int, content: ByteArray, follow: ByteArray = ByteArray(0)): ByteArray {
        val head = u32(content.size + 7) + u16(id) + content + byteArrayOf(0)
        head[head.size - 1] = checksum(head)
        return head + follow
    }

    /** Long command on FF22: [length = content+11][id][SN 4B signed][content][checksum], then the payload. */
    fun longCmd(id: Int, content: ByteArray, follow: ByteArray, sn: Int): ByteArray {
        val signedSn = sn.toByte().toInt() // the SN is a signed byte spread on 4 bytes
        val head = u32(content.size + 11) + u16(id) + u32(signedSn) + content + byteArrayOf(0)
        head[head.size - 1] = checksum(head)
        return head + follow
    }

    fun setDataObject(payload: ByteArray, sn: Int) =
        longCmd(CMD_SET_DATA_OBJECT, u32(payload.size), payload, sn)

    fun time(ms: Int) = obj(0x07, byteArrayOf(0) + u16(ms))
    fun effect(mode: Int) = obj(0x08, byteArrayOf(mode.toByte()))
    fun brightness(value: Int) = obj(0x0E, byteArrayOf(value.coerceIn(0, 100).toByte()))

    /** One square glyph (object 0x0D): rows padded to whole bytes, most significant bit on the left. */
    fun glyph(code: Char, size: Int, bitmap: ByteArray) =
        obj(0x0D, byteArrayOf(1) + u16(size) + u16(size) + u16(code.code) + byteArrayOf(bitmap.size.toByte()) + bitmap)

    fun wordStock(glyphs: List<ByteArray>): ByteArray {
        val out = ByteArrayOutputStream()
        glyphs.forEach { out.write(it) }
        return obj(0x05, u16(glyphs.size), out.toByteArray())
    }

    /** Text (object 0x04): a color and a character per letter, then speed and effect. */
    fun text(s: String, colors: List<Int>, speedMs: Int, effect: Int): ByteArray {
        val out = ByteArrayOutputStream()
        s.forEachIndexed { i, ch ->
            out.write(obj(0x02, rgb(colors[i])))
            out.write(obj(0x03, u16(ch.code)))
        }
        out.write(time(speedMs))
        out.write(effect(effect))
        return obj(0x04, u16(s.length) + byteArrayOf(1), out.toByteArray())
    }

    /** One 24-bit frame (object 0x60), pixels row by row from the top left. */
    fun rgbFrame(width: Int, height: Int, pixels: IntArray): ByteArray {
        val data = ByteArrayOutputStream()
        pixels.forEach { data.write(rgb(it)) }
        // The pixels are part of the frame's content (counted in its length and checksum).
        return obj(0x60, u16(width) + u16(height) + byteArrayOf(24) + data.toByteArray())
    }

    fun animation(frames: List<ByteArray>, frameMs: Int, effect: Int = EFFECT_STILL): ByteArray {
        val out = ByteArrayOutputStream()
        frames.forEach { out.write(it) }
        out.write(time(frameMs.coerceAtMost(1000)))
        out.write(effect(effect))
        return obj(0x0B, u16(frames.size), out.toByteArray())
    }
}
