package io.github.pegacha.retrowatch.watch

import io.github.pegacha.retrowatch.protocol.MeasureKind
import io.github.pegacha.retrowatch.protocol.WatchCommands
import io.github.pegacha.retrowatch.protocol.WatchReply
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** What the "Measure now" card shows. */
data class MeasurementState(
    val running: MeasureKind? = null,
    val secondsLeft: Int = 0,
    val latest: WatchReply.Measurement? = null,
)

/**
 * Runs one measurement on the watch at a time: starts it, shows the values as the watch
 * sends them, and stops it after a minute, as the vendor app did.
 */
class LiveMeasurement(private val watchManager: WatchManager) {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var timer: Job? = null

    private val _state = MutableStateFlow(MeasurementState())
    val state: StateFlow<MeasurementState> = _state.asStateFlow()

    init {
        scope.launch {
            watchManager.replies.collect { reply ->
                if (reply is WatchReply.Measurement && _state.value.running != null) {
                    _state.update { it.copy(latest = reply) }
                }
            }
        }
    }

    fun start(kind: MeasureKind) {
        timer?.cancel()
        _state.value = MeasurementState(running = kind, secondsLeft = DURATION_SECONDS)
        timer = scope.launch {
            if (!watchManager.sendAndWait(listOf(WatchCommands.measure(kind)))) {
                _state.update { it.copy(running = null) }
                return@launch
            }
            for (secondsLeft in DURATION_SECONDS - 1 downTo 0) {
                delay(1_000)
                _state.update { it.copy(secondsLeft = secondsLeft) }
            }
            stop()
        }
    }

    fun stop() {
        timer?.cancel()
        timer = null
        _state.update { it.copy(running = null, secondsLeft = 0) }
        scope.launch { watchManager.sendAndWait(listOf(WatchCommands.measure(MeasureKind.STOP))) }
    }

    private companion object {
        const val DURATION_SECONDS = 60
    }
}
