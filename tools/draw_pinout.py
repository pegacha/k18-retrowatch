"""Draws the TLSR8232F512ET32 (QFN32) pinout, top view, as an SVG for the notes and wiki.

Redrawn from Telink's datasheet DS-TLSR8232-E6 v0.8.5 (Figure 1-4, Table 1-2) rather than
copied, and marked up with what matters for the KW18: reset, SWS, ground and supplies.

Usage (from the repo folder):
    python tools/draw_pinout.py <notes folder>/attachments/TLSR8232-QFN32-pinout.svg
"""
import sys
from xml.sax.saxutils import escape

# (pin, name, function) in datasheet order.
PINS = {
    1: ("PC7", "SWS: single-wire debug"),
    2: ("PA0", "PWM0 / PWM3"),
    3: ("PA1", "UART CTS"),
    4: ("PA2", "UART RTS"),
    5: ("PA3", "I2C clock / UART TX"),
    6: ("PA4", "I2C data / UART RX"),
    7: ("VDD3", "3.3 V supply"),
    8: ("DVSS", "ground"),
    9: ("DVDDDEC", "LDO out"),
    10: ("VDDDEC_F", "flash LDO out"),
    11: ("PA5", "I2C clock"),
    12: ("PA6", "I2C data"),
    13: ("PA7", "PWM5"),
    14: ("PB0", "SPI CS"),
    15: ("PB1", "SPI data out"),
    16: ("PB2", "SPI data in"),
    17: ("PB3", "SPI clock / I2C data"),
    18: ("PB4", "UART TX"),
    19: ("PB5", "UART RX"),
    20: ("PB6", "I2C clock / 32k xtal out"),
    21: ("PB7", "I2C data / 32k xtal in"),
    22: ("XC2", "24 MHz crystal"),
    23: ("XC1", "24 MHz crystal"),
    24: ("AVDD3", "3.3 V supply (RF)"),
    25: ("ANT", "antenna"),
    26: ("RESETB", "reset, active low"),
    27: ("PC1", "PWM2 inv."),
    28: ("PC2", "SPI CS"),
    29: ("PC3", "SPI data out"),
    30: ("PC4", "I2C data / SPI in"),
    31: ("PC5", "I2C clock / SPI clk"),
    32: ("PC6", "PWM4"),
}

# Highlight colour per pin: what matters for this project.
RESET, DEBUG, GROUND, POWER, CLOCK, RF, INTERNAL = "#c62828", "#ef6c00", "#1565c0", "#8e24aa", "#2e7d32", "#6d4c41", "#757575"
HIGHLIGHT = {
    1: DEBUG, 26: RESET, 8: GROUND, 7: POWER, 24: POWER,
    22: CLOCK, 23: CLOCK, 25: RF, 9: INTERNAL, 10: INTERNAL,
}
TEXT = "#212121"

SIZE = 1000
CHIP_LEFT, CHIP_TOP, CHIP_SIZE = 330, 250, 340
CORNER = 22  # keeps the corner pins of neighbouring sides apart
PITCH = (CHIP_SIZE - 2 * CORNER) / 8


def pin_position(pin):
    """Centre of the pin's pad on the chip edge, and which side it is on."""
    if pin <= 8:   # left, top to bottom
        return CHIP_LEFT, CHIP_TOP + CORNER + PITCH * (pin - 0.5), "left"
    if pin <= 16:  # bottom, left to right
        return CHIP_LEFT + CORNER + PITCH * (pin - 8.5), CHIP_TOP + CHIP_SIZE, "bottom"
    if pin <= 24:  # right, bottom to top
        return CHIP_LEFT + CHIP_SIZE, CHIP_TOP + CHIP_SIZE - CORNER - PITCH * (pin - 16.5), "right"
    return CHIP_LEFT + CHIP_SIZE - CORNER - PITCH * (pin - 24.5), CHIP_TOP, "top"  # top, right to left


def pin_svg(pin):
    name, function = PINS[pin]
    colour = HIGHLIGHT.get(pin, TEXT)
    bold = ' font-weight="bold"' if pin in HIGHLIGHT else ""
    x, y, side = pin_position(pin)
    pad_w, pad_h = (22, 26) if side in ("left", "right") else (26, 22)
    parts = [
        f'<rect x="{x - pad_w / 2:.1f}" y="{y - pad_h / 2:.1f}" width="{pad_w}" height="{pad_h}" '
        f'fill="#ffffff" stroke="{colour}" stroke-width="2"/>',
        f'<text x="{x:.1f}" y="{y + 4:.1f}" font-size="12" text-anchor="middle" fill="{colour}"{bold}>{pin}</text>',
    ]
    label = f'<tspan font-weight="bold">{escape(name)}</tspan>  {escape(function)}'
    gap = 20
    if side == "left":
        parts.append(f'<text x="{x - gap:.1f}" y="{y + 5:.1f}" font-size="14" text-anchor="end" fill="{colour}">{label}</text>')
    elif side == "right":
        parts.append(f'<text x="{x + gap:.1f}" y="{y + 5:.1f}" font-size="14" fill="{colour}">{label}</text>')
    elif side == "top":
        parts.append(f'<text transform="translate({x + 5:.1f},{y - gap:.1f}) rotate(-90)" font-size="14" fill="{colour}">{label}</text>')
    else:
        parts.append(f'<text transform="translate({x + 5:.1f},{y + gap:.1f}) rotate(-90)" font-size="14" text-anchor="end" fill="{colour}">{label}</text>')
    return "\n".join(parts)


def legend_svg():
    entries = [
        (RESET, "RESETB: touch to ground for a moment to restart the chip (no battery short needed)"),
        (DEBUG, "SWS: Telink single-wire debug, for reading the flash"),
        (GROUND, "Ground: pin 8 and the large centre pad under the chip"),
        (POWER, "3.3 V supply"),
        (CLOCK, "24 MHz crystal: leave alone"),
        (INTERNAL, "Internal regulator outputs: never drive these"),
        (RF, "Antenna"),
    ]
    rows = []
    top = 815
    for index, (colour, text) in enumerate(entries):
        y = top + index * 22
        rows.append(f'<rect x="60" y="{y - 11}" width="14" height="14" fill="{colour}"/>')
        rows.append(f'<text x="84" y="{y + 1}" font-size="14" fill="{TEXT}">{escape(text)}</text>')
    return "\n".join(rows)


def drawing():
    centre_pad = 120
    cx, cy = CHIP_LEFT + CHIP_SIZE / 2, CHIP_TOP + CHIP_SIZE / 2
    body = [
        f'<rect width="{SIZE}" height="{SIZE}" fill="#ffffff"/>',
        f'<text x="{SIZE / 2}" y="34" font-size="22" font-weight="bold" text-anchor="middle" fill="{TEXT}">'
        "TLSR8232F512ET32 (QFN32, 5 × 5 mm), top view</text>",
        f'<rect x="{CHIP_LEFT}" y="{CHIP_TOP}" width="{CHIP_SIZE}" height="{CHIP_SIZE}" rx="6" fill="#fafafa" stroke="{TEXT}" stroke-width="2"/>',
        f'<circle cx="{CHIP_LEFT + 34}" cy="{CHIP_TOP + 34}" r="8" fill="{TEXT}"/>',
        f'<text x="{CHIP_LEFT + 48}" y="{CHIP_TOP + 39}" font-size="13" fill="{TEXT}">pin 1 dot</text>',
        f'<rect x="{cx - centre_pad / 2}" y="{cy - centre_pad / 2}" width="{centre_pad}" height="{centre_pad}" '
        f'fill="none" stroke="{GROUND}" stroke-width="2" stroke-dasharray="6 4"/>',
        f'<text x="{cx}" y="{cy - 4}" font-size="14" text-anchor="middle" fill="{GROUND}" font-weight="bold">centre pad</text>',
        f'<text x="{cx}" y="{cy + 14}" font-size="14" text-anchor="middle" fill="{GROUND}">ground</text>',
    ]
    body += [pin_svg(pin) for pin in PINS]
    body.append(legend_svg())
    body.append(
        f'<text x="{SIZE - 20}" y="{SIZE - 14}" font-size="12" text-anchor="end" fill="#616161">'
        "Redrawn from Telink datasheet DS-TLSR8232-E6 v0.8.5, Figure 1-4 and Table 1-2</text>"
    )
    return (
        f'<svg xmlns="http://www.w3.org/2000/svg" width="{SIZE}" height="{SIZE}" viewBox="0 0 {SIZE} {SIZE}" '
        'font-family="Segoe UI, Helvetica, Arial, sans-serif">\n' + "\n".join(body) + "\n</svg>\n"
    )


if __name__ == "__main__":
    with open(sys.argv[1], "w", encoding="utf-8", newline="\n") as out:
        out.write(drawing())
