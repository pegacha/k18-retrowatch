"""Bluetooth connection to the KW18 watch, built on bleak."""
import asyncio
from collections.abc import Callable

from bleak import BleakClient, BleakScanner

from . import protocol

SCAN_TIMEOUT_SECONDS = 8.0
CONNECT_TIMEOUT_SECONDS = 20.0
DELAY_BETWEEN_PACKETS_SECONDS = 0.05


async def find_watch_address() -> str | None:
    """Scan for a watch advertising the KW18 name or command service. Returns its address."""
    devices = await BleakScanner.discover(timeout=SCAN_TIMEOUT_SECONDS, return_adv=True)

    for address, (device, advertisement) in devices.items():
        name = device.name or advertisement.local_name or ""
        advertised_services = [uuid.lower() for uuid in advertisement.service_uuids]

        if name.upper().startswith(protocol.ADVERTISED_NAME):
            return address
        if protocol.SERVICE_UUID in advertised_services:
            return address

    return None


class Watch:
    """A connected KW18 watch. Use as `async with Watch(address) as watch:`."""

    def __init__(self, address: str, on_packet: Callable[[bytes], None]):
        self.address = address
        self._on_packet = on_packet
        self._client = BleakClient(address, timeout=CONNECT_TIMEOUT_SECONDS)

    async def __aenter__(self) -> "Watch":
        await self._client.connect()
        await self._client.start_notify(protocol.NOTIFY_CHAR_UUID, self._handle_notification)
        return self

    async def __aexit__(self, *exc_info) -> None:
        await self._client.disconnect()

    async def send(self, packets: bytes | list[bytes]) -> None:
        """Write one packet or a list of packets to the command characteristic."""
        if isinstance(packets, bytes):
            packets = [packets]

        # The command characteristic only supports write-without-response;
        # writing with response makes the watch drop the connection.
        for packet in packets:
            await self._client.write_gatt_char(protocol.WRITE_CHAR_UUID, packet, response=False)
            await asyncio.sleep(DELAY_BETWEEN_PACKETS_SECONDS)

    async def read_battery_level(self) -> int:
        """Read the battery percentage from the standard Battery Service."""
        data = await self._client.read_gatt_char(protocol.BATTERY_LEVEL_CHAR_UUID)
        return data[0]

    def _handle_notification(self, _characteristic, data: bytearray) -> None:
        self._on_packet(bytes(data))
