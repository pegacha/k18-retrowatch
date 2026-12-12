package io.github.pegacha.retrowatch.protocol

/** Text clean-up for the watch's screen, which has no emoji font (they show as empty boxes). */
object WatchText {
    private const val ZERO_WIDTH_JOINER = 0x200D
    private const val COMBINING_KEYCAP = 0x20E3
    private val VARIATION_SELECTORS = 0xFE00..0xFE0F

    /** Removes emoji and other pictographic symbols, then tidies the spaces they leave behind. */
    fun removeEmoji(text: String): String {
        val kept = StringBuilder(text.length)
        text.codePoints().forEach { codePoint ->
            if (!isEmojiPart(codePoint)) kept.appendCodePoint(codePoint)
        }
        return kept.toString()
            .replace(Regex(" {2,}"), " ")
            .replace(Regex(" +([:,.!?])"), "$1")
            .trim()
    }

    private fun isEmojiPart(codePoint: Int): Boolean =
        // Almost all emoji live above U+FFFF, the watch can't show anything there anyway.
        Character.isSupplementaryCodePoint(codePoint) ||
            // Older symbols such as ☀ ❤ ✅ ★.
            Character.getType(codePoint) == Character.OTHER_SYMBOL.toInt() ||
            // Invisible glue that builds combined emoji.
            codePoint == ZERO_WIDTH_JOINER ||
            codePoint == COMBINING_KEYCAP ||
            codePoint in VARIATION_SELECTORS
}
