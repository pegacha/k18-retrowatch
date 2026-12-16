# RetroWatch firmware

Our own firmware for the KW18 (TLSR8232, 512 KB flash). It runs the watch
and keeps the stock command protocol, so the app works with it as it does
with the stock firmware. The app tells the two apart from the version in the
device-info reply. The stock firmware reports 2806. Our images report
something below 100: the dumper 1, RetroWatch `FIRMWARE_VERSION` from
`version.h`. Features only RetroWatch has are offered only while it runs.

What it does so far:

- the display (128×160 panel used as 160×128; pins in `board.h`, mapped from
  the stock firmware);
- the clock, set by the app's time sync;
- notifications from the app, shown as pages;
- the button (PC7) and the touch key (PC2), and the charger input (PB2);
- the stock command channel, and the maintenance commands our images share
  (`firmware/common/maintenance.h`);
- its own update path (below).

## Buttons

| Input | What |
|---|---|
| Button press | next screen: clock, message, info |
| Button held 3 s | next display init table (if the panel stays dark) |
| Button held 10 s | go back to the previous firmware, or restart if there's nothing to go back to |
| Touch | next message page |

## Installing, keeping, going back

The first RetroWatch goes in through the stock firmware's own update, from
the app's firmware screen, which downloads it from `firmware/images`. The stock update writes the new image into the
second bank (`0x20000`), marks it valid and zeroes the stock image's boot
flag. The boot ROM then starts it.

1. **On trial.** At start-up, before anything else, RetroWatch runs the
   restore the dumper uses (`common/restore.c`). It makes the previous
   firmware bootable again and zeroes its own flag. RetroWatch runs, but any
   restart goes back to the previous firmware.
2. **Kept.** From the app, *Keep RetroWatch* (opcode `6B`) makes it the
   firmware that starts after every restart. The previous firmware stays in
   its bank with its first sector saved, so it can come back.
3. **Going back.** *Go back* in the app (opcode `6C`), or the button held
   10 s, puts the saved first sector back and restarts into the previous
   firmware.

Keep it only once it has stayed connected for a while: if a kept image's
Bluetooth breaks, the button is the only way back.

## Updates

A kept RetroWatch takes its own updates, into the other bank. There is no
spare flash for a staging area: the two banks (`0x00000` and `0x20000`, up
to `0x1C000` bytes each) and the stock firmware's graphics and data fill the
rest. So the update replaces the previous firmware.

1. The app sends `6D` (prepare). RetroWatch forgets its saved copy of the
   previous firmware and zeroes that bank's flag. RetroWatch's own flag
   stays valid throughout.
2. It erases the other bank, one sector every 150 ms. An erase holds the
   flash, and with it the Bluetooth interrupts, for tens of milliseconds;
   spacing them out keeps the link well inside its supervision timeout. The
   app repeats `6D` and shows the progress until the reply says the gate is
   open (about 5 s).
3. The app sends the packed image over the Telink update service, exactly
   as for the stock firmware. The SDK writes it with the first page's flag
   byte blank, checks the CRC, then sets the new flag and zeroes the old
   image's marker, and restarts.
4. The new image starts **on trial**, as in step 1 above: a restart goes
   back to the RetroWatch that sent it, until it's kept.

If the transfer stops or fails its check, the SDK erases what it wrote and
restarts. The old RetroWatch is still valid and starts again.

To go back to the stock firmware after it was replaced, send
`firmware/stock/kw18-stock-2806-update.bin` the same way. It lands in the
other bank and starts from there; RetroWatch then stays in its bank, retired.

## Why it's safe

The boot ROM starts bank 0 if byte 8 is `0x4B`, else the second bank. Every
step keeps one rule: **before a write that could leave an image
half-finished, another complete image is the one the ROM would start.**

| Step | Order | A power cut leaves |
|---|---|---|
| Keep | copy own first sector to the backup area's third sector, rewrite the first sector from it with the flag valid, zero the previous image's flag, write the "kept" mark | the previous image starting (its flag is valid until the rewrite is done), or this image unkept: the restore runs again |
| Go back | rewrite the previous image's first sector from the saved copy, flag last; then, from bank 0, zero own flag | this image starting, still kept |
| Update | zero the other bank's flag, erase it, write the image with its flag blank, set its flag, zero this image's marker | this image starting; or, between the last two writes, the new image starting with the old one still valid: the restore treats the old one as the previous image |

More details:

- **Rewriting its own first sector.** The CPU never runs code from there:
  the start-up code copies the vectors and RAM code to RAM, and register
  `0x60C` makes the CPU fetch that range from RAM. `check_image.py` checks
  that the RAM code covers the whole first sector. Interrupts stay off while
  the sector is blank.
- **Two RetroWatch versions.** They carry the same signature, so the
  restore finds its own bank from the boot register first, then checks the
  signature there.
- **Saved copies.** A saved copy of a first sector is only put back into
  the image it came from. Its header records the CRC of that image's second
  sector, which nothing writes, and a copy that no longer matches is
  ignored.
- **Erases.** Erases go only to the sectors each step unlocks, and to the
  other bank once it's released, never past `0x1C000` into it. The stock
  firmware's data at `0x1C000–0x1FFFF` and the graphics from `0x3C000` are
  never touched.

### Tests

`make test` (in `firmware/common` or here) runs `test/test_update_path.c`
next to the dumper's restore test. It runs the real `restore.c` against
simulated flash and the ROM model through a whole history:

- install from stock;
- keep in the second bank;
- go back to stock;
- update into bank 0;
- keep in bank 0;
- go back;
- update into the second bank;
- keep;
- send the stock firmware back.

Each phase has the power cut at every flash operation, then again at every
operation of the next start-up. After every operation the ROM must start a
complete image. The watch must then settle on one the phase allows, and
nothing outside the two banks may change. All images in the test share one
signature and layout, the worst case. A deliberately wrong keep order (zero
the previous image first) fails at once.

`make check` adds the update path's functions to the list of code allowed to
write flash, each with the callers allowed to start it.

### Risks that remain

- **The update path hasn't run on a watch yet.** The first real update is
  the test. Do it on the charger, with the phone next to the watch.
- **A half-finished erase.** As with the dumper, a cell caught halfway
  through an erase could in theory read `0x4B`. The keep's rewrite of its
  own first sector and the go-back rewrite are the two short erases where
  that matters.
- **A kept image that breaks.** If a kept RetroWatch crashes before its
  start-up code, or its Bluetooth and button both fail, nothing gets the
  watch out: there is no working SWS route. That's why an image starts on
  trial and is kept only from the app, which shows the link works.

## Commands

The stock opcodes RetroWatch answers: `01` time sync, `03` activity (zeros
for now), `04` find the watch, `0C` device info, `0F` data days (none), `12`
notification, `15` hour format, `24` day history (empty). Other stock
commands are ignored.

Maintenance (shared with the dumper; layouts in `firmware/dumper/README.md`):
`60` status, `61` read flash, `62` CRC, `63` restart, `69` chip IDs. Then
RetroWatch's own:

| Op | Command | Reply |
|---|---|---|
| `6B` | keep | `6B error` (0 = kept) |
| `6C` | go back | `6C error`, then a restart 0.3 s later |
| `6D` | prepare an update | `6D error gate erased total`: gate 0 closed, 1 open, 2 erasing, 3 failed |

## Building

As for the dumper: the Telink TLSR8232 SDK and the TC32 toolchain, neither
of which is in this repository.

```
make TC32_HOME=… SDK=…      # _build/retrowatch.bin
make check TC32_HOME=… SDK=…
make test
python3 ../common/pack.py _build/retrowatch.bin retrowatch-update.bin
```

The app fills in the identity block (the watch's address and device info)
when it sends the packed image. The published build is in `firmware/images`, where the
app downloads it from; see the README there.
