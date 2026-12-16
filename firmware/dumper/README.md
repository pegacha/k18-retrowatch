# KW18 dumper firmware

A small firmware for the KW18's TLSR8232, sent through the watch's own stock
update path (Telink OTA, no authentication). It exists to back up the stock
firmware over Bluetooth when the SWS debug pin can't be used.

1. It **puts the stock firmware back in charge of booting** before it does
   anything else.
2. Then it offers the **whole 512 KB flash** over Bluetooth, plus
   **probes** for working out the board (pins, buttons, I²C devices, IDs).
3. If anything stops step 1, it **stays reachable and accepts a new image**
   through the same Telink update service.

**Status: built and tested off the watch only.** Three early tries on the
KW18 were refused at the first packet because the packed header had byte 7 = 0
instead of 2 (fixed; the watch kept its firmware each time). It has never run on real
hardware. There's no spare TLSR8232 device to rehearse on, so the first run
will be on the KW18 itself; everything that runs before the restore is
finished has been kept to the SDK's own start-up and checked as far as it can
be without hardware.

## Why it's safe

### How the chip boots

These facts come from the 8232 SDK, disassembled (`liblt_5316.a`):

- Every image has `KNLT` at offset 8. The `K` (`0x4B`) is the **boot flag**.
- The boot ROM starts bank 0 if its flag is `0x4B`, else the second bank
  (`0x20000` by default).
- An update writes the new image to the bank that isn't running. It keeps
  the new image's flag byte blank (`0xFF`) until every packet has been
  written and read back, and the size (and optional CRC-32) checks out.
  Then `ota_set_flag()` writes `0x4B` to the new image and **zeroes the
  four `KNLT` bytes of the old one**.
- Any failed check reboots without touching a flag, so the stock firmware
  stays. That includes a broken packet, a wrong size or a CRC mismatch.

So once the dumper is installed, the stock image no longer boots. Marking the
dumper invalid on its own would leave nothing bootable.

### What the dumper does first (`common/restore.c`)

| Step | What | If the power fails here |
|---|---|---|
| 1 | Find its own bank, two ways: the boot register `0x63E` says bank 0 or not, and its signature, read through SPI, must be there (exactly one match) | Nothing written yet |
| 2 | Find the stock image: the bank whose `KNLT` the update zeroed, with a sane size | Nothing written yet |
| 3 | Copy the stock image's first 4 KB sector into a blank area inside the dumper's own image, read it back, then write a header with its CRC | The dumper boots again and starts the copy over |
| 4 | Erase the stock first sector, write the copy back **with the flag byte blank**, read all 4 KB back | The dumper boots again, finds the saved copy, carries on |
| 5 | Write the flag byte: the single write that makes the stock image bootable | Either the flag stuck (stock boots, complete) or it didn't (the dumper boots and redoes it) |
| 6 | Zero the dumper's own flag | Stock boots either way: the ROM checks bank 0 first |

After that, every reboot starts the stock firmware. This includes a
watchdog reset, a crash, a flat battery or the 10-minute idle timeout. The
dumper only runs once more if you send it again.

Every write is read back and retried up to three times. Erases are limited
to exactly three sectors: the backup copy and header sectors and the stock
first sector. (The backup area has a third sector, which only RetroWatch
uses: see `firmware/retrowatch/README.md`.)
The flash is never touched if its write-protect bits are set.

If a check fails, the dumper stops before writing anything it can't undo,
and keeps running so the phone can find out why:

- the banks don't agree;
- the stock header isn't what the update leaves behind;
- the flash is protected;
- a write won't stick.

### Tests

The restore, the update gate, the maintenance commands, the identity block,
`pack.py`, `check_image.py` and their tests live in `firmware/common`, shared
with our other images.

- **`make test`** runs the real `restore.c` on the PC against simulated NOR
  flash (a write only clears bits, an erase sets a 4 KB sector to `0xFF`)
  and a model of the boot ROM.
  - It cuts the power at **every flash operation, and at every pair of
    them**, and reboots through the ROM each time.
  - After every operation it checks that something boots, and that the ROM
    never picks an incomplete stock image.
  - At the end it checks that the stock image is back byte for byte and
    that nothing else changed.
  - Fault cases: write-protected flash, a sector that won't erase, a write
    that won't stick, an unexpected header, a duplicated signature. In each
    case the dumper must stop cleanly and still boot.
  - The test catches deliberately broken variants. Writing the flag with
    the sector is caught, and so is retiring the dumper first.
  - A second test runs RetroWatch's own update path the same way (keep, go
    back, updates in both directions); see `firmware/retrowatch/README.md`.
- **`make check`** checks the built image without running it.
  - It lists every function that refers to a flash write or erase, through
    the relocations kept in the ELF, and fails on anything unexpected.
  - The SDK's pairing storage is linked in, but `bls_smp_enableParing(0)`
    returns before reaching it.
  - The SDK's update code is reachable only through `on_ota_write()`.
  - It also checks the image layout: the backup area is three whole blank
    sectors inside the image, the RAM code covers the first sector, and the
    header, signature and identity block are where expected.
  - It checks that the flash driver's inner routines, and everything they
    call, run from RAM. While the chip erases or writes, it can't fetch code
    from flash, so a call out of RAM would crash in the middle of an erase.
- **`common/test/test_pack.py`** feeds `pack.py`'s output, packetised the way the
  vendor app does it, to a model of the stock update code.
  - The good image must be accepted.
  - Any single flipped bit must be refused.

### Risks that remain

- **The dumper must start at all.** If it crashes before step 6 every time,
  the watch is stuck in it: the stock image is invalid and the SWS pin is
  unusable. That's why the restore runs first, before the radio, with
  nothing but the flash driver. It's also why the build uses the SDK and
  config that the LT715 project runs on real TLSR8232 hardware.
- **Power must stay up during step 4's erase.** The test assumes an
  interrupted erase leaves each byte either old or `0xFF`. A cell caught
  halfway could in theory read back as `0x4B`. Keep the watch on its
  charger with a healthy battery; the app should refuse otherwise.
- **The KW18's stock update code might differ from this SDK's.** The
  dumper accepts both zeroing styles (`00000000` and `00 'NLT'`) and refuses
  anything else without writing.

## Bluetooth

The dumper advertises as `KW18` with the watch's own command service. It
uses the same Bluetooth address as the watch, so phones may have cached the
stock service list: refresh it before discovery. A service-changed
characteristic is there for phones that honour it.

| Service | Characteristic | Use |
|---|---|---|
| `0x56FF` | `0x33F3` write | commands |
| `0x56FF` | `0x33F4` notify | replies, 20 bytes each |
| Telink OTA `…1912` | `…2b12` write | updates, **only while stuck** (below) |

Replies use the watch's own rule: `opcode | 0x80` means the command failed.
Addresses are 3 bytes and numbers little-endian.

| Op | Command | Reply |
|---|---|---|
| `01` | time sync (vendor app) | echoed back |
| `0C` | device info | the identity block's reply, or "KW18, version 1" |
| `60` | status | `60 state error resumed banks_known own(3) stock(3) stock_size(3) backup_crc(4) flags protocol` |
| `61 addr(3) blocks(2)` | read flash, up to 256 × 16 bytes | a stream of `61 addr(3) data(16)` |
| `62 addr(3) len(3)` | CRC-32 (zlib) of up to 4 KB | `62 addr(3) len(3) crc(4)` |
| `63` | reboot | `63`, then a reboot 0.3 s later |
| `64` | pin snapshot | `64` + per port A, B, C: input, input enable, output enable (1 = off), output latch, GPIO function |
| `65 on` | watch pins for changes | `65 on`; then `6A A B C time_ms(4)` on every change |
| `66 sda scl` | I²C scan, open drain | `66 count addresses…` |
| `67 sda scl addr reg len` | I²C register read, up to 16 bytes | `67 addr reg len data…` |
| `68 start count` | analog register read, up to 17 | `68 start count values…` |
| `69` | flash and chip IDs | `69 flash_mid(3) chip_id(2) flash_uid(14)` |

States: 2 = restored, 3 = stuck, 4 = kept (RetroWatch only); see
`common/restore.h` for the error codes. Flags: bit 0 = takes updates now,
bit 1 = can go back (on trial a restart does), bit 2 = answers keep, go back
and update (RetroWatch). Protocol version 2; version 1 sent 0 or 1 in the
flags byte, which reads the same.

Pin ids run 0–23: PA0–PA7, PB0–PB7, PC0–PC7. The probes never drive a pin
high. I²C lines are pulled low or released with the 10 kΩ pull-ups on. PC7
(SWS) is refused, so the dumper never takes the debug pin. While the dumper
runs, the stock firmware isn't holding that pin either, so the SWS route may
work then.

### Updates while stuck

The Telink update service only takes data when the restore failed and the
stock image can't boot. Then an update goes into the stock bank, with room
only up to the dumper. On success, the SDK marks it valid and retires the
dumper.

So the way out is always another image: a fixed dumper, the original
firmware rebuilt from the dump, or our own firmware. Once the restore has
succeeded, the service ignores writes, because an update would overwrite the
stock firmware just restored.

The SDK gives a whole update 30 s from its start packet. The dumper raises
that to 200 s, so a stock-sized image has time to arrive.

### The app side

RetroWatch has a **Settings → Watch firmware** screen for all of this. It
sends a packed image once every check passes, and fills in the identity
block on the way. While the dumper runs, it reads the flash with a CRC check
on every 4 KB and runs the probes. It only sends dumper commands while the
watch reports version < 100, because the stock firmware has never been tried
with them.

### Identity

`pack.py` can fill in the identity block: the watch's own address and its
stock `0C` reply with the version lowered (default 1). Then the AdorHealth
app would see an older KW18 and, if its server ever came back, offer its
update. Without it, the dumper uses the address the stock firmware keeps at
`0x76000`, if there is one. **Never commit an image with a real address
filled in.**

## Building

You need Telink's TC32 toolchain (`tc32_gcc_v2.0`, x86-64 Linux only, so use
WSL on Windows) and the 8232 BLE SDK. The
[FitPro LT715 project](https://github.com/e-labInnovations/FitPro-LT715-TLSR8232)
carries a copy of the SDK in `sdk/tlsr8232`, and its Dockerfile names the
toolchain download and its SHA-256. Neither the SDK nor the toolchain is in
this repo.

```sh
make TC32_HOME=/path/to/tc32 SDK=/path/to/sdk/tlsr8232          # _build/dumper.bin
make check TC32_HOME=/path/to/tc32 SDK=/path/to/sdk/tlsr8232    # static checks
make test                                                       # power-cut simulation
python ../common/test/test_pack.py _build/dumper.bin
python ../common/pack.py _build/dumper.bin dumper_ota.bin       # ready to send
```

The output is git-ignored. Raw flash dumps hold the watch's address and its
owner's data and never go in this repo; the cleaned stock firmware is in
`firmware/stock`.
