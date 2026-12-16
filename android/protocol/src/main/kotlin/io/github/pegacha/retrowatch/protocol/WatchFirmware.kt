package io.github.pegacha.retrowatch.protocol

/**
 * Which firmware a watch runs, told apart by the version in its device-info reply (opcode `0C`).
 * The app keeps supporting the stock firmware; features only our firmware has are offered only
 * when it runs.
 */
enum class WatchFirmware(val label: String) {
    /** The watch maker's firmware: versions in the thousands (2806 on the KW18 we have). */
    STOCK("stock firmware"),

    /** Our dumper (firmware/dumper): reports version [DUMPER_VERSION]. */
    DUMPER("our dumper"),

    /** Our own watch firmware (firmware/retrowatch): any other version below [OUR_VERSION_LIMIT]. */
    RETROWATCH("RetroWatch");

    /** Our images answer the maintenance commands ([DumperCommands]): restore status, flash reads, restart. */
    val isOurs: Boolean get() = this != STOCK

    companion object {
        const val OUR_VERSION_LIMIT = 100
        const val DUMPER_VERSION = 1

        fun fromVersion(version: Int): WatchFirmware = when {
            version >= OUR_VERSION_LIMIT -> STOCK
            version == DUMPER_VERSION -> DUMPER
            else -> RETROWATCH
        }
    }
}
