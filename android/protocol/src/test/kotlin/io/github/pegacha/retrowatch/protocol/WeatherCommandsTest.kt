package io.github.pegacha.retrowatch.protocol

import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Test

/** Expected bytes match what the PC tool (kw18tool) builds for the same report. */
class WeatherCommandsTest {

    private val today = LocalDate.of(2026, 12, 12)

    private val report = WeatherReport(
        city = "Lisboa",
        temperatureCelsius = 17,
        condition = WeatherCondition.PARTLY_CLOUDY,
        humidityPercent = 60,
        today = DayForecast(today, WeatherCondition.PARTLY_CLOUDY, 11, 19),
        nextDays = listOf(
            DayForecast(today.plusDays(1), WeatherCondition.SUNNY, -3, 8),
            DayForecast(today.plusDays(2), WeatherCondition.RAIN, -2, 9),
            DayForecast(today.plusDays(3), WeatherCondition.SNOW, -1, 10),
        ),
    )

    @Test
    fun weatherIsSentAsCityNowForecast() {
        val packets = WatchCommands.weather(report).map { it.toHex() }

        assertEquals("1D 00 00 FE FF 00 4C 00 69 00 73 00 62 00 6F 00 61 00 00 00", packets[0])
        assertEquals("1D 00 01 11 0A 00 0B 13 3C" + " 00".repeat(11), packets[1])
        assertEquals("1D 00 02 0C 0D 01 83 08 0C 0E 04 82 09 0C 0F 07 81 0A 00 00", packets[2])
    }

    @Test
    fun longCityNamesAreCutTo17Bytes() {
        val packet = WatchCommands.weather(report.copy(city = "Vila Nova de Gaia")).first()

        assertEquals("1D 00 00 FE FF 00 56 00 69 00 6C 00 61 00 20 00 4E 00 6F 00", packet.toHex())
    }

    @Test
    fun negativeTemperaturesSetTheTopBit() {
        assertEquals(0x85, WatchCommands.encodeTemperature(-5))
        assertEquals(0x00, WatchCommands.encodeTemperature(0))
        assertEquals(0x1E, WatchCommands.encodeTemperature(30))
    }

    @Test
    fun humidityComfortMatchesVendorThresholds() {
        assertEquals(0, WatchCommands.humidityComfortLevel(60))
        assertEquals(1, WatchCommands.humidityComfortLevel(45))
        assertEquals(2, WatchCommands.humidityComfortLevel(88))
        assertEquals(3, WatchCommands.humidityComfortLevel(15))
        assertEquals(4, WatchCommands.humidityComfortLevel(98))
    }
}
