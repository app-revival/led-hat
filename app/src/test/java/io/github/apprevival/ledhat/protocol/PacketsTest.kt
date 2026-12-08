package io.github.apprevival.ledhat.protocol

import org.junit.Assert.assertEquals
import org.junit.Test

/** Expected bytes come from tools/protocol.py, checked on a real hat. */
class PacketsTest {
    private fun hex(b: ByteArray) = b.joinToString(" ") { "%02X".format(it) }

    @Test
    fun redFrameMatchesReference() {
        val frame = Packets.rgbFrame(32, 16, IntArray(512) { 0xFF0000 })
        val packet = Packets.setDataObject(Packets.animation(listOf(frame), 200), 1)
        assertEquals(1590, packet.size)
        assertEquals(
            "00 00 00 0F 80 04 00 00 00 01 00 00 06 27 C1 00 00 00 09 00 0B 00 01 15 " +
                "00 00 06 0C 00 60 00 20 00 10 18 FF 00 00 FF 00",
            hex(packet.copyOfRange(0, 40)),
        )
        assertEquals("00 07 00 00 C8 D9 00 00 00 08 00 08 00 10", hex(packet.copyOfRange(packet.size - 14, packet.size)))
    }

    @Test
    fun brightnessMatchesReference() {
        val packet = Packets.setDataObject(Packets.brightness(50), 0)
        assertEquals(
            "00 00 00 0F 80 04 00 00 00 00 00 00 00 08 9B 00 00 00 08 00 0E 32 48",
            hex(packet),
        )
    }
}
