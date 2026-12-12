package io.github.pegacha.retrowatch.weather

import io.github.pegacha.retrowatch.protocol.DayForecast
import io.github.pegacha.retrowatch.protocol.WeatherCondition
import io.github.pegacha.retrowatch.protocol.WeatherReport
import java.time.LocalDate
import java.util.Locale
import kotlin.math.roundToInt
import org.json.JSONObject

/**
 * Fetches the forecast from Open-Meteo (https://open-meteo.com): free, no account or API key.
 * Used everywhere except Portugal, and as the fallback when IPMA fails.
 * Their data is CC BY 4.0, so the app credits them on the weather card.
 */
class OpenMeteoClient : WeatherSource {

    override val creditLine = "Weather data: Open-Meteo.com"

    override suspend fun fetch(place: Place): WeatherReport =
        parseReport(place.city, JSONObject(downloadText(forecastUrl(place))))

    private fun forecastUrl(place: Place): String = String.format(
        Locale.US,
        "https://api.open-meteo.com/v1/forecast?latitude=%.2f&longitude=%.2f" +
            "&current=temperature_2m,relative_humidity_2m,weather_code" +
            "&daily=weather_code,temperature_2m_max,temperature_2m_min" +
            "&timezone=auto&forecast_days=4",
        place.latitude,
        place.longitude,
    )

    private fun parseReport(city: String, json: JSONObject): WeatherReport {
        val current = json.getJSONObject("current")
        val daily = json.getJSONObject("daily")
        val dates = daily.getJSONArray("time")
        val codes = daily.getJSONArray("weather_code")
        val highs = daily.getJSONArray("temperature_2m_max")
        val lows = daily.getJSONArray("temperature_2m_min")

        val days = List(dates.length()) { index ->
            DayForecast(
                date = LocalDate.parse(dates.getString(index)),
                condition = conditionFor(codes.getInt(index)),
                lowCelsius = lows.getDouble(index).roundToInt(),
                highCelsius = highs.getDouble(index).roundToInt(),
            )
        }

        return WeatherReport(
            city = city,
            temperatureCelsius = current.getDouble("temperature_2m").roundToInt(),
            condition = conditionFor(current.getInt("weather_code")),
            humidityPercent = current.getInt("relative_humidity_2m"),
            today = days.first(),
            nextDays = days.drop(1),
        )
    }

    /** Maps WMO weather codes (what Open-Meteo returns) to the watch's icons. */
    private fun conditionFor(wmoCode: Int): WeatherCondition = when (wmoCode) {
        0 -> WeatherCondition.SUNNY
        1, 2 -> WeatherCondition.PARTLY_CLOUDY
        3 -> WeatherCondition.OVERCAST
        45, 48 -> WeatherCondition.FOG
        51, 53, 55, 56, 57, 61, 66, 80 -> WeatherCondition.LIGHT_RAIN
        63, 67, 81 -> WeatherCondition.RAIN
        65, 82 -> WeatherCondition.HEAVY_RAIN
        71, 73, 77, 85 -> WeatherCondition.SNOW
        75, 86 -> WeatherCondition.HEAVY_SNOW
        95, 96, 99 -> WeatherCondition.THUNDERSTORM
        else -> WeatherCondition.UNKNOWN
    }
}
