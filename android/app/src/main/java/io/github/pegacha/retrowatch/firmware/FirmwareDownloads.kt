package io.github.pegacha.retrowatch.firmware

import io.github.pegacha.retrowatch.protocol.CatalogEntry
import io.github.pegacha.retrowatch.protocol.FirmwareCatalog
import io.github.pegacha.retrowatch.protocol.FirmwareImage
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Downloads the firmware images the project publishes on GitHub (firmware/images/catalog.txt):
 * RetroWatch, the stock firmware and the dumper. Each image is checked against the catalog's size
 * and SHA-256, and like any image file the user picks (see [FirmwareCatalog.verify]).
 */
class FirmwareDownloads {

    suspend fun catalog(): List<CatalogEntry> = withContext(Dispatchers.IO) {
        val text = String(fetch(BASE_URL + CATALOG_PATH, MAX_CATALOG_SIZE), Charsets.UTF_8)
        FirmwareCatalog.parse(text).ifEmpty { throw IOException("the catalog lists no images") }
    }

    /** Throws [IOException] if the download fails, or CatalogMismatchException if it isn't the image listed. */
    suspend fun image(entry: CatalogEntry): FirmwareImage = withContext(Dispatchers.IO) {
        if (entry.path.contains("..") || entry.size > MAX_IMAGE_SIZE) throw IOException("${entry.label}: not a path or size the app takes")
        FirmwareCatalog.verify(entry, fetch(BASE_URL + entry.path, entry.size + 1))
    }

    private fun fetch(url: String, limit: Int): ByteArray {
        val connection = URL(url).openConnection() as HttpURLConnection
        connection.setRequestProperty("User-Agent", "RetroWatch")
        connection.connectTimeout = TIMEOUT_MS
        connection.readTimeout = TIMEOUT_MS
        try {
            if (connection.responseCode != HttpURLConnection.HTTP_OK) {
                throw IOException("GitHub answered HTTP ${connection.responseCode}")
            }
            connection.inputStream.use { input ->
                val out = ByteArrayOutputStream()
                val buffer = ByteArray(8192)
                while (true) {
                    val count = input.read(buffer)
                    if (count < 0) break
                    out.write(buffer, 0, count)
                    if (out.size() > limit) throw IOException("the download is bigger than expected")
                }
                return out.toByteArray()
            }
        } finally {
            connection.disconnect()
        }
    }

    private companion object {
        const val BASE_URL = "https://raw.githubusercontent.com/pegacha/kw18-retrowatch/main/"
        const val CATALOG_PATH = "firmware/images/catalog.txt"
        const val MAX_CATALOG_SIZE = 16 * 1024
        const val MAX_IMAGE_SIZE = 512 * 1024
        const val TIMEOUT_MS = 20_000
    }
}
