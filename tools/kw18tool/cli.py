"""Interactive console for testing KW18 watch features from a PC."""
import asyncio
import datetime
import sys

from bleak.exc import BleakError

from . import protocol
from .watch import Watch, find_watch_address

HELP_TEXT = """
Commands:
  info                    read device info (firmware version, band type)
  battery                 read battery level
  time                    set the watch clock to this PC's time
  find [on|off]           make the watch vibrate
  hours [12|24]           set 12/24-hour format (unverified)
  notify <type> <text>    show a notification; types: {types}
  activity                request today's activity data
  weather <city> <temp>   send a sample weather report (unverified)
  faceinfo                ask which watch faces the watch has (unverified)
  raw <hex bytes>         send raw bytes, zero-padded to 20 (e.g. "raw 0C")
  help                    show this help
  quit                    disconnect and exit
""".format(types=", ".join(kind.name.lower() for kind in protocol.NotificationType))


def print_received(packet: bytes) -> None:
    print(f"\n  <- {packet.hex(' ').upper()}")
    print(f"     {protocol.describe_reply(packet)}")
    print("> ", end="", flush=True)


def build_packets_for(command: str, arguments: list[str]) -> bytes | list[bytes] | None:
    """Translate one console command into packets. Returns None if the command is unknown."""
    if command == "info":
        return protocol.build_device_info_request()

    if command == "time":
        return protocol.build_time_sync()

    if command == "find":
        enabled = not arguments or arguments[0] != "off"
        return protocol.build_find_band(enabled)

    if command == "hours":
        use_24_hour = not arguments or arguments[0] != "12"
        return protocol.build_hour_format(use_24_hour)

    if command == "activity":
        return protocol.build_current_activity_request()

    if command == "notify":
        if len(arguments) < 2:
            raise ValueError("usage: notify sms Hello from the PC")
        kind = protocol.NotificationType[arguments[0].upper()]
        return protocol.build_notification(kind, arguments[1])

    if command == "weather":
        if len(arguments) < 2:
            raise ValueError("usage: weather Lisboa 17")
        return build_sample_weather(arguments[0], int(arguments[1]))

    if command == "faceinfo":
        return protocol.build_watch_face_info_request()

    if command == "raw":
        data = bytes.fromhex("".join(arguments))
        return data.ljust(protocol.PACKET_SIZE, b"\x00")

    return None


def build_sample_weather(city: str, temperature_celsius: int) -> list[bytes]:
    """Today partly cloudy, then sunny, rain and snow, so each icon can be seen on the watch."""
    today = datetime.date.today()
    report_today = protocol.DayForecast(
        today.month, today.day, protocol.WeatherCondition.PARTLY_CLOUDY,
        temperature_celsius - 4, temperature_celsius + 3,
    )
    upcoming_conditions = [
        protocol.WeatherCondition.SUNNY,
        protocol.WeatherCondition.RAIN,
        protocol.WeatherCondition.SNOW,
    ]
    upcoming_days = []
    for days_ahead, condition in enumerate(upcoming_conditions, start=1):
        day = today + datetime.timedelta(days=days_ahead)
        upcoming_days.append(protocol.DayForecast(
            day.month, day.day, condition, temperature_celsius - 5 - days_ahead, temperature_celsius,
        ))
    return [
        protocol.build_weather_city(city),
        protocol.build_weather_now(temperature_celsius, protocol.WeatherCondition.PARTLY_CLOUDY, 60, report_today),
        protocol.build_weather_forecast(upcoming_days),
    ]


async def run_console(watch: Watch) -> None:
    loop = asyncio.get_running_loop()
    print(HELP_TEXT)

    while True:
        line = await loop.run_in_executor(None, input, "> ")
        parts = line.strip().split(maxsplit=2)
        if not parts:
            continue

        command = parts[0].lower()
        arguments = parts[1:]

        if command in ("quit", "exit"):
            return
        if command == "help":
            print(HELP_TEXT)
            continue
        if command == "battery":
            level = await watch.read_battery_level()
            print(f"  Battery: {level}%")
            continue

        try:
            packets = build_packets_for(command, arguments)
        except (ValueError, KeyError) as error:
            print(f"  error: {error}")
            continue

        if packets is None:
            print("  unknown command, type 'help'")
            continue

        for packet in packets if isinstance(packets, list) else [packets]:
            print(f"  -> {packet.hex(' ').upper()}")
        await watch.send(packets)

        # Give the watch a moment to reply before showing the prompt again.
        await asyncio.sleep(0.5)


async def main() -> int:
    if len(sys.argv) > 1:
        address = sys.argv[1]
    else:
        print(f"Scanning for '{protocol.ADVERTISED_NAME}'...")
        address = await find_watch_address()
        if address is None:
            print("Watch not found. Make sure it is awake and not connected to a phone.")
            return 1

    print(f"Connecting to {address}...")
    try:
        async with Watch(address, on_packet=print_received) as watch:
            print("Connected.")
            await watch.send(protocol.build_device_info_request())
            await run_console(watch)
    except (TimeoutError, BleakError) as error:
        reason = str(error) or type(error).__name__
        print(f"Connection failed: {reason}")
        print("Try moving the watch closer to the PC's Bluetooth adapter, and make sure no phone is connected to it.")
        return 1
    return 0
