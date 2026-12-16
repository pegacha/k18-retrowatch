package io.github.pegacha.retrowatch.ble

import java.time.LocalTime
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/**
 * The latest Bluetooth events, kept in memory so they can be read and copied on the phone
 * without a computer: link changes with Android's status codes, connection parameters, refused
 * writes, and the progress of a firmware transfer.
 */
class LinkLog(private val capacity: Int = DEFAULT_CAPACITY) {

    private val _lines = MutableStateFlow<List<String>>(emptyList())

    /** Oldest first. */
    val lines: StateFlow<List<String>> = _lines.asStateFlow()

    fun add(event: String) {
        val line = "${LocalTime.now().format(TIME)}  $event"
        _lines.update { (it + line).takeLast(capacity) }
    }

    private companion object {
        const val DEFAULT_CAPACITY = 400
        val TIME: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm:ss.SSS")
    }
}
