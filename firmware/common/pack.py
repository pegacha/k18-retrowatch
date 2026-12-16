"""Turns a build of one of our images (the dumper's _build/dumper.bin, or
RetroWatch's _build/retrowatch.bin) into an image the KW18's stock update
code accepts, optionally filled in with the watch's identity.

The stock update code (Telink 8232 SDK, ble_ll_ota.o) wants:
- the image size at offset 0x18, and the last packet index equal to
  size // 16. So the image is padded to 16 bytes and 4 bytes are appended,
  which leaves the last 16-byte packet holding just those 4 bytes;
- if byte 6 is 0x5D, a CRC-32 in those 4 bytes: zlib's CRC-32 without the
  final inversion, over everything before them. Any mismatch makes the watch
  refuse the update and keep its stock firmware. With 0x5D, byte 7 must be
  0x02, or the watch refuses the image at its first packet (seen on the KW18,
  2026-12-14: the watch restarted at once, twice);
- with byte 6 = 0x00, no CRC check. Any other value is refused.

The identity block ("KW18IDNT", see firmware/dumper/dump_service.c) gets the watch's own
Bluetooth address and its stock device-info reply with the version lowered,
so the vendor app would see an older KW18. Never commit an image filled in
with a real address.

Usage:
    python pack.py ../dumper/_build/dumper.bin dumper_ota.bin
    python pack.py ../dumper/_build/dumper.bin dumper_ota.bin \\
        --mac AA:BB:CC:11:22:33 --device-info 0cf60a...  [--version 1]
"""

import argparse
import struct
import sys
import zlib

SIZE_OFFSET = 0x18
CHECK_OFFSET = 6
CHECK_ENABLED = 0x5D
CHECK_VERSION_OFFSET = 7
CHECK_VERSION = 0x02  # required with CHECK_ENABLED
MARKER = b"KNLT"
IDENTITY_MARKER = b"KW18IDNT"
PACKET_SIZE = 20


def telink_crc32(data):
    """The CRC the stock update code computes: zlib's, minus the final XOR."""
    return zlib.crc32(data) ^ 0xFFFFFFFF


def parse_mac(text):
    parts = text.split(":")
    if len(parts) != 6:
        raise ValueError(f"not a Bluetooth address: {text}")
    return bytes(int(part, 16) for part in parts)


def fill_identity(image, mac, device_info, version):
    """Writes the identity block. mac is in display order (AA:BB:...)."""
    position = image.find(IDENTITY_MARKER)
    if position < 0 or image.find(IDENTITY_MARKER, position + 1) >= 0:
        raise ValueError("the image must hold exactly one identity block")

    info = bytearray(device_info)
    if len(info) != PACKET_SIZE or info[0] != 0x0C:
        raise ValueError("device info must be the 20-byte reply to 0x0C")
    info[1:3] = struct.pack("<H", version)

    block = position + len(IDENTITY_MARKER)
    image[block] = 0x01
    image[block + 1:block + 7] = mac[::-1]  # the SDK wants the last byte first
    image[block + 7:block + 7 + PACKET_SIZE] = info


def pack(raw, crc_check=True):
    """Returns the image ready to send, from the linker's output."""
    image = bytearray(raw)
    if image[8:12] != MARKER:
        raise ValueError("no KNLT marker at offset 8: not a TLSR8232 image")
    size_field = struct.unpack_from("<I", image, SIZE_OFFSET)[0]
    if size_field != len(image):
        raise ValueError(f"size field {size_field:#x} doesn't match the file ({len(image):#x})")

    image.extend(b"\xff" * (-len(image) % 16))
    image[CHECK_OFFSET] = CHECK_ENABLED if crc_check else 0x00
    if crc_check:
        image[CHECK_VERSION_OFFSET] = CHECK_VERSION
    struct.pack_into("<I", image, SIZE_OFFSET, len(image) + 4)
    crc = telink_crc32(bytes(image)) if crc_check else 0xFFFFFFFF
    image.extend(struct.pack("<I", crc))
    return bytes(image)


def main():
    parser = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    parser.add_argument("input", help="the build, e.g. ../dumper/_build/dumper.bin")
    parser.add_argument("output", help="image to send to the watch")
    parser.add_argument("--mac", help="the watch's Bluetooth address, AA:BB:CC:11:22:33")
    parser.add_argument("--device-info", help="the stock reply to 0x0C, 40 hex digits")
    parser.add_argument("--version", type=int, default=1,
                        help="firmware version to report (default 1, older than any release)")
    parser.add_argument("--no-crc-check", action="store_true",
                        help="leave the stock update's CRC-32 check off")
    args = parser.parse_args()

    with open(args.input, "rb") as source:
        image = bytearray(source.read())
    if args.mac or args.device_info:
        if not (args.mac and args.device_info):
            parser.error("--mac and --device-info go together")
        fill_identity(image, parse_mac(args.mac), bytes.fromhex(args.device_info), args.version)

    packed = pack(image, crc_check=not args.no_crc_check)
    with open(args.output, "wb") as target:
        target.write(packed)
    print(f"{args.output}: {len(packed)} bytes, {(len(packed) + 15) // 16} packets, "
          f"CRC check {'off' if args.no_crc_check else 'on'}, "
          f"identity {'filled in' if args.mac else 'blank'}")


if __name__ == "__main__":
    sys.exit(main())
