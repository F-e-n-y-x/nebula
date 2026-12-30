package com.limelight.binding.video

import kotlin.math.max
import kotlin.math.roundToLong

/**
 * The screen's real refresh times, and which of them a decoded frame should appear on.
 *
 * [sample] is fed from Choreographer; between samples the grid is extrapolated. [releaseTimeNs] is
 * called for each frame, always from the decoder's output thread.
 */
class VsyncGrid {
    private class Sample(val vsyncNs: Long, val periodNs: Double)

    @Volatile
    private var sample: Sample? = null
    private var lastVsyncNs = NONE

    /** A refresh happened (or will happen) at [vsyncNs] on a screen refreshing every [periodNs]. */
    fun sample(vsyncNs: Long, periodNs: Double) {
        if (periodNs > 0) sample = Sample(vsyncNs, periodNs)
    }

    fun reset() {
        sample = null
        lastVsyncNs = NONE
    }

    /**
     * When to release a frame that should be seen at [targetNs], or [UNKNOWN] before the first sample.
     *
     * The frame goes to the first refresh at or after the target (or after now, if that is later). The
     * returned time lies half a refresh before it, so small errors in either clock can't push the frame
     * to the next one. When the target sits right at a refresh, noise would move frames back and forth
     * between two refreshes; a frame that expects the later one ([streamIntervalNs] after the previous
     * frame) keeps it until the target is clearly ([STICKY_NS]) on the earlier side.
     */
    fun releaseTimeNs(targetNs: Long, nowNs: Long, streamIntervalNs: Long): Long {
        val s = sample ?: return UNKNOWN
        val wanted = max(targetNs, nowNs)
        var n = kotlin.math.ceil((wanted - s.vsyncNs) / s.periodNs).toLong()
        if (lastVsyncNs != NONE) {
            val step = max(1L, (streamIntervalNs / s.periodNs).roundToLong())
            val expected = ((lastVsyncNs - s.vsyncNs) / s.periodNs).roundToLong() + step
            if (n + 1 == expected && s.at(n) - wanted < STICKY_NS) n++
        }
        lastVsyncNs = s.at(n)
        return lastVsyncNs - (s.periodNs / 2).toLong()
    }

    private fun Sample.at(n: Long): Long = vsyncNs + (n * periodNs).roundToLong()

    companion object {
        const val UNKNOWN = Long.MIN_VALUE
        const val STICKY_NS = 3_000_000L
        private const val NONE = Long.MIN_VALUE
    }
}
