"""Checks a dumper build before it can go anywhere near a watch.

Run by `make check`, which feeds it the disassembly (objdump -dr, with the
relocations kept by --emit-relocs), the symbol table (nm -S -n) and the
binary. Fails loudly when:

- any function other than the expected ones refers to a flash write or erase
  primitive, directly or through the SDK routines that wrap them;
- the backup area isn't two whole sectors inside the image;
- the image header, signature or identity block isn't where the firmware and
  pack.py expect it.

Usage: python3 check_image.py dumper.dis dumper.sym dumper.bin
"""

import re
import struct
import sys

SECTOR = 0x1000

# Who may refer to each flash-writing function. Anything else is an error.
# The SDK's update and pairing code is linked in, but only reachable through
# the gates listed further down.
ALLOWED_REFERRERS = {
    # Primitives (SDK flash driver).
    "flash_erase_sector": {"erase_sector", "smp_erase_flash_sector", "otaWrite",
                           "bls_ota_procTimeout"},
    "flash_page_program": {"program_and_verify"},
    "flash_write_page": {"smp_write_flash_page", "ota_set_flag", "otaWrite"},
    "flash_mspi_write_ram": {"flash_page_program", "flash_erase_sector"},
    "flash_write_status": set(),
    # Our checked wrappers (restore.c).
    "erase_sector": {"save_backup", "rewrite_stock_sector"},
    "program_and_verify": {"save_backup", "rewrite_stock_sector", "clear_own_flag"},
    # Gates into SDK code that writes.
    "otaWrite": {"on_ota_write"},
    "ota_set_flag": {"otaWrite"},
    "smp_erase_flash_sector": {"blc_smp_param_Cleanflash", "blc_smp_param_initFlashAddr"},
    "smp_write_flash_page": {"blc_smp_param_Cleanflash", "blc_smp_param_initFlashAddr",
                             "blc_smp_param_deleteByIndex", "blc_smp_param_add"},
    "blc_smp_param_initFlashAddr": {"blc_smp_paramInit"},
    # Only reached when pairing is enabled; the dumper passes 0 (disabled),
    # which returns before this call.
    "blc_smp_paramInit": {"bls_smp_enableParing"},
    "blc_smp_param_Cleanflash": {"blc_smp_param_initFlashAddr", "bls_smp_enableParing"},
}

FUNCTION_LINE = re.compile(r"^([0-9a-f]+) <([^>]+)>:$")
RELOCATION_LINE = re.compile(r"^\s+[0-9a-f]+: R_TC32_\w+\s+(\S+)$")


def referrers(disassembly_path):
    """Maps each referenced symbol to the set of functions referring to it."""
    found = {}
    current = None
    with open(disassembly_path, encoding="utf-8", errors="replace") as lines:
        for line in lines:
            line = line.rstrip("\n")
            match = FUNCTION_LINE.match(line)
            if match:
                current = match.group(2)
                continue
            match = RELOCATION_LINE.match(line)
            if match and current:
                target = match.group(1).split("+")[0]
                found.setdefault(target, set()).add(current)
    return found


def symbols(symbol_path):
    """Maps symbol names to (address, size); size is None when nm gives none."""
    table = {}
    with open(symbol_path, encoding="utf-8") as lines:
        for line in lines:
            parts = line.split()
            if len(parts) == 4:
                table[parts[3]] = (int(parts[0], 16), int(parts[1], 16))
            elif len(parts) == 3:
                table[parts[2]] = (int(parts[0], 16), None)
    return table


def check_writers(found, problems):
    for target, allowed in ALLOWED_REFERRERS.items():
        unexpected = found.get(target, set()) - allowed
        if unexpected:
            problems.append(f"{target} is referred to by unexpected code: {sorted(unexpected)}")
    for target in ("erase_sector", "program_and_verify"):
        if target not in found:
            problems.append(f"{target} not found: was it inlined? Update this check")


def check_layout(table, image, problems):
    backup_address, backup_size = table.get("backup_area", (None, None))
    if backup_address is None:
        problems.append("no backup_area symbol")
    elif backup_address % SECTOR or backup_size != 2 * SECTOR \
            or backup_address + backup_size > len(image):
        problems.append(f"backup area at {backup_address:#x}, size {backup_size}: "
                        "must be two whole sectors inside the image")
    elif image[backup_address:backup_address + backup_size] != b"\xff" * backup_size:
        problems.append("backup area isn't blank (0xFF) in the image")

    if image[8:12] != b"KNLT":
        problems.append("no KNLT marker at offset 8")
    size_field = struct.unpack_from("<I", image, 0x18)[0]
    if size_field != len(image):
        problems.append(f"size field {size_field:#x} doesn't match the binary ({len(image):#x})")

    signature_address = table.get("kSignature", (None, None))[0]
    if signature_address is None:
        problems.append("no kSignature symbol")
    else:
        signature = image[signature_address:signature_address + 16]
        if not signature.startswith(b"KW18-dumper-") or image.count(signature) != 1:
            problems.append("the signature must appear exactly once")

    if image.count(b"KW18IDNT") != 1:
        problems.append("the identity block must appear exactly once")


def main():
    if len(sys.argv) != 4:
        sys.exit(__doc__)
    disassembly_path, symbol_path, binary_path = sys.argv[1:]
    with open(binary_path, "rb") as binary:
        image = binary.read()

    problems = []
    check_writers(referrers(disassembly_path), problems)
    check_layout(symbols(symbol_path), image, problems)

    if problems:
        for problem in problems:
            print(f"FAIL: {problem}")
        sys.exit(1)
    print(f"OK: {binary_path} ({len(image)} bytes) passed every check")


if __name__ == "__main__":
    main()
