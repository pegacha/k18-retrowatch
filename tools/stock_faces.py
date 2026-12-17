"""Renders the three built-in watch faces of the KW18 stock firmware, off the watch.

Each face is drawn from the stock image's own graphics, at the positions its drawing
routine uses, with random values for everything the face shows: time, date, steps,
battery, weather, temperature and Bluetooth. The notes page "Stock Watch Faces" explains
where each address and position comes from.

Usage (from the repo folder):
    python tools/stock_faces.py                    # random values
    python tools/stock_faces.py --seed 40495       # the same values again
    python tools/stock_faces.py --out renders --scale 4

Writes face1.png, face2.png and face3.png (in the watch's order) and faces.png, which
shows all three with the values used. Needs Pillow.
"""
import argparse
import random
from pathlib import Path

from PIL import Image, ImageDraw, ImageFont

PROJECT_ROOT = Path(__file__).resolve().parent.parent
DEFAULT_IMAGE = PROJECT_ROOT / "firmware" / "stock" / "kw18-stock-2806.bin"

SCREEN_SIZE = (160, 80)

# Weather codes the phone sends (opcode 1D), as the notes name them.
WEATHER_NAMES = {
    0: "unknown", 1: "sunny", 2: "overcast", 3: "light rain", 4: "rain", 5: "heavy rain",
    6: "thunderstorm", 7: "snow", 8: "heavy snow", 9: "sleet", 10: "partly cloudy", 12: "fog",
}

# Colour graphics (faces 1 and 3), one byte per pixel.
BIG_DIGITS = 0x3E080          # 20x28, 560 bytes each
BIG_COLON = 0x3F660           # 8x28
SMALL_DIGITS = 0x411F8        # 8x13, 104 bytes each
SMALL_SLASH = 0x41608         # 4x13
SMALL_MINUS = 0x4163C         # 4x13
SMALL_CELSIUS = 0x41670       # 12x13
SMALL_FAHRENHEIT = 0x4170C    # 12x13
BLUETOOTH = 0x417A8           # 8x13
BATTERY_LEVELS = 0x3DD60      # 16x10, 160 bytes each
WEATHER_ICONS = 0x3F740       # 38x30, 1140 bytes each
WEATHER_ICON_5 = 0x1A140      # the sixth icon is kept in the code area

# (address, x, y, width, height) of each frame part.
FRAME_FACE_1 = [
    (0x65E81, 0, 0, 160, 21),
    (0x66BA1, 0, 66, 160, 14),
    (0x65C0B, 0, 21, 14, 45),
    (0x659EF, 148, 21, 12, 45),
]
FRAME_FACE_3 = [
    (0x3CC80, 20, 0, 120, 18),
    (0x3D4F0, 20, 62, 120, 18),
    (0x3C000, 0, 0, 20, 80),
    (0x3C640, 140, 0, 20, 80),
]

# Face 2: one-bit glyphs from a font in the code area, drawn in one colour.
FONT = 0x19B20
FONT_BATTERY = FONT               # 12x8, 12 bytes each
FONT_MID_DIGITS = FONT + 60       # 14x22, 42 bytes each
FONT_BIG_DIGITS = FONT + 480      # 20x30, 80 bytes each
FONT_COLON = FONT + 0x500         # 11x30
FONT_SMALL_DIGITS = FONT + 0x52C  # 8x12, 16 bytes each
FONT_DOT = FONT + 0x5CC           # 4x12
FONT_BLUETOOTH = FONT + 0x610     # 8x12
FONT_MINUS = 0x1A0F4              # 4x12
FONT_CELSIUS = 0x1A0FC            # 13x12
FONT_FAHRENHEIT = 0x1A116         # 13x12
FACE_2_COLOUR = (0x00, 0xFF, 0xF7)
FACE_2_ICONS = 0x6508F            # 20x20 colour, 400 bytes each
FACE_2_BOX = [
    (0x64DC7, 68, 5, 89, 4),
    (0x64F2B, 68, 29, 89, 4),
    (0x64D9F, 68, 9, 1, 20),
    (0x64DB3, 156, 9, 1, 20),
]


class StockGraphics:
    """Reads pictures out of the stock firmware image."""

    def __init__(self, image_path):
        self.data = Path(image_path).read_bytes()

    def colour(self, address, width, height):
        """One byte per pixel (RGB332), rows top to bottom."""
        picture = Image.new("RGB", (width, height))
        picture.putdata([rgb332_to_rgb(b) for b in self.data[address:address + width * height]])
        return picture

    def mask(self, address, width, height):
        """One bit per pixel: each byte holds 8 rows of one column, lowest bit on top."""
        mask = Image.new("L", (width, height))
        for y in range(height):
            for x in range(width):
                if self.data[address + (y >> 3) * width + x] >> (y & 7) & 1:
                    mask.putpixel((x, y), 255)
        return mask


def rgb332_to_rgb(value):
    """As the firmware sends a pixel: 0 is black, anything else becomes RGB565 with the low bits set."""
    if value == 0:
        return (0, 0, 0)
    red = (value >> 5 & 7) << 2 | 3
    green = (value >> 2 & 7) << 3 | 7
    blue = (value & 3) << 3 | 7
    return (red << 3 | red >> 2, green << 2 | green >> 4, blue << 3 | blue >> 2)


def icon_slot(weather_code):
    """The firmware's table from the phone's weather code to one of its six icons."""
    if weather_code == 1:
        return 0  # sun
    if weather_code == 12:
        return 1  # fog
    if 3 <= weather_code <= 6:
        return 2  # rain
    if 7 <= weather_code <= 9:
        return 3  # snow
    if weather_code == 2:
        return 4  # cloud
    return 5      # partly cloudy


def battery_level(percent):
    return 4 if percent > 99 else percent // 20


def temperature_text(values):
    """A minus sign if below zero, up to two digits, then C or F (the glyph adds the degree sign).
    Without weather data the firmware shows two dashes instead of the number."""
    unit = "F" if values["fahrenheit"] else "C"
    if values.get("no_weather"):
        return "--" + unit
    celsius = values["celsius"]
    value = round(celsius * 9 / 5 + 32) if values["fahrenheit"] else celsius
    sign = "-" if value < 0 else ""
    return sign + str(abs(value) % 100) + ("F" if values["fahrenheit"] else "C")


def random_values(rng):
    return {
        "hour": rng.randint(0, 23),
        "minute": rng.randint(0, 59),
        "second": rng.randint(0, 59),
        "month": rng.randint(1, 12),
        "day": rng.randint(1, 28),
        "steps": rng.randint(0, 99999),
        "battery": rng.randint(0, 100),
        "weather": rng.choice(sorted(WEATHER_NAMES)),
        "celsius": rng.randint(-15, 38),
        "fahrenheit": rng.random() < 0.3,
        "connected": rng.random() < 0.7,
    }


def tens_and_ones(number):
    return number // 10 % 10, number % 10


class FramedFace:
    """Faces 1 and 3: colour digits inside a frame. Both use the same layout."""

    def __init__(self, graphics, frame):
        self.graphics = graphics
        self.frame = frame

    def draw(self, values):
        screen = Image.new("RGB", SCREEN_SIZE)
        for address, x, y, width, height in self.frame:
            self.paste(screen, address, x, y, width, height)

        slot = icon_slot(values["weather"])
        icon = WEATHER_ICON_5 if slot == 5 else WEATHER_ICONS + slot * 1140
        self.paste(screen, icon, 112, 30, 38, 30)
        self.paste(screen, BATTERY_LEVELS + battery_level(values["battery"]) * 160, 110, 22, 16, 10)

        temperature = temperature_text(values)
        self.write(screen, 106 - self.text_width(temperature), 54, temperature)

        hour_tens, hour_ones = tens_and_ones(values["hour"])
        minute_tens, minute_ones = tens_and_ones(values["minute"])
        for digit, x in ((hour_tens, 20), (hour_ones, 40), (minute_tens, 68), (minute_ones, 88)):
            self.paste(screen, BIG_DIGITS + digit * 560, x, 20, 20, 28)
        self.paste(screen, BIG_COLON, 60, 20, 8, 28)

        if values["connected"]:
            self.paste(screen, BLUETOOTH, 60, 54, 8, 13)
        self.write(screen, 20, 54, "%02d/%02d" % (values["month"], values["day"]))
        return screen

    def paste(self, screen, address, x, y, width, height):
        screen.paste(self.graphics.colour(address, width, height), (x, y))

    def write(self, screen, x, y, text):
        """The small colour font: digits, '/', '-', C and F."""
        for char in text:
            address, width, advance = self.small_glyph(char)
            self.paste(screen, address, x, y, width, 13)
            x += advance

    def text_width(self, text):
        return sum(self.small_glyph(char)[2] for char in text)

    @staticmethod
    def small_glyph(char):
        """(address, width, advance) of one character."""
        if char.isdigit():
            return SMALL_DIGITS + int(char) * 104, 8, 8
        return {
            "/": (SMALL_SLASH, 4, 4),
            "-": (SMALL_MINUS, 4, 5),
            "C": (SMALL_CELSIUS, 12, 12),
            "F": (SMALL_FAHRENHEIT, 12, 12),
        }[char]


class DigitalFace:
    """Face 2: one-colour digits on black, with a boxed weather panel.

    `colour` replaces the cyan. With `box_in_colour` the box is drawn in that colour too, as
    RetroWatch draws it (every lit pixel of the stock box in the one colour).
    """

    def __init__(self, graphics, colour=FACE_2_COLOUR, box_in_colour=False):
        self.graphics = graphics
        self.colour = colour
        self.box_in_colour = box_in_colour

    def draw(self, values):
        screen = Image.new("RGB", SCREEN_SIZE)
        for address, x, y, width, height in FACE_2_BOX:
            box = self.graphics.colour(address, width, height)
            if self.box_in_colour:
                lit = box.convert("L").point(lambda level: 255 if level else 0)
                box = Image.new("RGB", (width, height))
                box.paste(self.colour, (0, 0, width, height), lit)
            screen.paste(box, (x, y))

        x = 94
        for char in temperature_text(values):
            if char.isdigit():
                self.glyph(screen, FONT_SMALL_DIGITS + int(char) * 16, x, 13, 8, 12)
                x += 8
            elif char == "-":
                self.glyph(screen, FONT_MINUS, x, 13, 4, 12)
                x += 4
            else:
                self.glyph(screen, FONT_CELSIUS if char == "C" else FONT_FAHRENHEIT, x, 13, 13, 12)
                x += 13

        self.glyph(screen, FONT_BATTERY + battery_level(values["battery"]) * 12, 140, 15, 12, 8)
        icon = self.graphics.colour(FACE_2_ICONS + icon_slot(values["weather"]) * 400, 20, 20)
        screen.paste(icon, (71, 7))
        if values["connected"]:
            self.glyph(screen, FONT_BLUETOOTH, 130, 13, 8, 12)

        hour_tens, hour_ones = tens_and_ones(values["hour"])
        minute_tens, minute_ones = tens_and_ones(values["minute"])
        for digit, x in ((hour_tens, 14), (hour_ones, 34), (minute_tens, 65), (minute_ones, 86)):
            self.glyph(screen, FONT_BIG_DIGITS + digit * 80, x, 42, 20, 30)
        if values.get("colon", True):
            self.glyph(screen, FONT_COLON, 54, 42, 11, 30)

        month_tens, month_ones = tens_and_ones(values["month"])
        day_tens, day_ones = tens_and_ones(values["day"])
        for digit, x in ((month_tens, 10), (month_ones, 18), (day_tens, 30), (day_ones, 38)):
            self.glyph(screen, FONT_SMALL_DIGITS + digit * 16, x, 6, 8, 12)
        self.glyph(screen, FONT_DOT, 26, 6, 4, 12)

        steps = min(values["steps"], 99999)
        for place, x in enumerate((10, 18, 26, 34, 42)):
            digit = steps // 10 ** (4 - place) % 10
            self.glyph(screen, FONT_SMALL_DIGITS + digit * 16, x, 22, 8, 12)

        second_tens, second_ones = tens_and_ones(values["second"])
        self.glyph(screen, FONT_MID_DIGITS + second_tens * 42, 114, 50, 14, 22)
        self.glyph(screen, FONT_MID_DIGITS + second_ones * 42, 128, 50, 14, 22)
        return screen

    def glyph(self, screen, address, x, y, width, height):
        screen.paste(self.colour, (x, y, x + width, y + height), self.graphics.mask(address, width, height))


def describe(values, with_steps_and_seconds):
    """The values a face shows, as lines of text for the overview."""
    seconds = ":%02d" % values["second"] if with_steps_and_seconds else ""
    temperature = temperature_text(values)
    lines = [
        "%02d:%02d%s   date %02d/%02d" % (values["hour"], values["minute"], seconds, values["month"], values["day"]),
        "weather %d (%s), icon %d   temperature %s %s" % (
            values["weather"], WEATHER_NAMES[values["weather"]], icon_slot(values["weather"]),
            temperature[:-1], temperature[-1]),
        "battery %d%%   Bluetooth %s" % (values["battery"], "connected" if values["connected"] else "off"),
    ]
    if with_steps_and_seconds:
        lines.append("steps %d" % values["steps"])
    return lines


def load_font(size):
    for name in ("consola.ttf", "DejaVuSansMono.ttf", "Menlo.ttc"):
        try:
            return ImageFont.truetype(name, size)
        except OSError:
            continue
    return ImageFont.load_default(size)


def overview(faces, scale):
    """All faces one below the other, each with its title and values."""
    width, height = SCREEN_SIZE[0] * scale, SCREEN_SIZE[1] * scale
    line_height = 6 * scale
    block = height + 50 * scale
    sheet = Image.new("RGB", (width + 15 * scale, block * len(faces) + 5 * scale), (24, 24, 28))
    draw = ImageDraw.Draw(sheet)
    title_font, text_font = load_font(5 * scale), load_font(4 * scale + 2)
    margin = 7 * scale
    for index, (title, screen, lines) in enumerate(faces):
        top = 5 * scale + index * block
        draw.text((margin, top), title, font=title_font, fill=(235, 235, 235))
        sheet.paste(screen.resize((width, height), Image.NEAREST), (margin, top + 8 * scale))
        for number, line in enumerate(lines):
            draw.text((margin, top + 11 * scale + height + number * line_height), line,
                      font=text_font, fill=(170, 170, 180))
    return sheet


def main():
    parser = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    parser.add_argument("--image", default=DEFAULT_IMAGE, help="stock firmware image (default: %(default)s)")
    parser.add_argument("--out", default=".", help="folder for the pictures (default: the current one)")
    parser.add_argument("--seed", type=int, help="seed for the random values, to repeat a render")
    parser.add_argument("--scale", type=int, default=4, help="pixels per screen pixel (default: 4)")
    args = parser.parse_args()

    seed = args.seed if args.seed is not None else random.randrange(1_000_000)
    rng = random.Random(seed)
    graphics = StockGraphics(args.image)
    out = Path(args.out)
    out.mkdir(parents=True, exist_ok=True)

    values = [random_values(rng) for _ in range(3)]
    faces = [
        ("Face 1 (index 0)", FramedFace(graphics, FRAME_FACE_1).draw(values[0]), describe(values[0], False)),
        ("Face 2 (index 1)", DigitalFace(graphics).draw(values[1]), describe(values[1], True)),
        ("Face 3 (index 2)", FramedFace(graphics, FRAME_FACE_3).draw(values[2]), describe(values[2], False)),
    ]
    for number, (_, screen, _) in enumerate(faces, start=1):
        size = (SCREEN_SIZE[0] * args.scale, SCREEN_SIZE[1] * args.scale)
        screen.resize(size, Image.NEAREST).save(out / ("face%d.png" % number))
    overview(faces, args.scale).save(out / "faces.png")
    print("seed %d: wrote face1.png, face2.png, face3.png and faces.png to %s" % (seed, out))


if __name__ == "__main__":
    main()
