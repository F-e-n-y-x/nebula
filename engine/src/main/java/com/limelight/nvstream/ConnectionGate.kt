package com.limelight.nvstream

import java.util.concurrent.Semaphore

/**
 * One [NvConnection]'s hold on the process-wide native connection [slot] (moonlight-common-c runs
 * a single connection). The slot is freed exactly once, and only by a connection that holds it;
 * a connection stopped before it got the slot never opens the native connection.
 */
internal class ConnectionGate(private val slot: Semaphore) {
    private var stopped = false
    private var holding = false

    val isStopped: Boolean get() = synchronized(this) { stopped }

    /** Waits for the slot. False (holding nothing) when [stop] came first or came while waiting. */
    fun enter(): Boolean {
        slot.acquire()
        synchronized(this) {
            if (!stopped) {
                holding = true
                return true
            }
        }
        slot.release()
        return false
    }

    /** The native start failed: frees the slot without a teardown. */
    fun leave() {
        if (synchronized(this) { holding.also { holding = false } }) slot.release()
    }

    /** Stops for good; runs [teardown] and frees the slot only if this connection holds it. */
    fun stop(teardown: () -> Unit) {
        val held = synchronized(this) {
            stopped = true
            holding.also { holding = false }
        }
        if (!held) return
        try {
            teardown()
        } finally {
            slot.release()
        }
    }
}
