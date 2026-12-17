package io.github.pegacha.retrowatch.protocol

/** The watch's flash as our firmware's start-up check (firmware/common/restore.c) sees it. */
object FlashBanks {
    const val FLASH_SIZE = 0x80000

    /** Updates land on a 64 KB boundary. */
    const val BANK_STEP = 0x10000

    const val SECTOR_SIZE = 0x1000

    /** Where the boot ROM looks when bank 0 isn't valid. */
    const val SECOND_BANK = 0x20000

    /** An image's bank, up to the stock firmware's data at 0x1C000 and graphics at 0x3C000. */
    const val UPDATE_ROOM = 0x1C000
    private const val VALID_FLAG = 0x4B
    private const val FLAG_OFFSET = 8
    private const val SIZE_OFFSET = 0x18
    private val MARKER = intArrayOf(VALID_FLAG, 'N'.code, 'L'.code, 'T'.code)

    /**
     * Whether the start-up check takes the image whose first bytes are [header], at [bank], for
     * a previous image: its boot flag cleared, its marker bits a subset of "KNLT" and its size
     * plausible (looks_like_zeroed_image). Zero-filled data passes the marker test.
     *
     * [sizeWrapsAround] copies RetroWatch 14 and older (and dumper 1), which added the size to the
     * bank's address in 32 bits: a size word of FFFFFF00 wrapped round and passed.
     */
    fun looksLikePreviousImage(bank: Int, header: ByteArray, sizeWrapsAround: Boolean = false): Boolean {
        if (header.size < SIZE_OFFSET + 4) return false
        if (header.byteAt(FLAG_OFFSET) == VALID_FLAG) return false
        for (i in MARKER.indices) {
            if (header.byteAt(FLAG_OFFSET + i) and MARKER[i].inv() != 0) return false
        }
        val size = (0 until 4).fold(0L) { word, i -> word or (header.byteAt(SIZE_OFFSET + i).toLong() shl (8 * i)) }
        val fits = if (sizeWrapsAround) (bank + size) and 0xFFFFFFFFL <= FLASH_SIZE else size <= FLASH_SIZE - bank
        return size >= 2 * SECTOR_SIZE && fits
    }

    private fun ByteArray.byteAt(offset: Int): Int = this[offset].toInt() and 0xFF
}
