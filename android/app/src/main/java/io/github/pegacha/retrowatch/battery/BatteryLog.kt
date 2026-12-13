package io.github.pegacha.retrowatch.battery

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import java.time.Instant

/** The watch's battery levels over time, kept on the phone. */
class BatteryLog(context: Context) : SQLiteOpenHelper(context, "battery.db", null, SCHEMA_VERSION) {

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE readings (
                time INTEGER PRIMARY KEY,
                percent INTEGER NOT NULL,
                charging INTEGER NOT NULL
            )
            """.trimIndent(),
        )
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit

    fun add(reading: BatteryReading) {
        val values = ContentValues().apply {
            put("time", reading.time.toEpochMilli())
            put("percent", reading.percent)
            put("charging", if (reading.charging) 1 else 0)
        }
        writableDatabase.insertWithOnConflict("readings", null, values, SQLiteDatabase.CONFLICT_REPLACE)
    }

    fun latest(): BatteryReading? = query("SELECT time, percent, charging FROM readings ORDER BY time DESC LIMIT 1").firstOrNull()

    /** Readings from [from] on, oldest first. */
    fun since(from: Instant): List<BatteryReading> =
        query("SELECT time, percent, charging FROM readings WHERE time >= ? ORDER BY time", from.toEpochMilli().toString())

    fun deleteBefore(time: Instant) {
        writableDatabase.delete("readings", "time < ?", arrayOf(time.toEpochMilli().toString()))
    }

    private fun query(sql: String, vararg args: String): List<BatteryReading> =
        readableDatabase.rawQuery(sql, args).use { cursor ->
            buildList {
                while (cursor.moveToNext()) {
                    add(BatteryReading(Instant.ofEpochMilli(cursor.getLong(0)), cursor.getInt(1), cursor.getInt(2) == 1))
                }
            }
        }

    private companion object {
        const val SCHEMA_VERSION = 1
    }
}
