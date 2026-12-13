package io.github.pegacha.retrowatch.update

import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject

/** A published build of the app. */
data class Release(
    val buildNumber: Int,
    val apkUrl: String,
    val notes: String,
)

/**
 * Reads the latest GitHub release of the project. Releases are tagged "build-N", where N is
 * the app's versionCode, and carry the APK as an asset (see tools/release.py).
 */
class ReleaseChecker {

    suspend fun latestRelease(): Release? = withContext(Dispatchers.IO) {
        val connection = URL(LATEST_RELEASE_URL).openConnection() as HttpURLConnection
        connection.setRequestProperty("Accept", "application/vnd.github+json")
        connection.setRequestProperty("User-Agent", "RetroWatch") // GitHub rejects requests without one
        connection.connectTimeout = TIMEOUT_MS
        connection.readTimeout = TIMEOUT_MS
        try {
            when (connection.responseCode) {
                HttpURLConnection.HTTP_OK -> Unit
                HttpURLConnection.HTTP_NOT_FOUND -> return@withContext null // nothing published yet
                else -> throw IOException("GitHub answered HTTP ${connection.responseCode}")
            }
            val json = JSONObject(connection.inputStream.bufferedReader().use { it.readText() })
            parseRelease(json)
        } finally {
            connection.disconnect()
        }
    }

    private fun parseRelease(json: JSONObject): Release? {
        val buildNumber = json.getString("tag_name").removePrefix(TAG_PREFIX).toIntOrNull() ?: return null
        val assets = json.getJSONArray("assets")
        val apk = (0 until assets.length())
            .map { assets.getJSONObject(it) }
            .firstOrNull { it.getString("name").endsWith(".apk") }
            ?: return null

        return Release(
            buildNumber = buildNumber,
            apkUrl = apk.getString("browser_download_url"),
            notes = json.optString("body"),
        )
    }

    private companion object {
        const val LATEST_RELEASE_URL = "https://api.github.com/repos/pegacha/kw18-retrowatch/releases/latest"
        const val TAG_PREFIX = "build-"
        const val TIMEOUT_MS = 20_000
    }
}
