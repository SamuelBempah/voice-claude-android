package com.voiceclaude.app

import android.os.Handler

/** [Scheduler] backed by a main-looper [Handler]. */
class HandlerScheduler(private val handler: Handler) : Scheduler {
    override fun schedule(delayMs: Long, action: () -> Unit): Cancelable {
        val runnable = Runnable { action() }
        handler.postDelayed(runnable, delayMs)
        return Cancelable { handler.removeCallbacks(runnable) }
    }
}
