package com.voiceclaude.app

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

enum class ReaderPhase { IDLE, PREPARING, READING, PAUSED, WAITING, FINISHED }

data class ReaderState(
    val running: Boolean = false,
    val phase: ReaderPhase = ReaderPhase.IDLE,
    val sentences: List<Sentence> = emptyList(),
    val index: Int = 0,
    val repeat: Int = 1,
    val repeats: Int = 3,
    val status: String = "",
)

/** Observable reader status shared between [ReaderService] and the UI (same process). */
class ReaderBoard {
    private val _state = MutableStateFlow(ReaderState())
    val state: StateFlow<ReaderState> = _state.asStateFlow()

    /** Text the UI wants read; handed to the service when it starts. */
    @Volatile
    var pendingText: String = ""

    /** True to re-read the sentences already prepared instead of preparing [pendingText] again. */
    @Volatile
    var replay: Boolean = false

    /** True for a short voice sample: no AI phrasing, no repeats, no typing pause. */
    @Volatile
    var preview: Boolean = false

    fun update(block: (ReaderState) -> ReaderState) {
        _state.update(block)
    }

    companion object {
        val shared = ReaderBoard()
    }
}
