package io.github.pegacha.retrowatch.protocol

/**
 * Commands only our images answer (firmware/common/maintenance.h, protocol version 2): the dumper
 * and RetroWatch share the maintenance ones; the probes are the dumper's, and [KEEP], [GO_BACK]
 * and [UPDATE] RetroWatch's. They use the watch's own command channel and failure rule
 * (`opcode | 0x80`). Never send them to the stock firmware: it doesn't know these opcodes, and
 * what it does with them is untested.
 */
object DumperCommands {
    const val STATUS = 0x60
    const val READ_FLASH = 0x61
    const val FLASH_CRC = 0x62
    const val REBOOT = 0x63
    const val PINS = 0x64
    const val PIN_WATCH = 0x65
    const val I2C_SCAN = 0x66
    const val I2C_READ = 0x67
    const val ANALOG_READ = 0x68
    const val CHIP_IDS = 0x69
    const val PIN_CHANGED = 0x6A
    const val KEEP = 0x6B
    const val GO_BACK = 0x6C
    const val UPDATE = 0x6D

    /** Bytes per flash data packet. */
    const val READ_BLOCK = 16

    /** Most blocks one [readFlash] may ask for (4 KB). */
    const val MAX_READ_BLOCKS = 256

    /** Longest stretch one [flashCrc] may cover. */
    const val MAX_CRC_LENGTH = 0x1000

    const val MAX_I2C_READ = 16
    const val MAX_ANALOG_READ = 17

    /** PC7, the debug pin: the dumper refuses to touch it. */
    const val SWS_PIN = 23

    fun status(): ByteArray = packet(STATUS)

    /** Streams [blocks] × 16 bytes from [address] as [DumperReply.FlashData]. */
    fun readFlash(address: Int, blocks: Int): ByteArray {
        require(blocks in 1..MAX_READ_BLOCKS)
        return packet(READ_FLASH, address, address shr 8, address shr 16, blocks, blocks shr 8)
    }

    fun flashCrc(address: Int, length: Int): ByteArray {
        require(length in 1..MAX_CRC_LENGTH)
        return packet(FLASH_CRC, address, address shr 8, address shr 16, length, length shr 8, length shr 16)
    }

    /** The dumper confirms, then restarts 0.3 s later: into the stock firmware once it's restored. */
    fun reboot(): ByteArray = packet(REBOOT)

    fun pins(): ByteArray = packet(PINS)

    fun watchPins(on: Boolean): ByteArray = packet(PIN_WATCH, if (on) 1 else 0)

    fun i2cScan(sda: Int, scl: Int): ByteArray = packet(I2C_SCAN, sda, scl)

    fun i2cRead(sda: Int, scl: Int, device: Int, register: Int, length: Int): ByteArray {
        require(length in 1..MAX_I2C_READ)
        return packet(I2C_READ, sda, scl, device, register, length)
    }

    fun analogRead(start: Int, count: Int): ByteArray {
        require(count in 1..MAX_ANALOG_READ)
        return packet(ANALOG_READ, start, count)
    }

    fun chipIds(): ByteArray = packet(CHIP_IDS)

    /** RetroWatch: boot this image from now on, instead of going back at the next restart. */
    fun keep(): ByteArray = packet(KEEP)

    /** RetroWatch: make the previous firmware boot again, then restart into it. */
    fun goBack(): ByteArray = packet(GO_BACK)

    /**
     * RetroWatch (kept): make room for an update in the other bank. Starts the first time, then
     * reports progress; send again until [DumperReply.UpdatePreparation.ready].
     */
    fun prepareUpdate(): ByteArray = packet(UPDATE)

    /** "PA0" … "PC7" for pin ids 0 … 23. */
    fun pinName(pin: Int): String = "P${'A' + pin / 8}${pin % 8}"

    private fun packet(opcode: Int, vararg values: Int): ByteArray {
        val packet = ByteArray(WatchCommands.PACKET_SIZE)
        packet[0] = opcode.toByte()
        values.forEachIndexed { index, value -> packet[1 + index] = value.toByte() }
        return packet
    }
}

/** Replies from the dumper. They come through [ReplyParser] like any other reply. */
sealed interface DumperReply : WatchReply {

    data class Status(
        val state: RestoreState,
        val error: RestoreError,
        /** An interrupted earlier run's backup was picked up and finished. */
        val resumed: Boolean,
        val banksKnown: Boolean,
        val ownBank: Int,
        val stockBank: Int,
        val stockSize: Int,
        val backupCrc: Int,
        /** The watch takes a new image through the Telink update service right now. */
        val updateAllowed: Boolean,
        /** A copy of the previous firmware is there to go back to (on trial, a restart does it). */
        val canGoBack: Boolean,
        /** The image answers [DumperCommands.KEEP], [DumperCommands.GO_BACK] and [DumperCommands.UPDATE]. */
        val canKeep: Boolean,
        val protocolVersion: Int,
    ) : DumperReply {
        val kept: Boolean get() = state == RestoreState.KEPT
        val onTrial: Boolean get() = state == RestoreState.DONE
    }

    /** 16 bytes of flash. A plain class: it carries an array and arrives thousands of times. */
    class FlashData(val address: Int, val data: ByteArray) : DumperReply

    data class FlashCrc(val address: Int, val length: Int, val crc: Int) : DumperReply

    data object RebootAccepted : DumperReply

    /** The answer to [DumperCommands.keep]. */
    data class KeepResult(val error: RestoreError) : DumperReply

    /** The answer to [DumperCommands.goBack]; on success the watch restarts 0.3 s later. */
    data class GoBackResult(val error: RestoreError) : DumperReply

    /** The answer to [DumperCommands.prepareUpdate]. */
    data class UpdatePreparation(
        val error: RestoreError,
        val gate: UpdateGate,
        val sectorsErased: Int,
        val sectorCount: Int,
    ) : DumperReply {
        val ready: Boolean get() = error == RestoreError.OK && gate == UpdateGate.OPEN
    }

    /** Registers of one port, as the chip has them. */
    data class PortState(
        val input: Int,
        val inputEnabled: Int,
        /** A 1 bit means the output is off. */
        val outputDisabled: Int,
        val outputLatch: Int,
        /** A 1 bit means plain GPIO rather than a peripheral. */
        val gpioFunction: Int,
    )

    /** Ports A, B and C. */
    data class Pins(val ports: List<PortState>) : DumperReply

    data class PinWatch(val on: Boolean) : DumperReply

    /** Input levels of ports A, B and C after a change, with the dumper's millisecond clock. */
    data class PinsChanged(val levels: List<Int>, val timeMs: Long) : DumperReply

    data class I2cDevices(val addresses: List<Int>) : DumperReply

    data class I2cData(val device: Int, val register: Int, val data: List<Int>) : DumperReply

    data class AnalogData(val start: Int, val values: List<Int>) : DumperReply

    data class ChipIds(
        /** JEDEC maker, type and capacity: 2^capacity bytes. */
        val flashId: Int,
        val chipId: Int,
        val flashUniqueId: String,
    ) : DumperReply {
        /** Flash size from the capacity byte, or null if it looks wrong. */
        val flashSize: Int? get() = (flashId shr 16 and 0xFF).takeIf { it in 0x10..0x18 }?.let { 1 shl it }
    }

    /**
     * The dumper refused [opcode]. For the I²C probes [code] is 1 = bad pin (out of range, the
     * SWS pin, or SDA = SCL), 2 = a line stays low (not an idle bus), 3 = no answer.
     */
    data class Refused(val opcode: Int, val code: Int) : DumperReply {
        val probeError: String
            get() = when (code) {
                1 -> "bad pin"
                2 -> "a line stays low: not an idle I²C bus"
                3 -> "no answer"
                else -> "refused ($code)"
            }
    }

    companion object {
        /** Decodes a dumper reply, or returns null if [packet] isn't one. */
        fun parse(packet: ByteArray): DumperReply? {
            if (packet.size < 2) return null
            val opcode = packet.byteAt(0)
            if (opcode and Opcode.FAILURE_FLAG != 0 && (opcode and Opcode.FAILURE_FLAG.inv()) in DumperCommands.STATUS..DumperCommands.UPDATE) {
                return Refused(opcode and Opcode.FAILURE_FLAG.inv(), packet.byteAt(1))
            }
            return when (opcode) {
                DumperCommands.STATUS -> Status(
                    state = RestoreState.fromCode(packet.byteAt(1)),
                    error = RestoreError.fromCode(packet.byteAt(2)),
                    resumed = packet.byteAt(3) == 1,
                    banksKnown = packet.byteAt(4) == 1,
                    ownBank = packet.int24(5),
                    stockBank = packet.int24(8),
                    stockSize = packet.int24(11),
                    backupCrc = packet.int24(14) or (packet.byteAt(17) shl 24),
                    updateAllowed = packet.byteAt(18) and STATUS_UPDATES_OPEN != 0,
                    canGoBack = packet.byteAt(18) and STATUS_CAN_GO_BACK != 0,
                    canKeep = packet.byteAt(18) and STATUS_CAN_KEEP != 0,
                    protocolVersion = packet.byteAt(19),
                )
                DumperCommands.READ_FLASH -> FlashData(packet.int24(1), packet.copyOfRange(4, 20))
                DumperCommands.FLASH_CRC -> FlashCrc(
                    address = packet.int24(1),
                    length = packet.int24(4),
                    crc = packet.int24(7) or (packet.byteAt(10) shl 24),
                )
                DumperCommands.REBOOT -> RebootAccepted
                DumperCommands.KEEP -> KeepResult(RestoreError.fromCode(packet.byteAt(1)))
                DumperCommands.GO_BACK -> GoBackResult(RestoreError.fromCode(packet.byteAt(1)))
                DumperCommands.UPDATE -> UpdatePreparation(
                    error = RestoreError.fromCode(packet.byteAt(1)),
                    gate = UpdateGate.fromCode(packet.byteAt(2)),
                    sectorsErased = packet.byteAt(3),
                    sectorCount = packet.byteAt(4),
                )
                DumperCommands.PINS -> Pins(
                    (0 until 3).map { port ->
                        val at = 1 + port * 5
                        PortState(packet.byteAt(at), packet.byteAt(at + 1), packet.byteAt(at + 2), packet.byteAt(at + 3), packet.byteAt(at + 4))
                    },
                )
                DumperCommands.PIN_WATCH -> PinWatch(packet.byteAt(1) == 1)
                DumperCommands.PIN_CHANGED -> PinsChanged(
                    levels = listOf(packet.byteAt(1), packet.byteAt(2), packet.byteAt(3)),
                    timeMs = (packet.int24(4).toLong() or (packet.byteAt(7).toLong() shl 24)),
                )
                DumperCommands.I2C_SCAN -> I2cDevices((0 until minOf(packet.byteAt(1), 18)).map { packet.byteAt(2 + it) })
                DumperCommands.I2C_READ -> I2cData(
                    device = packet.byteAt(1),
                    register = packet.byteAt(2),
                    data = (0 until minOf(packet.byteAt(3), DumperCommands.MAX_I2C_READ)).map { packet.byteAt(4 + it) },
                )
                DumperCommands.ANALOG_READ -> AnalogData(
                    start = packet.byteAt(1),
                    values = (0 until minOf(packet.byteAt(2), DumperCommands.MAX_ANALOG_READ)).map { packet.byteAt(3 + it) },
                )
                DumperCommands.CHIP_IDS -> ChipIds(
                    flashId = packet.int24(1),
                    chipId = (packet.byteAt(5) shl 8) or packet.byteAt(4),
                    flashUniqueId = packet.copyOfRange(6, 20).toHex().replace(" ", ""),
                )
                else -> null
            }
        }

        // Status byte 18 (maintenance.h).
        private const val STATUS_UPDATES_OPEN = 0x01
        private const val STATUS_CAN_GO_BACK = 0x02
        private const val STATUS_CAN_KEEP = 0x04

        private fun ByteArray.byteAt(index: Int): Int = if (index < size) this[index].toInt() and 0xFF else 0

        /** Three bytes, little-endian; flash_read_mid() puts the maker in the low byte. */
        private fun ByteArray.int24(offset: Int): Int = byteAt(offset) or (byteAt(offset + 1) shl 8) or (byteAt(offset + 2) shl 16)
    }
}

enum class RestoreState(val code: Int, val label: String) {
    UNKNOWN(0, "unknown"),
    RUNNING(1, "running"),
    DONE(2, "on trial: a restart goes back"),
    FAILED(3, "stuck"),
    KEPT(4, "kept");

    companion object {
        fun fromCode(code: Int): RestoreState = entries.firstOrNull { it.code == code } ?: UNKNOWN
    }
}

/** Why the restore (or keep, go back, update) stopped, from firmware/common/restore.h. */
enum class RestoreError(val code: Int, val label: String) {
    OK(0, "none"),
    OWN_BANK_NOT_FOUND(1, "can't tell which bank the dumper runs from"),
    BANK_REGISTER_MISMATCH(2, "the boot register disagrees with the search"),
    BACKUP_AREA_MISPLACED(3, "the backup area isn't where the build put it"),
    FLASH_PROTECTED(4, "the flash is write-protected"),
    STOCK_NOT_FOUND(5, "no stock image with a cleared boot flag"),
    STOCK_AMBIGUOUS(6, "more than one candidate stock image"),
    STOCK_HEADER_UNEXPECTED(7, "the stock image's header looks wrong"),
    BACKUP_NOT_ERASED(8, "the backup area couldn't be cleared"),
    BACKUP_COPY_MISMATCH(9, "the backup copy didn't read back the same"),
    BACKUP_HEADER_INVALID(10, "a saved backup points somewhere impossible"),
    STOCK_ERASE_FAILED(11, "the stock sector didn't erase"),
    STOCK_PROGRAM_FAILED(12, "the stock sector didn't read back right"),
    STOCK_FLAG_FAILED(13, "the stock boot flag didn't stick"),
    OWN_FLAG_FAILED(14, "the image's own boot flag didn't clear"),
    NOT_ON_TRIAL(15, "only an image on trial can be kept"),
    NO_PREVIOUS_COPY(16, "no copy of the previous firmware to go back to"),
    OWN_SECTOR_FAILED(17, "the image's first sector didn't rewrite"),
    NOT_KEPT(18, "only a kept image takes its own updates"),
    RELEASE_FAILED(19, "the other bank couldn't be freed"),
    BATTERY_LOW(20, "the battery is under 20%: charge it first"),
    UNKNOWN(-1, "unknown error");

    companion object {
        fun fromCode(code: Int): RestoreError = entries.firstOrNull { it.code == code } ?: UNKNOWN
    }
}

/** The update gate's state, from firmware/common/update_gate.h. */
enum class UpdateGate(val code: Int) {
    CLOSED(0),
    OPEN(1),
    PREPARING(2),
    FAILED(3),
    UNKNOWN(-1);

    companion object {
        fun fromCode(code: Int): UpdateGate = entries.firstOrNull { it.code == code } ?: UNKNOWN
    }
}
