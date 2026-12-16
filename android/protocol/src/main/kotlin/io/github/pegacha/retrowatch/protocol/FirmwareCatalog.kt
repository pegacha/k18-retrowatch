package io.github.pegacha.retrowatch.protocol

import java.security.MessageDigest

/** One image the project publishes (a line of firmware/images/catalog.txt). */
data class CatalogEntry(
    val firmware: WatchFirmware,
    val version: Int,
    val size: Int,
    val sha256: String,
    /** From the repository root. */
    val path: String,
) {
    val label: String get() = "${firmware.title} $version"
}

/** Thrown when a downloaded image isn't the one the catalog describes. */
class CatalogMismatchException(message: String) : Exception(message)

/**
 * The firmware images the project publishes for the app to download: firmware/images/catalog.txt.
 * Each line is `kind version size sha256 path`; `#` starts a comment.
 */
object FirmwareCatalog {

    /** Kinds in the file, as [WatchFirmware]. */
    private val KINDS = mapOf(
        "stock" to WatchFirmware.STOCK,
        "dumper" to WatchFirmware.DUMPER,
        "retrowatch" to WatchFirmware.RETROWATCH,
    )

    /** The entries of [text]; lines that don't parse (a kind this app doesn't know) are left out. */
    fun parse(text: String): List<CatalogEntry> = text.lineSequence()
        .map { it.trim() }
        .filter { it.isNotEmpty() && !it.startsWith("#") }
        .mapNotNull { line ->
            val parts = line.split(Regex("\\s+"))
            if (parts.size != 5) return@mapNotNull null
            val firmware = KINDS[parts[0]] ?: return@mapNotNull null
            val version = parts[1].toIntOrNull() ?: return@mapNotNull null
            val size = parts[2].toIntOrNull()?.takeIf { it > 0 } ?: return@mapNotNull null
            val sha = parts[3].lowercase().takeIf { it.matches(Regex("[0-9a-f]{64}")) } ?: return@mapNotNull null
            CatalogEntry(firmware, version, size, sha, parts[4])
        }
        .toList()

    /**
     * Checks downloaded [bytes] against [entry]: size, SHA-256, the Telink header and CRC, and that
     * the image is the kind the catalog says. Returns the image, or throws.
     */
    fun verify(entry: CatalogEntry, bytes: ByteArray): FirmwareImage {
        if (bytes.size != entry.size) {
            throw CatalogMismatchException("${entry.label}: got ${bytes.size} bytes, the catalog says ${entry.size}")
        }
        val sha = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
        if (sha != entry.sha256) throw CatalogMismatchException("${entry.label}: the SHA-256 doesn't match the catalog")
        val image = try {
            FirmwareImage.from(bytes)
        } catch (e: InvalidImageException) {
            throw CatalogMismatchException("${entry.label}: ${e.message}")
        }
        val kindMatches = when (entry.firmware) {
            WatchFirmware.STOCK -> !image.isOurs
            WatchFirmware.DUMPER -> image.isDumper
            WatchFirmware.RETROWATCH -> image.isRetroWatch
        }
        if (!kindMatches) throw CatalogMismatchException("${entry.label}: the image isn't a ${entry.firmware.title} image")
        return image
    }
}
