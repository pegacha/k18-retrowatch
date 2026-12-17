"""Writes RetroWatch face files (.rwf). The format is described in README.md."""
import struct
import zlib

MAGIC = b"RWFC"
VERSION = 1
HEADER_SIZE = 16
ASSET_SIZE = 8
ELEMENT_SIZE = 12

ASSET_MASK = 1
ASSET_COLOUR = 2

STATIC = 1
NUMBER = 2
LEVEL = 3
WEATHER = 4
INDICATOR = 5
TEMPERATURE = 6

HOUR = 1
MINUTE = 2
SECOND = 3
MONTH = 4
DAY = 5
STEPS = 6
BATTERY = 7
BLUETOOTH = 8
CHARGING = 9

BLINK = 1


class Asset:
    """A strip of same-sized glyphs, already in the file's byte layout."""

    def __init__(self, kind, width, height, glyphs):
        size = glyph_size(kind, width, height)
        if any(len(glyph) != size for glyph in glyphs):
            raise ValueError("every glyph must be %d bytes" % size)
        self.kind = kind
        self.width = width
        self.height = height
        self.glyphs = glyphs


def glyph_size(kind, width, height):
    if kind == ASSET_MASK:
        return width * ((height + 7) // 8)
    return width * height


class Face:
    def __init__(self, colours):
        self.colours = list(colours)
        self.assets = []
        self.elements = []

    def add_asset(self, asset):
        self.assets.append(asset)
        return len(self.assets) - 1

    def add_element(self, kind, x, y, asset, source=0, colour=1, count=0, advance=0,
                    flags=0, asset2=0, asset3=0):
        self.elements.append(bytes([kind, source, x, y, asset, colour, count, advance,
                                    flags, asset2, asset3, 0]))

    def to_bytes(self):
        tables = (HEADER_SIZE + 3 * len(self.colours) + ASSET_SIZE * len(self.assets)
                  + ELEMENT_SIZE * len(self.elements))
        asset_table = bytearray()
        data = bytearray()
        for asset in self.assets:
            offset = tables + len(data)
            asset_table += struct.pack("<BBBBI", asset.kind, len(asset.glyphs), asset.width,
                                       asset.height, offset)
            for glyph in asset.glyphs:
                data += glyph

        body = bytearray()
        for red, green, blue in self.colours:
            body += bytes([red, green, blue])
        body += asset_table
        for element in self.elements:
            body += element
        body += data

        size = HEADER_SIZE + len(body)
        header = struct.pack("<4sBBBBII", MAGIC, VERSION, len(self.assets), len(self.elements),
                             len(self.colours), size, 0)
        crc = zlib.crc32(header + body) & 0xFFFFFFFF
        return header[:12] + struct.pack("<I", crc) + bytes(body)
