package io.github.pegacha.retrowatch.health

import android.content.Context
import android.util.Log
import androidx.core.content.edit
import androidx.health.connect.client.HealthConnectClient
import androidx.health.connect.client.permission.HealthPermission
import androidx.health.connect.client.records.ActiveCaloriesBurnedRecord
import androidx.health.connect.client.records.BloodPressureRecord
import androidx.health.connect.client.records.DistanceRecord
import androidx.health.connect.client.records.HeartRateRecord
import androidx.health.connect.client.records.OxygenSaturationRecord
import androidx.health.connect.client.records.Record
import androidx.health.connect.client.records.SleepSessionRecord
import androidx.health.connect.client.records.StepsRecord
import androidx.health.connect.client.records.metadata.Device
import androidx.health.connect.client.records.metadata.Metadata
import androidx.health.connect.client.units.Energy
import androidx.health.connect.client.units.Length
import androidx.health.connect.client.units.Percentage
import androidx.health.connect.client.units.Pressure
import io.github.pegacha.retrowatch.history.HistoryState
import io.github.pegacha.retrowatch.history.HistoryStore
import io.github.pegacha.retrowatch.history.StoredSlot
import io.github.pegacha.retrowatch.protocol.SleepState
import java.time.Duration
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** What the Health Connect card shows. */
data class HealthConnectState(
    val available: Boolean = false,
    val permitted: Boolean = false,
    val lastExport: LocalDateTime? = null,
    val error: String? = null,
)

/**
 * Copies the watch's history into Health Connect after every history sync: steps,
 * distance, calories, heart rate, blood pressure, SpO2 and sleep stages.
 *
 * Each record has a fixed id per slot (or per night), and a version that grows with its
 * value, so sending the same slot again replaces the older copy instead of adding a second.
 */
class HealthConnectExport(
    context: Context,
    private val store: HistoryStore,
    historyState: StateFlow<HistoryState>,
) {
    private val appContext = context.applicationContext
    private val preferences = appContext.getSharedPreferences("health_connect", Context.MODE_PRIVATE)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val exportLock = Mutex()
    private val watch = Device(type = Device.TYPE_WATCH, manufacturer = null, model = "KW18")

    private val _state = MutableStateFlow(HealthConnectState())
    val state: StateFlow<HealthConnectState> = _state.asStateFlow()

    init {
        scope.launch {
            historyState
                .map { it.lastSynced }
                .distinctUntilChanged()
                .collect { exportNew() }
        }
    }

    /** Re-reads availability and permissions; call when the app comes to the front. */
    fun refresh() {
        scope.launch { exportNew() }
    }

    private fun client(): HealthConnectClient? {
        val available = HealthConnectClient.getSdkStatus(appContext) == HealthConnectClient.SDK_AVAILABLE
        _state.update { it.copy(available = available) }
        return if (available) HealthConnectClient.getOrCreate(appContext) else null
    }

    private suspend fun exportNew() = exportLock.withLock {
        val client = client() ?: return@withLock
        val permitted = client.permissionController.getGrantedPermissions().containsAll(PERMISSIONS)
        _state.update { it.copy(permitted = permitted) }
        if (!permitted) return@withLock

        val now = LocalDateTime.now()
        // Re-send the last day: its slots may have filled up since the last export.
        val from = lastExportedUntil()?.minusDays(1) ?: now.minusDays(FIRST_EXPORT_DAYS)
        try {
            val records = slotRecords(store.slotsSince(from)) + sleepRecords(from.toLocalDate(), now.toLocalDate())
            records.chunked(MAX_RECORDS_PER_CALL).forEach { client.insertRecords(it) }
            preferences.edit { putString(KEY_EXPORTED_UNTIL, now.toString()) }
            _state.update { it.copy(lastExport = now, error = null) }
            Log.i(TAG, "Exported ${records.size} records from $from")
        } catch (error: Exception) {
            Log.w(TAG, "Export failed", error)
            _state.update { it.copy(error = error.message ?: error.javaClass.simpleName) }
        }
    }

    private fun slotRecords(slots: List<StoredSlot>): List<Record> = slots.flatMap { slot ->
        val start = slot.start.atZone(ZoneId.systemDefault())
        val end = start.plus(SLOT_LENGTH)
        val offset = start.offset
        val id = slot.start.toString()

        buildList {
            if (slot.steps > 0) {
                add(StepsRecord(start.toInstant(), offset, end.toInstant(), offset, slot.steps.toLong(), metadata("steps-$id", slot.steps)))
            }
            if (slot.distance > 0) {
                add(DistanceRecord(start.toInstant(), offset, end.toInstant(), offset, Length.meters(slot.distance.toDouble()), metadata("distance-$id", slot.distance)))
            }
            if (slot.calories > 0) {
                add(ActiveCaloriesBurnedRecord(start.toInstant(), offset, end.toInstant(), offset, Energy.kilocalories(slot.calories.toDouble()), metadata("calories-$id", slot.calories)))
            }
            if (slot.heartRate > 0) {
                val sample = HeartRateRecord.Sample(start.toInstant(), slot.heartRate.toLong())
                add(HeartRateRecord(start.toInstant(), offset, start.toInstant().plusSeconds(1), offset, listOf(sample), metadata("heart-$id", 1)))
            }
            if (slot.systolic > 0 && slot.diastolic > 0) {
                add(
                    BloodPressureRecord(
                        time = start.toInstant(),
                        zoneOffset = offset,
                        metadata = metadata("pressure-$id", 1),
                        systolic = Pressure.millimetersOfMercury(slot.systolic.toDouble()),
                        diastolic = Pressure.millimetersOfMercury(slot.diastolic.toDouble()),
                        bodyPosition = BloodPressureRecord.BODY_POSITION_UNKNOWN,
                        measurementLocation = BloodPressureRecord.MEASUREMENT_LOCATION_UNKNOWN,
                    ),
                )
            }
            if (slot.bloodOxygen > 0) {
                add(OxygenSaturationRecord(start.toInstant(), offset, Percentage(slot.bloodOxygen.toDouble()), metadata("oxygen-$id", 1)))
            }
        }
    }

    /** One sleep session per night that has sleep, with a stage for each run of equal minutes. */
    private fun sleepRecords(firstMorning: LocalDate, lastMorning: LocalDate): List<Record> {
        val records = mutableListOf<Record>()
        var morning = firstMorning
        while (!morning.isAfter(lastMorning)) {
            val minutes = store.sleepMinutesOfNight(morning)
            if (minutes.isNotEmpty()) records += sleepSession(morning, minutes)
            morning = morning.plusDays(1)
        }
        return records
    }

    private fun sleepSession(morning: LocalDate, minutes: List<Pair<LocalDateTime, SleepState>>): SleepSessionRecord {
        val zone = ZoneId.systemDefault()
        val stages = mutableListOf<SleepSessionRecord.Stage>()
        var runStart = minutes.first()
        var previous = runStart
        for (minute in minutes.drop(1) + listOf(null)) {
            val continuesRun = minute != null && minute.second == runStart.second && minute.first == previous.first.plusMinutes(1)
            if (!continuesRun) {
                stages += SleepSessionRecord.Stage(
                    startTime = runStart.first.atZone(zone).toInstant(),
                    endTime = previous.first.plusMinutes(1).atZone(zone).toInstant(),
                    stage = stageType(runStart.second),
                )
                if (minute != null) runStart = minute
            }
            if (minute != null) previous = minute
        }

        val start = minutes.first().first.atZone(zone)
        val end = minutes.last().first.plusMinutes(1).atZone(zone)
        return SleepSessionRecord(
            startTime = start.toInstant(),
            startZoneOffset = start.offset,
            endTime = end.toInstant(),
            endZoneOffset = end.offset,
            metadata = metadata("sleep-$morning", minutes.size),
            stages = stages,
        )
    }

    private fun stageType(state: SleepState): Int = when (state) {
        SleepState.AWAKE -> SleepSessionRecord.STAGE_TYPE_AWAKE
        SleepState.LIGHT -> SleepSessionRecord.STAGE_TYPE_LIGHT
        SleepState.RESTLESS -> SleepSessionRecord.STAGE_TYPE_SLEEPING // no closer match
        SleepState.DEEP -> SleepSessionRecord.STAGE_TYPE_DEEP
    }

    private fun metadata(id: String, version: Int) =
        Metadata.autoRecorded(device = watch, clientRecordId = id, clientRecordVersion = version.toLong())

    private fun lastExportedUntil(): LocalDateTime? =
        preferences.getString(KEY_EXPORTED_UNTIL, null)?.let(LocalDateTime::parse)

    companion object {
        /** What RetroWatch asks Health Connect for: writing only, it never reads. */
        val PERMISSIONS = setOf(
            HealthPermission.getWritePermission(StepsRecord::class),
            HealthPermission.getWritePermission(DistanceRecord::class),
            HealthPermission.getWritePermission(ActiveCaloriesBurnedRecord::class),
            HealthPermission.getWritePermission(HeartRateRecord::class),
            HealthPermission.getWritePermission(BloodPressureRecord::class),
            HealthPermission.getWritePermission(OxygenSaturationRecord::class),
            HealthPermission.getWritePermission(SleepSessionRecord::class),
        )

        private const val TAG = "HealthConnect"
        private const val KEY_EXPORTED_UNTIL = "exported_until"
        private const val FIRST_EXPORT_DAYS = 30L
        private const val MAX_RECORDS_PER_CALL = 500
        private val SLOT_LENGTH: Duration = Duration.ofMinutes(15)
    }
}
