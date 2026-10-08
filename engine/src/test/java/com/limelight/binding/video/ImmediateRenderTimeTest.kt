package com.limelight.binding.video

import org.junit.Assert.assertThrows
import org.junit.Test

/**
 * Android 14's VideoRenderQualityTracker stores desired-render-time deltas as int32 and its
 * detectFrameRate/is32pulldown subtractions abort under UBSan on overflow. This replays that
 * arithmetic (subtractExact = the UBSan check) over a "normal, immediate, immediate, normal, normal"
 * release pattern.
 */
class ImmediateRenderTimeTest {
    private fun replay(releaseTimesNs: List<Long>) {
        val d = IntArray(5) { -1 }
        var prior = -1L
        for (ns in releaseTimesNs) {
            val us = ns / 1000
            for (i in 4 downTo 1) d[i] = d[i - 1]
            d[0] = if (prior == -1L) -1 else (us - prior).toInt() // AOSP: int32_t = int64 delta
            prior = us
            if (d[0] == -1 || d[1] == -1 || d[2] == -1) continue
            val tol = 2000
            if (Math.abs(Math.subtractExact(d[0], d[1])) <= tol && Math.abs(Math.subtractExact(d[0], d[2])) <= tol) continue
            if (d.any { it == -1 }) continue
            Math.subtractExact(d[0], d[2]); Math.subtractExact(d[1], d[3]); Math.subtractExact(d[0], d[4])
            Math.subtractExact(d[0], 33333); Math.subtractExact(d[1], 50000)
        }
    }

    private fun pattern(now: () -> Long, immediate: () -> Long) =
        listOf(now(), now(), immediate(), immediate(), now(), now(), now())

    @Test
    fun zeroTimestampWrapsAtTheCrashUptime() {
        var t = 5_457_000_000_000L // uptime of the 15:33 abort on the TV
        assertThrows(ArithmeticException::class.java) { replay(pattern({ t += 16_666_667; t }, { 0L })) }
    }

    @Test
    fun immediateRenderTimeKeepsDeltasSmall() {
        replay(pattern({ System.nanoTime() + 16_666_667 }, FramePacingController::immediateRenderTimeNs))
    }
}
