package io.github.pegacha.retrowatch.protocol

import java.util.UUID

/** GATT identifiers exposed by the K18 ("KW18") watch. */
object WatchUuids {
    /** Vendor command channel. */
    val COMMAND_SERVICE: UUID = UUID.fromString("000056ff-0000-1000-8000-00805f9b34fb")

    /** Commands to the watch. Write-without-response only: writing with response drops the link. */
    val COMMAND_WRITE: UUID = UUID.fromString("000033f3-0000-1000-8000-00805f9b34fb")

    /** Replies and events from the watch, delivered as notifications. */
    val COMMAND_NOTIFY: UUID = UUID.fromString("000033f4-0000-1000-8000-00805f9b34fb")

    val BATTERY_SERVICE: UUID = UUID.fromString("0000180f-0000-1000-8000-00805f9b34fb")
    val BATTERY_LEVEL: UUID = UUID.fromString("00002a19-0000-1000-8000-00805f9b34fb")

    /** Standard descriptor used to switch notifications on. */
    val CLIENT_CHARACTERISTIC_CONFIG: UUID = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb")

    /** Telink OTA service. Not used by the app yet: no firmware writes until a backup exists. */
    val TELINK_OTA_SERVICE: UUID = UUID.fromString("00010203-0405-0607-0809-0a0b0c0d1912")
}
