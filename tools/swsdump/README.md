# swsdump: back up the watch's flash with an M5StickS3

Reads the TLSR8232's whole flash (512 KB) over its SWS debug pin, using an
M5StickS3 as the programmer. It only reads: the firmware has no flash erase
or write command, and it writes only the few chip registers it needs to halt
the CPU and run the flash's SPI bus.

**Status: not working yet.** On the first try (2026-12-14) the KW18's SWS line
sat at 0 V and the chip never answered, though the wiring checked out. The
stock firmware probably takes the pin over; wiring the reset line (below) is
the next thing to try. Details are on the wiki's Firmware Backup page.

## Wiring

![Wiring](wiring.svg)

Two wires, from the StickS3's Hat header (the 16-pin header on top):

| StickS3 | Watch (TLSR8232, 32-pin) |
|---|---|
| GND (header pin 1) | GND (the board's -5V pad is probably ground: check with a meter) |
| **G1** (header pin 7) | **SWS, chip pin 1** |

- Pin 1 is the corner next to the dot on the chip. The board has no SWS pad, so
  solder a thin wire to the pin or to a via that leads to it.
- A 330 Ω to 1 kΩ resistor in series with SWS is safer, in case the watch's
  firmware drives that pin, but it isn't required: the StickS3 drives G1 at its
  weakest strength. Without one, don't leave the wire on while the watch runs
  normally.
- Leave the watch on its own battery. Don't connect the StickS3's 3V3 or 5V.
- Before wiring, check with a meter that G1 sits at 3.3 V or less with the
  StickS3 on.
- Optional: G10 (the Grove port's white wire) to RESETB, chip pin 26, lets the
  StickS3 reset the watch. Without it, the StickS3 keeps trying until it
  catches the watch awake. Pressing the watch's button helps.

## Everything in one go

On a Windows PC with Python 3, wire the StickS3 to the watch, plug it in, and
run this in PowerShell:

```powershell
irm https://raw.githubusercontent.com/pegacha/kw18-retrowatch/main/tools/swsdump/dump.ps1 | iex
```

It downloads the StickS3 image and `swsdump.py` into `%USERPROFILE%\kw18-dump`,
installs pyserial and esptool, flashes the StickS3, dumps the watch twice and
checks that both dumps match. If flashing fails, hold the StickS3's side
button for 2 s (green LED blinks) and run it again. The sections below do the
same steps by hand.

## Flashing the StickS3

The ready-built image is `swsdump_sticks3.merged.bin`. Flashing it from a
browser needs nothing installed:

1. In Chrome or Edge, open Espressif's web flasher:
   <https://espressif.github.io/esptool-js/>
2. Put the StickS3 in download mode: hold its side button for about two seconds,
   until the green LED blinks. Plug it into the PC.
3. Click **Connect** and pick its port.
4. Add `swsdump_sticks3.merged.bin` at address **0x0** and click **Program**.
5. Press the side button once to restart it.

To build it yourself, use the Arduino IDE (M5Stack board package, board
**M5StickS3**) or arduino-cli with Espressif's core. It needs the M5Unified
library, version 0.3.1 or newer (for the screen):

```powershell
arduino-cli compile --fqbn "esp32:esp32:esp32s3:CDCOnBoot=cdc,USBMode=hwcdc" swsdump_sticks3
```

## Dumping

The PC side is the one file `swsdump.py`, with Python 3 and pyserial. Find the
StickS3's port in Device Manager, under Ports (COM & LPT).

```powershell
pip install pyserial
python swsdump.py COM5 kw18-flash-1.bin
python swsdump.py COM5 kw18-flash-2.bin
```

The StickS3's screen shows what it's doing: Ready, Connecting (with the
number of tries and whether the SWS line reads high or low), Connected,
Dumping, Done, or No reply in red.

It connects, prints the chip ID (5316) and the flash's JEDEC ID, then reads
the flash in 256-byte chunks. A clean chunk is read twice. If any read
differs, the chunk is read until the same data has come back three times. A
full dump takes a few minutes. At the end the watch restarts, unless you pass
`--keep-halted`.

If it sits at "Connecting", press the watch's button a few times: SWS only
answers while the watch is awake.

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

- `ERR no reply from the chip`: check ground and the SWS wire first. While
  connecting, the screen and the PC show whether the SWS line is high or low.
  It should be high: low all the time means the wire is on the wrong pin or
  shorted to ground. Then try a longer pulse (`unit 800`, then `connect`).
- "the StickS3 restarted": the screen and the error give the reason (a crash
  or a watchdog). Send it to whoever maintains this tool.
- It connects, but chunks keep disagreeing: try `speed 16` (slower replies)
  or a different `unit`.

## Credits

The SWS protocol was worked out by pvvx ([TlsrTools](https://github.com/pvvx/TlsrTools),
[TLSRPGM](https://github.com/pvvx/TLSRPGM)). rbaron dumped a TLSR8232 fitness band
with it ([m6-reveng](https://github.com/rbaron/m6-reveng)). David Given's
[telinkdebugger](https://github.com/davidgiven/telinkdebugger) gave the pulse timing.
The [FitPro LT715 project](https://github.com/e-labInnovations/FitPro-LT715-TLSR8232)
gave the flash read sequence for this chip.
