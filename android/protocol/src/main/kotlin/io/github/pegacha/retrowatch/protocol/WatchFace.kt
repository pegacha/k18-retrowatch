package io.github.pegacha.retrowatch.protocol

import java.util.zip.CRC32

/**
 * RetroWatch's watch faces: the face file format (`.rwf`, firmware/faces/README.md), drawn the
 * way the watch draws it (firmware/retrowatch/face.c), and the command that sets a face's
 * colours. Only RetroWatch knows the command; the stock firmware must never get it.
 */
object FaceCommands {
    const val SET_COLOURS = 0x70

    /** Colour slots: 0 is the background, 1 the face's main colour. */
    const val BACKGROUND = 0
    const val MAIN_COLOUR = 1

    /** The stock face 2's cyan, which the built-in face starts with. */
    const val DEFAULT_MAIN_COLOUR = 0x00FFF7

    /** The built-in face's black background. */
    const val DEFAULT_BACKGROUND = 0x000000

    /** Most colours one packet sets. */
    const val MAX_COLOURS = 4

    /** `70 n (slot r g b) × n`. The watch answers `70 n`, or `F0 error` without changing any. */
    fun setColours(colours: Map<Int, Int>): ByteArray {
        require(colours.size in 1..MAX_COLOURS) { "1 to $MAX_COLOURS colours per packet" }
        val packet = ByteArray(WatchCommands.PACKET_SIZE)
        packet[0] = SET_COLOURS.toByte()
        packet[1] = colours.size.toByte()
        colours.entries.forEachIndexed { i, (slot, rgb) ->
            packet[2 + 4 * i] = slot.toByte()
            packet[3 + 4 * i] = (rgb shr 16).toByte()
            packet[4 + 4 * i] = (rgb shr 8).toByte()
            packet[5 + 4 * i] = rgb.toByte()
        }
        return packet
    }
}

/** What a face shows. [hour] is already in the 12/24-hour format the watch uses. */
data class FaceValues(
    val hour: Int,
    val minute: Int,
    val second: Int,
    val month: Int,
    val day: Int,
    val steps: Int,
    val batteryPercent: Int,
    val bluetooth: Boolean,
    val charging: Boolean,
    /** The phone's weather code; null until weather was sent (the face shows `--`). */
    val weatherCode: Int?,
    val celsius: Int,
    val fahrenheit: Boolean,
)

class FaceFormatException(message: String) : Exception(message)

/** A face file, checked as the watch checks it. [render] draws it as the watch would. */
class FaceFile private constructor(private val data: ByteArray) {

    private class Asset(val kind: Int, val glyphs: Int, val width: Int, val height: Int, val offset: Int) {
        val glyphSize: Int get() = if (kind == ASSET_MASK) width * ((height + 7) / 8) else width * height
    }

    private class Element(bytes: ByteArray, at: Int) {
        val type = bytes.u8(at)
        val source = bytes.u8(at + 1)
        val x = bytes.u8(at + 2)
        val y = bytes.u8(at + 3)
        val asset = bytes.u8(at + 4)
        val colour = bytes.u8(at + 5)
        val count = bytes.u8(at + 6)
        val advance = bytes.u8(at + 7)
        val flags = bytes.u8(at + 8)
        val asset2 = bytes.u8(at + 9)
        val asset3 = bytes.u8(at + 10)
    }

    private val colourCount = data.u8(7)
    private val assets: List<Asset>
    private val elements: List<Element>

    /** The face's own colours, RGB888. */
    val colours: List<Int>

    init {
        colours = (0 until colourCount).map { i ->
            val at = HEADER_SIZE + 3 * i
            data.u8(at) shl 16 or (data.u8(at + 1) shl 8) or data.u8(at + 2)
        }
        val assetTable = HEADER_SIZE + 3 * colourCount
        assets = (0 until data.u8(5)).map { i ->
            val at = assetTable + ASSET_SIZE * i
            Asset(data.u8(at), data.u8(at + 1), data.u8(at + 2), data.u8(at + 3), data.u32(at + 4))
        }
        val elementTable = assetTable + ASSET_SIZE * assets.size
        elements = (0 until data.u8(6)).map { Element(data, elementTable + ELEMENT_SIZE * it) }
    }

    /**
     * The face as ARGB pixels, [WIDTH] × [HEIGHT], row by row, with [colourOverrides] (slot to
     * RGB888) in place of the face's own colours. Colours go through RGB565, as on the watch.
     */
    /**
     * Draws the face as ARGB pixels. With [seeThroughPictures] (RetroWatch 16 and later), picture
     * pixels of 0 take the background colour; before, they were black.
     */
    fun render(values: FaceValues, colourOverrides: Map<Int, Int> = emptyMap(), seeThroughPictures: Boolean = true): IntArray {
        val palette = colours.mapIndexed { i, rgb -> rgb565(colourOverrides[i] ?: rgb) }
        val screen = IntArray(WIDTH * HEIGHT) { palette[0] }
        val canvas = Canvas(screen, palette[0], if (seeThroughPictures) palette[0] else 0)
        for (element in elements) {
            draw(canvas, element, values, palette)
        }
        return IntArray(screen.size) { argb(screen[it]) }
    }

    private inner class Canvas(val pixels: IntArray, val background: Int, val pictureZero: Int) {
        fun fill(x: Int, y: Int, width: Int, height: Int, colour: Int) {
            for (row in y until y + height) for (col in x until x + width) pixels[row * WIDTH + col] = colour
        }

        fun glyph(asset: Asset, glyph: Int, x: Int, y: Int, colour: Int) {
            val start = asset.offset + glyph * asset.glyphSize
            for (row in 0 until asset.height) {
                for (col in 0 until asset.width) {
                    pixels[(y + row) * WIDTH + x + col] = if (asset.kind == ASSET_MASK) {
                        val lit = data.u8(start + (row shr 3) * asset.width + col) shr (row and 7) and 1
                        if (lit == 1) colour else background
                    } else {
                        data.u8(start + row * asset.width + col).let { if (it == 0) pictureZero else rgb332(it) }
                    }
                }
            }
        }
    }

    private fun draw(canvas: Canvas, e: Element, v: FaceValues, palette: List<Int>) {
        val asset = assets[e.asset]
        val colour = palette[e.colour]
        when (e.type) {
            TYPE_STATIC -> if (e.flags and FLAG_BLINK == 0 || v.second % 2 == 0) {
                canvas.glyph(asset, e.count, e.x, e.y, colour)
            }
            TYPE_NUMBER -> {
                val advance = if (e.advance != 0) e.advance else asset.width
                var value = sourceValue(e.source, v)
                for (place in e.count - 1 downTo 0) {
                    canvas.glyph(asset, value % 10, e.x + place * advance, e.y, colour)
                    value /= 10
                }
            }
            TYPE_LEVEL -> {
                val glyph = sourceValue(e.source, v) * e.count / 100
                canvas.glyph(asset, minOf(glyph, e.count - 1), e.x, e.y, colour)
            }
            TYPE_WEATHER -> canvas.glyph(asset, weatherIcon(v.weatherCode ?: 0), e.x, e.y, colour)
            TYPE_INDICATOR -> if (sourceValue(e.source, v) != 0) canvas.glyph(asset, 0, e.x, e.y, colour)
            TYPE_TEMPERATURE -> drawTemperature(canvas, e, asset, v, colour)
        }
    }

    private fun drawTemperature(canvas: Canvas, e: Element, digits: Asset, v: FaceValues, colour: Int) {
        val minus = assets[e.asset2]
        val unit = assets[e.asset3]
        var x = e.x
        if (v.weatherCode == null) {
            repeat(2) {
                canvas.glyph(minus, 0, x, e.y, colour)
                x += minus.width
            }
        } else {
            var value = shownTemperature(v)
            if (value < 0) {
                canvas.glyph(minus, 0, x, e.y, colour)
                x += minus.width
                value = -value
            }
            value %= 100
            if (value >= 10) {
                canvas.glyph(digits, value / 10, x, e.y, colour)
                x += digits.width
            }
            canvas.glyph(digits, value % 10, x, e.y, colour)
            x += digits.width
        }
        canvas.glyph(unit, if (v.fahrenheit) 1 else 0, x, e.y, colour)
    }

    companion object {
        const val WIDTH = 160
        const val HEIGHT = 80
        const val VERSION = 1

        private const val HEADER_SIZE = 16
        private const val ASSET_SIZE = 8
        private const val ELEMENT_SIZE = 12
        private const val MAX_ASSETS = 32
        private const val MAX_ELEMENTS = 64
        private const val MAX_COLOURS = 8
        private const val MAX_FILE = 32 * 1024

        private const val ASSET_MASK = 1
        private const val ASSET_COLOUR = 2

        private const val TYPE_STATIC = 1
        private const val TYPE_NUMBER = 2
        private const val TYPE_LEVEL = 3
        private const val TYPE_WEATHER = 4
        private const val TYPE_INDICATOR = 5
        private const val TYPE_TEMPERATURE = 6

        private const val SOURCE_BATTERY = 7
        private const val SOURCE_COUNT = 10
        private const val FLAG_BLINK = 1
        private const val WEATHER_ICONS = 6
        private const val MAX_STEPS = 99_999

        /** Checks [bytes] as the watch's face_load does. Throws [FaceFormatException] if it would refuse them. */
        fun parse(bytes: ByteArray): FaceFile {
            fun fail(why: String): Nothing = throw FaceFormatException(why)
            if (bytes.size < HEADER_SIZE || !bytes.copyOf(4).contentEquals("RWFC".toByteArray()) || bytes.u8(4) != VERSION) {
                fail("not a face file of version $VERSION")
            }
            val assetCount = bytes.u8(5)
            val elementCount = bytes.u8(6)
            val colourCount = bytes.u8(7)
            val tablesEnd = HEADER_SIZE + 3 * colourCount + ASSET_SIZE * assetCount + ELEMENT_SIZE * elementCount
            if (assetCount !in 1..MAX_ASSETS || elementCount !in 1..MAX_ELEMENTS || colourCount !in 2..MAX_COLOURS ||
                bytes.u32(8) != bytes.size || bytes.size > MAX_FILE || tablesEnd > bytes.size
            ) {
                fail("bad header")
            }
            val crc = CRC32().apply {
                update(bytes, 0, 12)
                update(ByteArray(4))
                update(bytes, 16, bytes.size - 16)
            }
            if (crc.value.toInt() != bytes.u32(12)) fail("CRC doesn't match")

            val face = FaceFile(bytes)
            for (asset in face.assets) {
                if (asset.kind != ASSET_MASK && asset.kind != ASSET_COLOUR) fail("unknown asset kind")
                if (asset.glyphs == 0 || asset.width == 0 || asset.height == 0) fail("empty asset")
                if (asset.offset < tablesEnd || asset.offset > bytes.size ||
                    asset.glyphSize.toLong() * asset.glyphs > bytes.size - asset.offset
                ) {
                    fail("asset outside the file")
                }
            }
            face.elements.forEach { face.check(it) }
            return face
        }

        private fun sourceValue(source: Int, v: FaceValues): Int = when (source) {
            1 -> v.hour
            2 -> v.minute
            3 -> v.second
            4 -> v.month
            5 -> v.day
            6 -> v.steps.coerceIn(0, MAX_STEPS)
            SOURCE_BATTERY -> v.batteryPercent.coerceIn(0, 100)
            8 -> if (v.bluetooth) 1 else 0
            9 -> if (v.charging) 1 else 0
            else -> 0
        }

        /** The phone's weather code to the face's six icons, as the stock firmware maps them. */
        fun weatherIcon(code: Int): Int = when (code) {
            1 -> 0
            12 -> 1
            in 3..6 -> 2
            in 7..9 -> 3
            2 -> 4
            else -> 5
        }

        private fun shownTemperature(v: FaceValues): Int {
            if (!v.fahrenheit) return v.celsius
            val fifths = v.celsius * 9 + 160
            return if (fifths >= 0) (fifths + 2) / 5 else -((-fifths + 2) / 5)
        }

        private fun rgb565(rgb: Int): Int =
            (rgb shr 8 and 0xF800) or (rgb shr 5 and 0x07E0) or (rgb shr 3 and 0x001F)

        private fun rgb332(p: Int): Int =
            if (p == 0) 0 else (p and 0xE0 shl 8) or (p and 0x1C shl 6) or (p and 0x03 shl 3) or 0x18E7

        /** RGB565 to opaque ARGB, filling the low bits as the watch's panel would show them. */
        fun argb(pixel: Int): Int {
            val r = pixel shr 11 and 0x1F
            val g = pixel shr 5 and 0x3F
            val b = pixel and 0x1F
            return (0xFF shl 24) or ((r shl 3 or (r shr 2)) shl 16) or ((g shl 2 or (g shr 4)) shl 8) or (b shl 3 or (b shr 2))
        }

        private fun ByteArray.u8(at: Int): Int = this[at].toInt() and 0xFF
        private fun ByteArray.u32(at: Int): Int = u8(at) or (u8(at + 1) shl 8) or (u8(at + 2) shl 16) or (u8(at + 3) shl 24)
    }

    private fun check(e: Element) {
        fun fail(why: String): Nothing = throw FaceFormatException(why)
        if (e.asset >= assets.size || e.colour >= colourCount) fail("element without its asset or colour")
        val first = assets[e.asset]
        var width = first.width
        var height = first.height
        val needed = when (e.type) {
            TYPE_STATIC -> e.count + 1
            TYPE_NUMBER -> {
                if (e.source !in 1..SOURCE_BATTERY || e.count !in 1..5) fail("bad number")
                width = (e.count - 1) * (if (e.advance != 0) e.advance else first.width) + first.width
                10
            }
            TYPE_LEVEL -> {
                if (e.source !in 1 until SOURCE_COUNT || e.count == 0) fail("bad level")
                e.count
            }
            TYPE_WEATHER -> WEATHER_ICONS
            TYPE_INDICATOR -> {
                if (e.source !in 1 until SOURCE_COUNT) fail("bad indicator")
                1
            }
            TYPE_TEMPERATURE -> {
                if (e.asset2 >= assets.size || e.asset3 >= assets.size) fail("temperature without its assets")
                val minus = assets[e.asset2]
                val unit = assets[e.asset3]
                if (minus.kind != ASSET_MASK || unit.kind != ASSET_MASK || unit.glyphs < 2) fail("bad temperature assets")
                width = maxOf(minus.width + 2 * first.width, 2 * minus.width) + unit.width
                height = maxOf(first.height, minus.height, unit.height)
                10
            }
            else -> fail("unknown element type ${e.type}")
        }
        if (first.glyphs < needed) fail("asset has too few glyphs")
        if (e.type != TYPE_WEATHER && e.type != TYPE_STATIC && first.kind != ASSET_MASK) fail("needs a mask")
        if (e.x + width > WIDTH || e.y + height > HEIGHT) fail("element off the screen")
    }
}
