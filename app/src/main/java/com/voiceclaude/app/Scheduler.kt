package com.voiceclaude.app

/** A scheduled action that can still be cancelled. */
fun interface Cancelable {
    fun cancel()
}

/** Runs actions after a delay. Implemented with a Handler on Android and a fake clock in tests. */
interface Scheduler {
    fun schedule(delayMs: Long, action: () -> Unit): Cancelable
}

/**
 * Turns rapid button presses into one count: presses within [windowMs] of each other are grouped,
 * so one tap, a double tap and a triple tap can mean three different things.
 */
class ClickCounter(
    private val scheduler: Scheduler,
    private val windowMs: Long = 450,
    private val onClicks: (Int) -> Unit,
) {
    private var count = 0
    private var pending: Cancelable? = null

    fun click() {
        count++
        pending?.cancel()
        pending = null
        if (count >= MAX_CLICKS) {
            flush()
        } else {
            pending = scheduler.schedule(windowMs) { flush() }
        }
    }

    private fun flush() {
        pending?.cancel()
        pending = null
        val clicks = count
        count = 0
        if (clicks > 0) onClicks(clicks)
    }

    private companion object {
        const val MAX_CLICKS = 3
    }
}
