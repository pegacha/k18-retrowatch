package io.github.pegacha.retrowatch.protocol

/** The watch's flash as our firmware's start-up check (firmware/common/restore.c) sees it. */
object FlashBanks {
    const val FLASH_SIZE = 0x80000

    /** Updates land on a 64 KB boundary. */
    const val BANK_STEP = 0x10000

    private const val SECTOR_SIZE = 0x1000
    private const val VALID_FLAG = 0x4B
    private const val FLAG_OFFSET = 8
    private const val SIZE_OFFSET = 0x18
    private val MARKER = intArrayOf(VALID_FLAG, 'N'.code, 'L'.code, 'T'.code)

    /**
     * Whether the start-up check takes the image whose first bytes are [header], at [bank], for
     * a previous image: its boot flag cleared, its marker bits a subset of "KNLT" and its size
     * plausible (looks_like_zeroed_image). Zero-filled data passes the marker test.
     */
    fun looksLikePreviousImage(bank: Int, header: ByteArray): Boolean {
        if (header.size < SIZE_OFFSET + 4) return false
        if (header.byteAt(FLAG_OFFSET) == VALID_FLAG) return false
        for (i in MARKER.indices) {
            if (header.byteAt(FLAG_OFFSET + i) and MARKER[i].inv() != 0) return false
        }
        val size = (0 until 4).fold(0L) { word, i -> word or (header.byteAt(SIZE_OFFSET + i).toLong() shl (8 * i)) }
        return size >= 2 * SECTOR_SIZE && bank + size <= FLASH_SIZE
    }

    private fun ByteArray.byteAt(offset: Int): Int = this[offset].toInt() and 0xFF
}
