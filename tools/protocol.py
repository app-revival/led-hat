#!/usr/bin/env python3
"""Packet encoder for SPOTLED-compatible LED hats (32x16 BLE matrix).

Builds the byte sequences the hat expects and prints a few examples
(test vectors). All multi-byte numbers are big endian.

    python3 tools/protocol.py
"""

import struct


def checksum(data: bytes) -> int:
    """Sum of the bytes; above 255 the two's complement is used."""
    s = sum(data)
    if s > 255:
        s = -s
    return s & 0xFF


# Short commands (characteristic FF21)

def short_cmd(cmd_id: int, content: bytes = b"", serial: int = 0) -> bytes:
    """[length 1B][id 1B][content]; with no content, a 2-byte serial number."""
    body = content if content else struct.pack(">H", serial & 0xFFFF)
    return bytes([len(body) + 2, cmd_id & 0xFF]) + body


def start_sending(serial: int, cmd_id: int, total_len: int) -> bytes:
    return short_cmd(0x01, struct.pack(">HHI", serial, cmd_id, total_len))


def end_sending(tx_id: int, cmd_id: int, total_len: int) -> bytes:
    return short_cmd(0x03, struct.pack(">HHI", tx_id, cmd_id, total_len))


# Objects

def obj(obj_id: int, content: bytes, follow: bytes = b"") -> bytes:
    """[length 4B = content+7][id 2B][content][checksum], then the sub-objects."""
    head = struct.pack(">IH", len(content) + 7, obj_id) + content + b"\x00"
    head = head[:-1] + bytes([checksum(head)])
    return head + follow


def time_obj(keep_ms: int) -> bytes:
    return obj(0x07, bytes([0]) + struct.pack(">H", keep_ms))


def effect_obj(mode: int) -> bytes:
    return obj(0x08, bytes([mode]))


def rgb888_frame(w: int, h: int, pixels: list[int]) -> bytes:
    """24-bit frame (object 0x60), pixels row by row from the top left."""
    data = b"".join(struct.pack(">I", p & 0xFFFFFF)[1:] for p in pixels)
    return obj(0x60, struct.pack(">HHB", w, h, 24) + data)


def animation(frames: list[bytes], keep_ms: int = 200, effect: int = 0) -> bytes:
    follow = b"".join(frames) + time_obj(min(keep_ms, 1000)) + effect_obj(effect)
    return obj(0x0B, struct.pack(">H", len(frames)), follow)


def glyph(code: int, w: int, h: int, bitmap: bytes) -> bytes:
    """One character bitmap (object 0x0D): width padded to 8, MSB first."""
    return obj(0x0D, bytes([1]) + struct.pack(">HHH", w, h, code) + bytes([len(bitmap)]) + bitmap)


def word_stock(glyphs: list[bytes]) -> bytes:
    return obj(0x05, struct.pack(">H", len(glyphs)), b"".join(glyphs))


def text(s: str, colors: list[int], speed_ms: int = 200, effect: int = 3) -> bytes:
    """Text (object 0x04): per character a color (0x02) and a UTF-16 code (0x03)."""
    follow = b""
    for ch, c in zip(s, colors):
        follow += obj(0x02, struct.pack(">I", c & 0xFFFFFF)[1:])
        follow += obj(0x03, struct.pack(">H", ord(ch)))
    follow += time_obj(speed_ms) + effect_obj(effect)
    return obj(0x04, struct.pack(">H", len(s)) + bytes([1]), follow)


def brightness(v: int) -> bytes:
    return obj(0x0E, bytes([v]))


# Long commands (characteristic FF22)

def long_cmd(cmd_id: int, content: bytes, follow: bytes = b"", sn: int = 0) -> bytes:
    """[length 4B = content+11][id 2B][SN 4B][content][checksum], then the payload."""
    sn_field = struct.pack(">i", sn if sn < 128 else sn - 256)  # SN is a signed byte
    head = struct.pack(">IH", len(content) + 11, cmd_id) + sn_field + content + b"\x00"
    head = head[:-1] + bytes([checksum(head)])
    return head + follow


def set_data_object(payload: bytes, sn: int = 0) -> bytes:
    return long_cmd(0x8004, struct.pack(">I", len(payload)), payload, sn)


def hexs(b: bytes) -> str:
    return b.hex(" ").upper()


if __name__ == "__main__":
    print("Version         ", hexs(short_cmd(0x10, serial=0)))
    print("Screen info     ", hexs(short_cmd(0x12, serial=1)))
    print("Capabilities    ", hexs(short_cmd(0x1A, serial=2)))
    print("Receive block   ", hexs(short_cmd(0x14, serial=3)))

    b = set_data_object(brightness(50))
    print("\nBrightness 50, long command:", hexs(b))
    print("  Start:", hexs(start_sending(4, 0x8004, len(b))))
    print("  End (tx 0x0001):", hexs(end_sending(1, 0x8004, len(b))))

    red = rgb888_frame(32, 16, [0xFF0000] * 512)
    anim = set_data_object(animation([red], keep_ms=200))
    print(f"\nAnimation, one red 32x16 frame: {len(anim)} bytes, head:")
    print(" ", hexs(anim[:40]), "...")
    print("  tail:", hexs(anim[-14:]))

    t = set_data_object(text("HI", [0xFFFFFF, 0xFF0000]))
    print("\nText 'HI' white and red, scrolling left:", hexs(t))
