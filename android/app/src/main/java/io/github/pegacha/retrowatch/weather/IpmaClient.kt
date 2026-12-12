package io.github.pegacha.retrowatch.weather

import io.github.pegacha.retrowatch.protocol.DayForecast
import io.github.pegacha.retrowatch.protocol.WeatherCondition
import io.github.pegacha.retrowatch.protocol.WeatherReport
import java.io.IOException
import java.time.LocalDate
import kotlin.math.roundToInt
import org.json.JSONArray
import org.json.JSONObject

/**
 * Fetches the weather from IPMA, Portugal's weather service (https://api.ipma.pt).
 * The phone's location is never sent: we download IPMA's public lists and pick the nearest
 * forecast place and weather station here.
 */
class IpmaClient : WeatherSource {

    override val creditLine = "Weather data: IPMA"

    private class Site(val id: Int, val latitude: Double, val longitude: Double)

    /** These lists change very rarely, so they are downloaded once per app run. */
    private var forecastSites: List<Site>? = null
    private var stations: List<Site>? = null

    override suspend fun fetch(place: Place): WeatherReport {
        val forecastSite = nearest(loadForecastSites(), place)
        val days = loadDailyForecast(forecastSite.id)
        val today = days.firstOrNull { it.date == LocalDate.now() } ?: days.first()
        val current = loadCurrentObservation(place)

        return WeatherReport(
            city = place.city,
            temperatureCelsius = current.temperatureCelsius,
            // IPMA observations have no "sky" field, so today's forecast icon stands in.
            condition = today.condition,
            humidityPercent = current.humidityPercent,
            today = today,
            nextDays = days.filter { it.date.isAfter(today.date) },
        )
    }

    private suspend fun loadForecastSites(): List<Site> = forecastSites ?: run {
        val data = JSONObject(downloadText("$BASE_URL/distrits-islands.json")).getJSONArray("data")
        List(data.length()) { index ->
            val site = data.getJSONObject(index)
            Site(
                id = site.getInt("globalIdLocal"),
                latitude = site.getString("latitude").toDouble(),
                longitude = site.getString("longitude").toDouble(),
            )
        }.also { forecastSites = it }
    }

    private suspend fun loadStations(): List<Site> = stations ?: run {
        val features = JSONArray(downloadText("$BASE_URL/observation/meteorology/stations/stations.json"))
        List(features.length()) { index ->
            val feature = features.getJSONObject(index)
            val coordinates = feature.getJSONObject("geometry").getJSONArray("coordinates")
            Site(
                id = feature.getJSONObject("properties").getInt("idEstacao"),
                latitude = coordinates.getDouble(1),
                longitude = coordinates.getDouble(0),
            )
        }.also { stations = it }
    }

    private suspend fun loadDailyForecast(siteId: Int): List<DayForecast> {
        val data = JSONObject(downloadText("$BASE_URL/forecast/meteorology/cities/daily/$siteId.json"))
            .getJSONArray("data")
        return List(data.length()) { index ->
            val day = data.getJSONObject(index)
            DayForecast(
                date = LocalDate.parse(day.getString("forecastDate")),
                condition = conditionFor(day.getInt("idWeatherType")),
                lowCelsius = day.getString("tMin").toDouble().roundToInt(),
                highCelsius = day.getString("tMax").toDouble().roundToInt(),
            )
        }
    }

    private class Observation(val temperatureCelsius: Int, val humidityPercent: Int)

    /**
     * The latest reading from the nearest station that has one. IPMA only publishes all
     * stations' last 24 hours in a single file (about 1 MB).
     */
    private suspend fun loadCurrentObservation(place: Place): Observation {
        val byHour = JSONObject(downloadText("$BASE_URL/observation/meteorology/stations/observations.json"))
        val latestHour = byHour.keys().asSequence().maxOrNull() ?: throw IOException("IPMA has no observations")
        val readings = byHour.getJSONObject(latestHour)

        val stationsByDistance = loadStations().sortedBy { distanceKm(place.latitude, place.longitude, it.latitude, it.longitude) }
        for (station in stationsByDistance) {
            val reading = readings.optJSONObject(station.id.toString()) ?: continue
            val temperature = reading.optDouble("temperatura", MISSING)
            val humidity = reading.optDouble("humidade", MISSING)
            if (temperature != MISSING && humidity != MISSING) {
                return Observation(temperature.roundToInt(), humidity.roundToInt())
            }
        }
        throw IOException("No IPMA station has a current reading")
    }

    private fun nearest(sites: List<Site>, place: Place): Site =
        sites.minBy { distanceKm(place.latitude, place.longitude, it.latitude, it.longitude) }

    /** Maps IPMA's idWeatherType (api.ipma.pt/open-data/weather-type-classe.json) to the watch's icons. */
    private fun conditionFor(ipmaType: Int): WeatherCondition = when (ipmaType) {
        1, 22 -> WeatherCondition.SUNNY // 22 is frost, which comes with clear skies
        2, 3, 25 -> WeatherCondition.PARTLY_CLOUDY
        4, 5, 24, 27 -> WeatherCondition.OVERCAST
        7, 10, 13, 15 -> WeatherCondition.LIGHT_RAIN
        6, 9, 12 -> WeatherCondition.RAIN
        8, 11, 14 -> WeatherCondition.HEAVY_RAIN
        16, 17, 26 -> WeatherCondition.FOG
        18, 28 -> WeatherCondition.SNOW
        19, 20, 23 -> WeatherCondition.THUNDERSTORM
        21, 29, 30 -> WeatherCondition.SLEET
        else -> WeatherCondition.UNKNOWN
    }

    private companion object {
        const val BASE_URL = "https://api.ipma.pt/open-data"
        const val MISSING = -99.0 // IPMA's "no reading"
    }
}
