# swsdump: back up the watch's flash with an M5StickS3

Reads the TLSR8232's whole flash (512 KB) over its SWS debug pin, using an
M5StickS3 as the programmer. It only reads: the firmware has no flash erase
or write command, and it writes only the few chip registers it needs to halt
the CPU and run the flash's SPI bus.

**Status: untested on hardware.** The protocol follows tools that work on this
chip (see Credits), but this firmware hasn't read a watch yet.

## Wiring

Use the StickS3's Grove port (HY2.0-4P):

| Grove wire | StickS3 | Watch (TLSR8232, 32-pin) |
|---|---|---|
| black | GND | GND (the board's -5V pad is probably ground: check with a meter) |
| yellow | G9 | **SWS, chip pin 1**, through a 1 kΩ resistor if you have one |
| white | G10 | RESETB, chip pin 26 (optional) |
| red | 5V | **nothing**: tape it off |

- Pin 1 is the corner next to the dot on the chip. The board has no SWS pad, so
  solder a thin wire to the pin or to a via that leads to it.
- The resistor protects both sides if the watch's firmware happens to drive
  the pin. Anything from 330 Ω to 1 kΩ is fine.
- Leave the watch on its own battery. Don't connect the StickS3's 3V3 or 5V.
- Before wiring, check with a meter that the yellow and white wires sit at
  3.3 V or less with the StickS3 on.

Without the reset wire, the StickS3 keeps trying until it catches the watch
awake. Pressing the watch's button helps.

## Flashing the StickS3

Arduino IDE: install the M5Stack board package, pick **M5StickS3**, open
`swsdump_sticks3/swsdump_sticks3.ino` and upload. It needs no libraries.

With arduino-cli and Espressif's core, the generic ESP32-S3 board works too:

```powershell
arduino-cli compile --upload -p COM5 --fqbn esp32:esp32:esp32s3:CDCOnBoot=cdc swsdump_sticks3
```

To get the StickS3 into download mode, hold its side button for about two
seconds, until the green LED blinks.

## Dumping

```powershell
.venv\Scripts\pip install pyserial
.venv\Scripts\python tools\swsdump\swsdump.py COM5 kw18-flash-1.bin
.venv\Scripts\python tools\swsdump\swsdump.py COM5 kw18-flash-2.bin
```

It connects, prints the chip ID (5316) and the flash's JEDEC ID, then reads
the flash in 256-byte chunks. A clean chunk is read twice. If any read
differs, the chunk is read until the same data has come back three times. A
full dump takes a few minutes. At the end the watch restarts, unless you pass
`--keep-halted`.

Both runs must print the same SHA-256. Keep the dumps somewhere private, in at
least two places. They hold the vendor's firmware, so they don't go in this
public repo (`backup/` is git-ignored).

## Talking to it by hand

Any serial terminal works. Send one command per line:

| Command | What it does |
|---|---|
| `connect` | resets the watch, halts its CPU, stops its watchdog |
| `id` | reads the chip ID |
| `flashid` | reads the flash's JEDEC ID |
| `read ADDR LEN` | reads LEN (1-256) bytes at hex address ADDR |
| `unit NS` | sets the short pulse length, default 400 ns |
| `speed N` | sets the chip's reply speed register (2-126) |
| `run` | lets the watch's CPU run again |
| `reset` | restarts the watch |
| `version` | prints the firmware version |

## If it doesn't connect

- `ERR no reply from the chip`: check ground and the SWS wire first. Then try
  a longer pulse (`unit 800`, then `connect`).
- It connects, but chunks keep disagreeing: try `speed 16` (slower replies)
  or a different `unit`.

## Credits

The SWS protocol was worked out by pvvx ([TlsrTools](https://github.com/pvvx/TlsrTools),
[TLSRPGM](https://github.com/pvvx/TLSRPGM)). rbaron dumped a TLSR8232 fitness band
with it ([m6-reveng](https://github.com/rbaron/m6-reveng)). David Given's
[telinkdebugger](https://github.com/davidgiven/telinkdebugger) gave the pulse timing.
The [FitPro LT715 project](https://github.com/e-labInnovations/FitPro-LT715-TLSR8232)
gave the flash read sequence for this chip.
