package io.github.pegacha.retrowatch.history

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import io.github.pegacha.retrowatch.protocol.SleepState
import io.github.pegacha.retrowatch.protocol.WatchReply
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime

data class DayTotals(val date: LocalDate, val steps: Int, val distance: Int, val calories: Int)

data class HealthReading(
    val time: LocalDateTime,
    val heartRate: Int,
    val systolic: Int,
    val diastolic: Int,
    val bloodOxygen: Int,
)

/** One stored 15-minute slot, as the watch reported it. */
data class StoredSlot(
    val start: LocalDateTime,
    val steps: Int,
    val distance: Int,
    val calories: Int,
    val heartRate: Int,
    val systolic: Int,
    val diastolic: Int,
    val bloodOxygen: Int,
)

data class SleepSummary(
    val start: LocalDateTime,
    val end: LocalDateTime,
    val deepMinutes: Int,
    val lightMinutes: Int,
    val restlessMinutes: Int,
    val awakeMinutes: Int,
) {
    val asleepMinutes: Int get() = deepMinutes + lightMinutes + restlessMinutes
}

/**
 * The watch's history, one row per 15-minute slot, kept on the phone because the watch
 * only holds a few weeks. Sleep is stored as one digit per minute (SleepState ordinal).
 */
class HistoryStore(context: Context) : SQLiteOpenHelper(context, "history.db", null, SCHEMA_VERSION) {

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE slots (
                slot_start TEXT PRIMARY KEY,
                steps INTEGER NOT NULL,
                distance INTEGER NOT NULL,
                calories INTEGER NOT NULL,
                sleep TEXT NOT NULL,
                heart_rate INTEGER NOT NULL,
                systolic INTEGER NOT NULL,
                diastolic INTEGER NOT NULL,
                blood_oxygen INTEGER NOT NULL
            )
            """.trimIndent(),
        )
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit

    fun save(record: WatchReply.HistoryRecord) {
        val values = ContentValues().apply {
            put("slot_start", record.slotStart.toString())
            put("steps", record.steps)
            put("distance", record.distance)
            put("calories", record.calories)
            put("sleep", record.sleepByMinute.joinToString("") { it.ordinal.toString() })
            put("heart_rate", record.heartRate)
            put("systolic", record.systolic)
            put("diastolic", record.diastolic)
            put("blood_oxygen", record.bloodOxygen)
        }
        writableDatabase.insertWithOnConflict("slots", null, values, SQLiteDatabase.CONFLICT_REPLACE)
    }

    /** True once the day's history has been read to its end (the 23:45 slot). */
    fun hasCompleteDay(date: LocalDate): Boolean = readableDatabase.rawQuery(
        "SELECT 1 FROM slots WHERE slot_start = ?",
        arrayOf(date.atTime(LAST_SLOT).toString()),
    ).use { it.moveToFirst() }

    /** Totals for each of the last [days] days, oldest first; days without data show zeros. */
    fun dailyTotals(days: Int, today: LocalDate = LocalDate.now()): List<DayTotals> {
        val first = today.minusDays(days - 1L)
        val totals = readableDatabase.rawQuery(
            """
            SELECT substr(slot_start, 1, 10), SUM(steps), SUM(distance), SUM(calories)
            FROM slots WHERE slot_start >= ? GROUP BY 1
            """.trimIndent(),
            arrayOf(first.toString()),
        ).use { cursor ->
            buildMap {
                while (cursor.moveToNext()) {
                    put(LocalDate.parse(cursor.getString(0)), DayTotals(LocalDate.parse(cursor.getString(0)), cursor.getInt(1), cursor.getInt(2), cursor.getInt(3)))
                }
            }
        }
        return (0 until days).map { offset ->
            val date = first.plusDays(offset.toLong())
            totals[date] ?: DayTotals(date, 0, 0, 0)
        }
    }

    fun latestHealthReading(): HealthReading? = readableDatabase.rawQuery(
        """
        SELECT slot_start, heart_rate, systolic, diastolic, blood_oxygen FROM slots
        WHERE heart_rate > 0 OR blood_oxygen > 0 ORDER BY slot_start DESC LIMIT 1
        """.trimIndent(),
        null,
    ).use { cursor ->
        if (!cursor.moveToFirst()) return null
        HealthReading(LocalDateTime.parse(cursor.getString(0)), cursor.getInt(1), cursor.getInt(2), cursor.getInt(3), cursor.getInt(4))
    }

    /** Slots starting at or after [from], oldest first. */
    fun slotsSince(from: LocalDateTime): List<StoredSlot> = readableDatabase.rawQuery(
        """
        SELECT slot_start, steps, distance, calories, heart_rate, systolic, diastolic, blood_oxygen
        FROM slots WHERE slot_start >= ? ORDER BY slot_start
        """.trimIndent(),
        arrayOf(from.toString()),
    ).use { cursor ->
        buildList {
            while (cursor.moveToNext()) {
                add(
                    StoredSlot(
                        start = LocalDateTime.parse(cursor.getString(0)),
                        steps = cursor.getInt(1),
                        distance = cursor.getInt(2),
                        calories = cursor.getInt(3),
                        heartRate = cursor.getInt(4),
                        systolic = cursor.getInt(5),
                        diastolic = cursor.getInt(6),
                        bloodOxygen = cursor.getInt(7),
                    ),
                )
            }
        }
    }

    /** Sleep recorded during the night before [morning] (18:00 the day before to 14:00), minute by minute. */
    fun sleepMinutesOfNight(morning: LocalDate): List<Pair<LocalDateTime, SleepState>> {
        val windowStart = morning.minusDays(1).atTime(18, 0)
        val windowEnd = morning.atTime(14, 0)
        return readableDatabase.rawQuery(
            "SELECT slot_start, sleep FROM slots WHERE slot_start >= ? AND slot_start < ? AND sleep != '' ORDER BY slot_start",
            arrayOf(windowStart.toString(), windowEnd.toString()),
        ).use { cursor ->
            buildList {
                while (cursor.moveToNext()) {
                    val slotStart = LocalDateTime.parse(cursor.getString(0))
                    cursor.getString(1).forEachIndexed { minute, digit ->
                        add(slotStart.plusMinutes(minute.toLong()) to SleepState.entries[digit - '0'])
                    }
                }
            }
        }
    }

    /** The night that ended on the morning of [morning]. */
    fun sleepEndingOn(morning: LocalDate): SleepSummary? {
        val minutes = sleepMinutesOfNight(morning)
        if (minutes.isEmpty()) return null

        val counts = minutes.groupingBy { it.second }.eachCount()
        return SleepSummary(
            start = minutes.first().first,
            end = minutes.last().first.plusMinutes(1),
            deepMinutes = counts[SleepState.DEEP] ?: 0,
            lightMinutes = counts[SleepState.LIGHT] ?: 0,
            restlessMinutes = counts[SleepState.RESTLESS] ?: 0,
            awakeMinutes = counts[SleepState.AWAKE] ?: 0,
        )
    }

    private companion object {
        const val SCHEMA_VERSION = 1
        val LAST_SLOT: LocalTime = LocalTime.of(23, 45)
    }
}
