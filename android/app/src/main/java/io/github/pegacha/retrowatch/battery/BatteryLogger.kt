package io.github.pegacha.retrowatch.battery

import io.github.pegacha.retrowatch.ble.ConnectionState
import io.github.pegacha.retrowatch.watch.WatchManager
import io.github.pegacha.retrowatch.watch.WatchStatus
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** What the Battery section shows. */
data class BatteryHistory(
    /** The last [BatteryLogger.SHOWN_DAYS] days, oldest first. */
    val readings: List<BatteryReading> = emptyList(),
    val forecast: BatteryForecast? = null,
    /** The last week, newest first. */
    val days: List<BatteryDay> = emptyList(),
)

/**
 * Logs the watch's battery level: every change it reports, and the level every
 * [POLL_INTERVAL] while connected, so the chart also shows how long it stayed at one level.
 */
class BatteryLogger(private val log: BatteryLog, private val watchManager: WatchManager) {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val writeLock = Mutex()

    private val _history = MutableStateFlow(BatteryHistory())
    val history: StateFlow<BatteryHistory> = _history.asStateFlow()

    init {
        scope.launch {
            log.deleteBefore(Instant.now().minus(KEPT))
            refreshHistory()
        }
        scope.launch {
            watchManager.status
                .map { it.takeIf { status -> status.connection == ConnectionState.READY }?.let(::readingOf) }
                .distinctUntilChanged { old, new -> old?.percent == new?.percent && old?.charging == new?.charging }
                .collect { reading -> if (reading != null) record(reading) }
        }
        scope.launch {
            watchManager.status
                .map { it.connection == ConnectionState.READY }
                .distinctUntilChanged()
                .collectLatest { connected ->
                    while (connected) {
                        delay(POLL_INTERVAL.toMillis())
                        watchManager.refreshBattery()
                        delay(READ_WAIT_MS)
                        readingOf(watchManager.status.value)?.let { record(it) }
                    }
                }
        }
    }

    private fun readingOf(status: WatchStatus): BatteryReading? =
        status.batteryPercent?.let { BatteryReading(Instant.now(), it, status.charging) }

    /** Stores [reading] if it differs from the last one; an unchanged level only every [POLL_INTERVAL]. */
    private suspend fun record(reading: BatteryReading) = writeLock.withLock {
        val last = log.latest()
        val changed = last == null || last.percent != reading.percent || last.charging != reading.charging
        val due = last == null || Duration.between(last.time, reading.time) >= POLL_INTERVAL.minusMinutes(1)
        if (!changed && !due) return@withLock
        log.add(reading)
        refreshHistory()
    }

    private fun refreshHistory() {
        val readings = log.since(Instant.now().minus(Duration.ofDays(SHOWN_DAYS)))
        _history.value = BatteryHistory(
            readings = readings,
            forecast = BatteryAnalysis.forecast(readings),
            days = BatteryAnalysis.days(readings, days = 7, ZoneId.systemDefault(), LocalDate.now()),
        )
    }

    companion object {
        const val SHOWN_DAYS = 30L
        private val KEPT = Duration.ofDays(90)
        private val POLL_INTERVAL = Duration.ofMinutes(15)
        private const val READ_WAIT_MS = 5_000L
    }
}
