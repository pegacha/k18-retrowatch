"""K18 watch BLE protocol: UUIDs, opcodes, packet builders and reply decoding.

This module has no Bluetooth code in it. It only turns intentions into bytes and bytes
back into readable data, so the same logic can be ported to the Android app.
The protocol comes from the decompiled AdorHealth app; see docs/PROTOCOL.md.
"""
from dataclasses import dataclass
from datetime import datetime, timezone
from enum import IntEnum

PACKET_SIZE = 20
CHUNK_PAYLOAD_SIZE = 16
MAX_NOTIFICATION_BYTES = 255

SERVICE_UUID = "000056ff-0000-1000-8000-00805f9b34fb"
WRITE_CHAR_UUID = "000033f3-0000-1000-8000-00805f9b34fb"
NOTIFY_CHAR_UUID = "000033f4-0000-1000-8000-00805f9b34fb"
TELINK_OTA_SERVICE_UUID = "00010203-0405-0607-0809-0a0b0c0d1912"

# Standard Battery Service level characteristic. The vendor battery opcode (0x0B)
# gets no reply on firmware 0x0AF6, but this characteristic works.
BATTERY_LEVEL_CHAR_UUID = "00002a19-0000-1000-8000-00805f9b34fb"

ADVERTISED_NAME = "KW18"


class Opcode(IntEnum):
    TIME_SYNC = 0x01
    USER_INFO = 0x02
    CURRENT_ACTIVITY = 0x03
    FIND_BAND = 0x04
    BUTTON_EVENT = 0x06
    DEVICE_INFO = 0x0C
    REBOOT_OR_CLEAR = 0x0E
    NOTIFICATION = 0x12
    MEASUREMENT = 0x14
    HOUR_FORMAT = 0x15
    MUSIC_CONTROL = 0x33
    DEVICE_NAME = 0x2C


class NotificationType(IntEnum):
    CALL = 1
    SMS = 2
    WECHAT = 3
    QQ = 4
    FACEBOOK = 5
    TWITTER = 6
    WHATSAPP = 8
    INSTAGRAM = 12
    YOUTUBE = 16


@dataclass
class DeviceInfo:
    firmware_version: int
    mac_address: str
    band_type: int
    ble_type: int
    screen_size: int
    supports_custom_dial: bool


@dataclass
class ActivitySummary:
    """Today's totals, from the reply to CURRENT_ACTIVITY. Units are as the app labels them."""
    watch_time: datetime
    steps: int
    distance: int
    calories: int
    total_sleep_minutes: int
    light_sleep_minutes: int
    deep_sleep_minutes: int


# ---------------------------------------------------------------------------
# Packet builders (phone -> watch)
# ---------------------------------------------------------------------------

def build_packet(opcode: int, *payload: int) -> bytes:
    """Return a zero-padded 20-byte packet: opcode followed by payload bytes."""
    packet = bytearray(PACKET_SIZE)
    packet[0] = opcode
    for index, value in enumerate(payload, start=1):
        packet[index] = value & 0xFF
    return bytes(packet)


def split_long_command(command: bytes) -> list[bytes]:
    """Split a command longer than 20 bytes into packets, like the app's CommPacketParser.

    Each packet repeats bytes 0 and 1 of the command. Byte 2 is a sequence number
    (the packet index for DEVICE_NAME, otherwise command[2] + index). Then come up to
    16 payload bytes, and the last byte is always 0.
    """
    if len(command) <= PACKET_SIZE:
        return [command]

    header_opcode = command[0]
    header_id = command[1]
    first_sequence = command[2]
    payload = command[3:]

    packets = []
    chunk_count = (len(payload) + CHUNK_PAYLOAD_SIZE - 1) // CHUNK_PAYLOAD_SIZE
    for index in range(chunk_count):
        chunk = payload[index * CHUNK_PAYLOAD_SIZE:(index + 1) * CHUNK_PAYLOAD_SIZE]

        packet = bytearray(PACKET_SIZE)
        packet[0] = header_opcode
        packet[1] = header_id
        if header_opcode == Opcode.DEVICE_NAME:
            packet[2] = index
        else:
            packet[2] = (first_sequence + index) & 0xFF
        packet[3:3 + len(chunk)] = chunk
        packets.append(bytes(packet))
    return packets


def build_time_sync(now: datetime | None = None) -> bytes:
    """Set the watch clock. The watch expects LOCAL time as seconds since 1970, little-endian."""
    if now is None:
        now = datetime.now().astimezone()
    utc_offset_seconds = int(now.utcoffset().total_seconds())
    local_seconds = int(now.timestamp()) + utc_offset_seconds

    time_bytes = local_seconds.to_bytes(4, "little")
    checksum = sum(time_bytes) & 0xFF
    return build_packet(Opcode.TIME_SYNC, *time_bytes, checksum)


def build_find_band(enabled: bool = True) -> bytes:
    return build_packet(Opcode.FIND_BAND, 1 if enabled else 0)


def build_device_info_request() -> bytes:
    return build_packet(Opcode.DEVICE_INFO)


def build_current_activity_request() -> bytes:
    return build_packet(Opcode.CURRENT_ACTIVITY)


def build_hour_format(use_24_hour: bool) -> bytes:
    # Value meaning (1 = 24 h) is a guess from the app's settings screen; confirm on the watch.
    return build_packet(Opcode.HOUR_FORMAT, 1 if use_24_hour else 0)


def build_notification(kind: NotificationType, text: str) -> list[bytes]:
    """Build the packets for a phone notification (header packet, then content packets)."""
    content = text.encode("utf-8")[:MAX_NOTIFICATION_BYTES]
    chunk_count = max(1, (len(content) + CHUNK_PAYLOAD_SIZE - 1) // CHUNK_PAYLOAD_SIZE)
    message_id = chunk_count + 3  # the app derives the id from the chunk count

    header = build_packet(Opcode.NOTIFICATION, message_id, 1, 0, kind)

    content_command = bytes([Opcode.NOTIFICATION, message_id, 4]) + content
    if len(content_command) < PACKET_SIZE:
        content_command = content_command.ljust(PACKET_SIZE, b"\x00")
    elif len(content_command) == PACKET_SIZE:
        # The app pads to 21 bytes here so the content always goes through the splitter.
        content_command = content_command + b"\x00"

    return [header] + split_long_command(content_command)


# ---------------------------------------------------------------------------
# Reply decoding (watch -> phone)
# ---------------------------------------------------------------------------

def parse_device_info(packet: bytes) -> DeviceInfo:
    return DeviceInfo(
        firmware_version=packet[1] | (packet[2] << 8),
        mac_address=packet[3:9].hex(":").upper(),
        band_type=packet[10] | (packet[9] << 8),
        ble_type=packet[11],
        screen_size=packet[12],
        supports_custom_dial=packet[16] == 1,
    )


def read_little_endian(data: bytes) -> int:
    return int.from_bytes(data, "little")


def read_watch_time(data: bytes) -> datetime:
    """The watch counts LOCAL time in seconds since 1970; show it without a timezone shift."""
    return datetime.fromtimestamp(read_little_endian(data), tz=timezone.utc)


def parse_activity_summary(packet: bytes) -> ActivitySummary:
    return ActivitySummary(
        watch_time=read_watch_time(packet[1:5]),
        steps=read_little_endian(packet[5:8]),
        distance=read_little_endian(packet[8:11]),
        calories=read_little_endian(packet[11:14]),
        total_sleep_minutes=read_little_endian(packet[14:16]),
        light_sleep_minutes=read_little_endian(packet[16:18]),
        deep_sleep_minutes=read_little_endian(packet[18:20]),
    )


def describe_reply(packet: bytes) -> str:
    """Return a human-readable description of a packet received from the watch."""
    opcode = packet[0]

    if opcode == Opcode.TIME_SYNC:
        watch_time = read_watch_time(packet[1:5])
        return f"Time echo: {watch_time:%Y-%m-%d %H:%M:%S} (watch local time)"

    if opcode == Opcode.CURRENT_ACTIVITY:
        activity = parse_activity_summary(packet)
        return (
            f"Activity at {activity.watch_time:%Y-%m-%d %H:%M:%S}: {activity.steps} steps, "
            f"distance {activity.distance}, {activity.calories} kcal, "
            f"sleep {activity.total_sleep_minutes} min "
            f"(light {activity.light_sleep_minutes}, deep {activity.deep_sleep_minutes})"
        )

    if opcode == Opcode.DEVICE_INFO:
        info = parse_device_info(packet)
        return (
            f"Device info: firmware {info.firmware_version} (0x{info.firmware_version:04X}), "
            f"MAC {info.mac_address}, band type {info.band_type}, BLE type {info.ble_type}, "
            f"screen size {info.screen_size}, custom dial {info.supports_custom_dial}"
        )

    if opcode == Opcode.BUTTON_EVENT:
        return describe_button_event(packet)

    if opcode == Opcode.MUSIC_CONTROL:
        return f"Music control key {packet[1]}"

    if opcode == Opcode.MEASUREMENT:
        return f"Measurement: {packet[1:].hex(' ')}"

    return f"Unhandled opcode 0x{opcode:02X}"


def describe_button_event(packet: bytes) -> str:
    action = packet[1]
    if action == 1:
        started = len(packet) > 2 and packet[2] == 1
        return "Find phone: start" if started else "Find phone: stop"
    if action == 2:
        return "Camera shutter pressed"
    if action == 4:
        return "Open camera requested"
    return f"Button event {action}"
