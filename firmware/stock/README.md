# KW18 stock firmware

`kw18-stock-2806.bin` is the KW18's own firmware, version 2806 (`0x0AF6`), as read from a watch's
flash on 2026-12-16 with our BLE dumper (`firmware/dumper`). The flash was read twice and both
reads matched.

It's a full 512 KB flash image with the watch's private areas blanked to `FF`, so every address in
it is the address on the chip. Kept:

| Flash range | Contents |
|---|---|
| `0x00000`–`0x1BFFF` | the firmware. The image is the first 113,124 bytes (`KNLT` boot flag set, size field at `0x18`); the rest of the range is zeros |
| `0x3C000`–`0x67FFF` | what looks like graphics: fonts and watch faces |

Blanked:

| Flash range | Why |
|---|---|
| `0x1E000`–`0x1EFFF` | stored notification texts |
| `0x20000`–`0x2CFFF` | our dumper, which held the watch's address |
| `0x6E000`–`0x74FFF` | not identified yet |
| `0x76000`–`0x76FFF` | the watch's own Bluetooth address and calibration |
| `0x78000`–`0x7AFFF` | records with timestamps, most likely activity and sleep history |

The firmware itself carries the address prefix `A5:48:E3` that every KW18 shares; the last three
bytes of each watch's address live in the blanked sector at `0x76000`.

SHA-256:
- this file: `8b35344b7449b30bb00427f3b87c6e19af3bdc8fa8082deb104922527e977dbf`
- the firmware image alone (first 113,124 bytes): `33e2cd1dcdbfb288d4b94703fcde841d20450f94d30f2049845612bfcf93639e`

## The update image

`kw18-stock-2806-update.bin` is the same firmware packed for the watch's Bluetooth update path, the
way `firmware/common/pack.py` packs our own images: what the app sends to put the stock firmware
back if one of our images is ever stuck with the stock image broken (the dumper README's "Updates
while stuck"). Made with:

```
head -c 113124 kw18-stock-2806.bin > stock-image.bin
python ../common/pack.py stock-image.bin kw18-stock-2806-update.bin
```

It differs from the image above only where the update code needs it: bytes 6-7 (`5D 02`, the CRC
check on), the size field at `0x18` (113,140), and a 16-byte tail of 12 `FF` padding bytes and the
CRC-32. 7,072 packets. The app's checks accept it, and its packets, run through the model of the
watch's update code, leave the image in flash byte for byte (`StockUpdateImageTest` in the app's
protocol tests, and `common/test/test_pack.py`'s model).

SHA-256: `96a9a5c8d9076f55b0681427260a16bba723262fe9a75991fac1b95b776d11f1`

It has never been sent to a watch: the update path only opens when one of our images finds the
stock image broken, which hasn't happened. It is not a full flash image either: without a working
firmware on the watch it can't get there (see the wiki's Recovery section on the Dumper Firmware
page).

Chip: Telink TLSR8232F512ET32. Flash ID `0x134051`, chip ID `0x5316`. More in the wiki's Hardware
and Dumper Firmware pages.

The firmware is the watch maker's work, published here so the watch can still be restored and
studied now that its vendor's servers are gone.
