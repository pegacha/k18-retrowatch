"""Read a TLSR8232's whole flash through an M5StickS3 running swsdump_sticks3.

Usage:
    python swsdump.py COM5 kw18-flash.bin

Every chunk is read until the same data comes back twice (three times if
any read differed), so a glitch on the wire can't slip into the file
unnoticed. Run the dump twice and compare the
SHA-256 it prints: the two must match before the backup counts.
"""

import argparse
import hashlib
import sys
import time

FLASH_SIZE = 0x80000  # TLSR8232F512: 512 KB
CHUNK_SIZE = 256
MAX_READS_PER_CHUNK = 10
FIRMWARE_VERSION = "swsdump-sticks3 1"

COMMAND_TIMEOUT_S = 5
CONNECT_TIMEOUT_S = 90


class ProgrammerError(Exception):
    pass


class Programmer:
    """Talks to the StickS3 firmware: one command per line, replies end with OK or ERR."""

    def __init__(self, port):
        self.port = port

    def command(self, text, timeout=COMMAND_TIMEOUT_S):
        self.port.timeout = timeout
        self.port.reset_input_buffer()
        self.port.write((text + "\n").encode("ascii"))
        while True:
            raw = self.port.readline()
            if not raw:
                raise ProgrammerError(f"no answer to '{text}'")
            line = raw.decode("ascii", errors="replace").strip()
            if line.startswith("#"):
                print(f"  {line[1:].strip()}")
            elif line == "OK" or line.startswith("OK "):
                return line[3:]
            elif line.startswith("ERR"):
                raise ProgrammerError(f"'{text}' failed: {line[4:]}")

    def check_version(self):
        version = self.command("version")
        if version != FIRMWARE_VERSION:
            raise ProgrammerError(f"StickS3 runs '{version}', expected '{FIRMWARE_VERSION}'")

    def connect(self):
        reply = self.command("connect", timeout=CONNECT_TIMEOUT_S)
        return int(reply.split()[-1], 16)

    def flash_id(self):
        return bytes.fromhex(self.command("flashid"))

    def read(self, address, length):
        reply = self.command(f"read {address:x} {length}")
        reply_address, data = reply.split()
        data = bytes.fromhex(data)
        if int(reply_address, 16) != address or len(data) != length:
            raise ProgrammerError(f"bad reply to read at {address:06X}")
        return data

    def reset_watch(self):
        self.command("reset")


def read_chunk(programmer, address, length):
    """Reads until the data agrees: twice if every read matched, three times otherwise."""
    votes = {}
    for _ in range(MAX_READS_PER_CHUNK):
        try:
            data = programmer.read(address, length)
        except ProgrammerError:
            continue
        votes[data] = votes.get(data, 0) + 1
        needed = 2 if len(votes) == 1 else 3
        if votes[data] >= needed:
            return data
    raise ProgrammerError(f"reads at {address:06X} kept disagreeing after {MAX_READS_PER_CHUNK} tries")


def flash_size_from_jedec(jedec):
    """The third JEDEC byte is log2 of the size, for most SPI flash chips."""
    capacity = jedec[2]
    return 1 << capacity if 0x10 <= capacity <= 0x1A else None


def format_duration(seconds):
    minutes, seconds = divmod(int(seconds), 60)
    return f"{minutes}m{seconds:02d}s"


def dump(programmer, start, length):
    data = bytearray()
    began = time.monotonic()
    for address in range(start, start + length, CHUNK_SIZE):
        size = min(CHUNK_SIZE, start + length - address)
        data += read_chunk(programmer, address, size)

        done = len(data) / length
        elapsed = time.monotonic() - began
        remaining = elapsed / done - elapsed
        print(f"\r  {address + size:06X} / {start + length:06X}  {done:4.0%}  "
              f"{format_duration(remaining)} left ", end="", flush=True)
    print()
    return bytes(data)


def parse_args():
    parser = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    parser.add_argument("port", help="the StickS3's serial port, e.g. COM5 or /dev/ttyACM0")
    parser.add_argument("output", help="file to save the flash to")
    parser.add_argument("--start", type=lambda text: int(text, 0), default=0)
    parser.add_argument("--length", type=lambda text: int(text, 0), default=FLASH_SIZE)
    parser.add_argument("--keep-halted", action="store_true",
                        help="leave the watch's CPU halted instead of restarting it")
    return parser.parse_args()


def main():
    args = parse_args()

    import serial  # pyserial; imported here so the rest can be used without it

    with serial.Serial(args.port, 115200) as port:
        programmer = Programmer(port)
        try:
            programmer.check_version()
            print("Connecting. Press the watch's button a few times if this takes long...")
            chip_id = programmer.connect()
            print(f"Chip ID {chip_id:04X}")

            jedec = programmer.flash_id()
            size = flash_size_from_jedec(jedec)
            size_text = f"{size // 1024} KB" if size else "unknown size"
            print(f"Flash JEDEC ID {jedec.hex().upper()} ({size_text})")
            if size and args.start + args.length > size:
                print(f"Warning: reading past the end of a {size // 1024} KB flash")

            data = dump(programmer, args.start, args.length)
            if not args.keep_halted:
                programmer.reset_watch()
        except ProgrammerError as error:
            sys.exit(f"Error: {error}")

    with open(args.output, "wb") as file:
        file.write(data)
    print(f"Saved {len(data)} bytes to {args.output}")
    print(f"SHA-256 {hashlib.sha256(data).hexdigest()}")
    print("Dump a second time and check both SHA-256 values match.")


if __name__ == "__main__":
    main()
