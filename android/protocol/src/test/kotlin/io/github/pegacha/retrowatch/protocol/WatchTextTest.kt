package io.github.pegacha.retrowatch.protocol

import org.junit.Assert.assertEquals
import org.junit.Test

class WatchTextTest {

    @Test
    fun removesEmojiFromNames() {
        assertEquals("Mãe", WatchText.removeEmoji("Mãe ❤️"))
        assertEquals("Team chat", WatchText.removeEmoji("🎉 Team 👨‍👩‍👧 chat"))
    }

    @Test
    fun tidiesSpacesBeforePunctuation() {
        assertEquals("Ana: see you at 8", WatchText.removeEmoji("Ana 🌸: see you at 8 👍"))
    }

    @Test
    fun keepsAccentsAndOrdinaryPunctuation() {
        assertEquals("Olá, João! 50% off (today) #1", WatchText.removeEmoji("Olá, João! 50% off (today) #1"))
    }

    @Test
    fun removesOlderSymbolsAndKeycaps() {
        assertEquals("Done", WatchText.removeEmoji("✅ Done ☀"))
        assertEquals("Press 1", WatchText.removeEmoji("Press 1️⃣")) // the digit stays
    }
}
