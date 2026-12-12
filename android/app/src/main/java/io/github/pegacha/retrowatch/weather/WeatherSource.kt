package io.github.pegacha.retrowatch.weather

import io.github.pegacha.retrowatch.protocol.WeatherReport
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import kotlin.math.cos
import kotlin.math.sqrt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** A weather service the app can fetch a report from. */
interface WeatherSource {
    /** Shown on the weather card; the data licences ask for credit. */
    val creditLine: String

    suspend fun fetch(place: Place): WeatherReport
}

/** GETs a URL and returns the body as text. Shared by the weather sources. */
internal suspend fun downloadText(url: String): String = withContext(Dispatchers.IO) {
    val connection = URL(url).openConnection() as HttpURLConnection
    connection.connectTimeout = DOWNLOAD_TIMEOUT_MS
    connection.readTimeout = DOWNLOAD_TIMEOUT_MS
    try {
        if (connection.responseCode != HttpURLConnection.HTTP_OK) {
            throw IOException("$url answered HTTP ${connection.responseCode}")
        }
        connection.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
    } finally {
        connection.disconnect()
    }
}

/** Approximate distance in km. Plenty accurate for picking the nearest weather station. */
internal fun distanceKm(latitude1: Double, longitude1: Double, latitude2: Double, longitude2: Double): Double {
    val kmPerDegree = 111.2
    val dx = (longitude2 - longitude1) * cos(Math.toRadians((latitude1 + latitude2) / 2))
    val dy = latitude2 - latitude1
    return sqrt(dx * dx + dy * dy) * kmPerDegree
}

private const val DOWNLOAD_TIMEOUT_MS = 20_000
