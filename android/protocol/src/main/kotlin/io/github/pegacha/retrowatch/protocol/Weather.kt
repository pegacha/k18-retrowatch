package io.github.pegacha.retrowatch.protocol

import java.time.LocalDate

/** Weather icon codes, from the vendor app's WeatherInfoManager.getWeatherCode(). */
enum class WeatherCondition(val code: Int) {
    UNKNOWN(0),
    SUNNY(1),
    OVERCAST(2),
    LIGHT_RAIN(3),
    RAIN(4),
    HEAVY_RAIN(5),
    THUNDERSTORM(6),
    SNOW(7),
    HEAVY_SNOW(8),
    SLEET(9),
    PARTLY_CLOUDY(10),
    FOG(12),
}

data class DayForecast(
    val date: LocalDate,
    val condition: WeatherCondition,
    val lowCelsius: Int,
    val highCelsius: Int,
)

/** Everything the watch's weather screen can show. */
data class WeatherReport(
    val city: String,
    val temperatureCelsius: Int,
    val condition: WeatherCondition,
    val humidityPercent: Int,
    val today: DayForecast,
    /** Up to 3 days after today. */
    val nextDays: List<DayForecast>,
)
