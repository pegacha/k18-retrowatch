"""Checks pack.py against a model of the stock update code.

The model follows otaWrite() in the 8232 SDK's ble_ll_ota.o as disassembled:
packets of [index, 16 bytes, CRC-16], a CRC-32 over the image when byte 6 is
0x5D (computed nibble by nibble with the library's own table, so it doesn't
share code with pack.py), and acceptance only when the last index equals
size // 16. Packets are built the way the vendor app's OtaPacketParser
builds them.

Usage: python test_pack.py ../../dumper/_build/dumper.bin  (or any build)
"""

import pathlib
import struct
import sys

sys.path.insert(0, str(pathlib.Path(__file__).resolve().parent.parent))
import pack  # noqa: E402

# .rodata.crc32_half_tbl from liblt_5316.a
CRC32_HALF_TABLE = [
    0x00000000, 0x1DB71064, 0x3B6E20C8, 0x26D930AC, 0x76DC4190, 0x6B6B51F4,
    0x4DB26158, 0x5005713C, 0xEDB88320, 0xF00F9344, 0xD6D6A3E8, 0xCB61B38C,
    0x9B64C2B0, 0x86D3D2D4, 0xA00AE278, 0xBDBDF21C,
]


def crc16(data):
    crc = 0xFFFF
    for byte in data:
        for _ in range(8):
            crc = (0xA001 if (crc ^ byte) & 1 else 0) ^ (crc >> 1)
            byte >>= 1
    return crc


def vendor_packets(image):
    """OtaPacketParser: 16-byte chunks, the last padded with 0xFF."""
    total = (len(image) + 15) // 16
    for index in range(total):
        chunk = image[index * 16:(index + 1) * 16]
        body = struct.pack("<H", index) + chunk + b"\xff" * (16 - len(chunk))
        yield body + struct.pack("<H", crc16(body))
    last = total - 1
    yield bytes([0x02, 0xFF, last & 0xFF, last >> 8, ~last & 0xFF, (~last >> 8) & 0xFF])


def stock_update(packets):
    """Returns (accepted, flash) the way the stock update code would."""
    flash = bytearray()
    check_enabled = False
    size = 0
    crc = 0xFFFFFFFF
    stored_crc = None
    last_index = -1

    for packet in packets:
        if packet[:2] == b"\x02\xff":
            index = packet[2] | (packet[3] << 8)
            if index ^ (packet[4] | (packet[5] << 8)) != 0xFFFF or index != last_index:
                return False, flash
            if size == 0 or size >> 4 != last_index:
                return False, flash
            if check_enabled and stored_crc != crc:
                return False, flash
            flash[8] = 0x4B  # ota_set_flag
            return True, flash

        index, data = packet[0] | (packet[1] << 8), bytearray(packet[2:18])
        if crc16(packet[:18]) != packet[18] | (packet[19] << 8) or index != last_index + 1:
            return False, flash
        if index == 0:
            # otaWrite+0x15c: 0x5D needs byte 7 = 2; 0 means no check; anything else fails.
            if data[6] not in (0x00, 0x5D) or (data[6] == 0x5D and data[7] != 0x02):
                return False, flash
            check_enabled = data[6] == 0x5D
        if index == 1:
            size = struct.unpack_from("<I", data, 8)[0]
        if check_enabled:
            if size == 0 or index < size >> 4:
                for byte in data:
                    for nibble in (byte & 0x0F, byte >> 4):
                        crc = (crc >> 4) ^ CRC32_HALF_TABLE[(crc ^ nibble) & 0x0F]
            elif index == size >> 4:
                stored_crc = struct.unpack_from("<I", data, 0)[0]
        if index == 0:
            data[8] = 0xFF  # written blank, set only at the end
        flash.extend(data)
        last_index = index
    return False, flash


def check(name, condition):
    print(f"{'ok  ' if condition else 'FAIL'} {name}")
    if not condition:
        sys.exit(1)


def main():
    raw = pathlib.Path(sys.argv[1]).read_bytes()

    image = pack.pack(raw)
    accepted, flash = stock_update(vendor_packets(image))
    check("packed image is accepted", accepted)
    check("the watch ends up with the image, flag set",
          flash[:len(image)] == image[:8] + b"K" + image[9:])

    plain = pack.pack(raw, crc_check=False)
    check("image without the CRC check is accepted", stock_update(vendor_packets(plain))[0])

    wrong_marker = bytearray(image)
    wrong_marker[7] = 0x00
    check("0x5D without byte 7 = 2 is refused at the first packet",
          not stock_update(vendor_packets(bytes(wrong_marker)))[0])

    # The update code takes an image only if its last packet index equals
    # size // 16, which a size that's a multiple of 16 never meets. pack.py
    # always appends 4 bytes; an unpacked build may or may not be accepted,
    # depending on its length, and the app refuses one without the CRC.
    whole_packets = bytearray(raw) + b"\xff" * (-len(raw) % 16)
    struct.pack_into("<I", whole_packets, 0x18, len(whole_packets))
    check("a build that fills whole packets is refused",
          not stock_update(vendor_packets(bytes(whole_packets)))[0])

    for position in (0x40, len(image) // 2, len(image) - 5):
        broken = bytearray(image)
        broken[position] ^= 0x01
        check(f"one flipped bit at {position:#x} is refused",
              not stock_update(vendor_packets(bytes(broken)))[0])

    filled = bytearray(raw)
    device_info = bytes.fromhex("0cf60a" + "332211ccbbaa" + "0018010100000000000000")
    pack.fill_identity(filled, pack.parse_mac("AA:BB:CC:11:22:33"), device_info, 7)
    block = filled.find(b"KW18IDNT") + 8
    check("identity marked filled", filled[block] == 0x01)
    check("address stored last byte first", filled[block + 1:block + 7] == bytes.fromhex("332211ccbbaa"))
    check("reported version lowered", filled[block + 8:block + 10] == b"\x07\x00")
    check("filled image is accepted", stock_update(vendor_packets(pack.pack(bytes(filled))))[0])
    print("all passed")


if __name__ == "__main__":
    main()
