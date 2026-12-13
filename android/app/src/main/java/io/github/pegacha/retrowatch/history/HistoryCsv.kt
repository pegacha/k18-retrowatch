package io.github.pegacha.retrowatch.history

import java.io.OutputStream

/** Writes the watch's history as CSV: one row per 15-minute slot, empty where nothing was measured. */
object HistoryCsv {

    private const val HEADER =
        "start,steps,distance_m,calories_kcal,heart_rate_bpm,systolic_mmhg,diastolic_mmhg,blood_oxygen_percent"

    fun write(slots: List<StoredSlot>, output: OutputStream) {
        output.bufferedWriter().use { writer ->
            writer.appendLine(HEADER)
            for (slot in slots) {
                val row = listOf(
                    slot.start.toString(),
                    slot.steps.toString(),
                    slot.distance.toString(),
                    slot.calories.toString(),
                    measured(slot.heartRate),
                    measured(slot.systolic),
                    measured(slot.diastolic),
                    measured(slot.bloodOxygen),
                )
                writer.appendLine(row.joinToString(","))
            }
        }
    }

    /** The watch stores 0 for "not measured". */
    private fun measured(value: Int): String = if (value > 0) value.toString() else ""
}
