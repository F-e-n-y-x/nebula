package com.limelight.binding.video

/**
 * How often the decoder may be restarted before the stream gives up.
 *
 * A decoder that stays broken uses up its tries quickly. Hiccups that are far apart don't add up:
 * after [QUIET_MS] without one the count starts again, so a long session isn't ended by its tenth.
 */
internal class DecoderRecoveryBudget {
    private var tries = 0
    private var lastTryMs = 0L

    @Synchronized
    fun hasTriesLeft(nowMs: Long): Boolean = tries < MAX_TRIES || nowMs - lastTryMs >= QUIET_MS

    /** Counts a restart and returns its number. */
    @Synchronized
    fun use(nowMs: Long): Int {
        if (nowMs - lastTryMs >= QUIET_MS) tries = 0
        lastTryMs = nowMs
        return ++tries
    }

    /** For restarts that are expected, such as an HDR or size change. */
    @Synchronized
    fun reset() {
        tries = 0
    }

    companion object {
        const val MAX_TRIES = 10
        const val QUIET_MS = 60_000L
    }
}

internal object DecoderInputBufferSizing {
    /** No sane compressed frame is larger; the network core drops those too. */
    const val MAX_BYTES = 32 * 1024 * 1024

    /**
     * The input buffer size to ask for when a frame of [needed] bytes doesn't fit in [current],
     * or null when asking is pointless: the frame is absurd, or the decoder already ignored a
     * request of [requested] bytes that would have been enough.
     */
    fun larger(needed: Int, current: Int, requested: Int): Int? {
        if (needed <= 0 || needed > MAX_BYTES || needed <= requested) return null
        return maxOf(needed + needed / 4, current).coerceAtMost(MAX_BYTES)
    }
}
