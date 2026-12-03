package com.voiceclaude.app

import java.time.LocalTime
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

data class BoardState(
    val running: Boolean = false,
    val phase: String = "Stopped",
    val buffer: String = "",
    val partial: String = "",
    val queue: List<String> = emptyList(),
    val log: List<String> = emptyList(),
)

/** Observable status shared between the background service and the UI (same process). */
class StatusBoard {
    private val _state = MutableStateFlow(BoardState())
    val state: StateFlow<BoardState> = _state.asStateFlow()

    fun update(block: (BoardState) -> BoardState) {
        _state.update(block)
    }

    fun log(message: String) {
        val line = "${LocalTime.now().format(TIME)}  $message"
        _state.update { it.copy(log = (it.log + line).takeLast(MAX_LOG_LINES)) }
    }

    companion object {
        private const val MAX_LOG_LINES = 200
        private val TIME: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm:ss")
        val shared = StatusBoard()
    }
}
