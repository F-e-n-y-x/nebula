package com.limelight.binding.video

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Random
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.roundToLong

/** Precise Sync: the PC's clock ([HostCadenceClock]) on the screen's refreshes ([VsyncGrid]). */
class PacingTest {
    private val ms = 1_000_000L

    @Test
    fun noSampleYetMeansUnknown() {
        assertEquals(VsyncGrid.UNKNOWN, VsyncGrid().releaseTimeNs(5, 5, 16 * ms))
    }

    @Test
    fun releasesHalfARefreshBeforeTheOneAfterTheTarget() {
        val g = VsyncGrid()
        g.sample(100 * ms, 10.0 * ms)
        assertEquals(125 * ms, g.releaseTimeNs(121 * ms, 118 * ms, 20 * ms))
        // A late frame is judged by now, not by the time it should have been seen.
        assertEquals(165 * ms, g.releaseTimeNs(141 * ms, 161 * ms, 20 * ms))
        // The grid also works for times before the newest sample.
        g.sample(1000 * ms, 10.0 * ms)
        assertEquals(195 * ms, g.releaseTimeNs(191 * ms, 190 * ms, 20 * ms))
    }

    @Test
    fun aTargetRightAtARefreshKeepsItsRhythm() {
        val g = VsyncGrid()
        g.sample(0, 10.0 * ms)
        assertEquals(15 * ms, g.releaseTimeNs(11 * ms, 5 * ms, 20 * ms)) // seen at 20
        assertEquals(35 * ms, g.releaseTimeNs(29 * ms, 25 * ms, 20 * ms)) // 30 is in reach, 40 is the rhythm
        assertEquals(45 * ms, g.releaseTimeNs(45 * ms, 44 * ms, 20 * ms)) // clearly earlier: take it
    }

    private class Result(val waitMs: Double, val unevenPct: Double, val unseenPct: Double)

    /** Plays a stream with network jitter on a screen whose rate is slightly off, as real screens are. */
    private fun play(fps: Int, hz: Int, jitterMs: Double, seed: Long): Result {
        val r = Random(seed)
        val period = 1e9 / hz * 1.0003
        val phase = r.nextDouble() * period
        val frame = 1_000_000_000L / fps
        val deadline = 3 * ms // a frame must be queued this long before the refresh
        val clock = HostCadenceClock(cushionMul = 4.0)
        val grid = VsyncGrid()
        val seen = sortedMapOf<Long, Long>()
        var arrival = 0L
        var nextSample = 0L
        val n = 12_000
        for (i in 0 until n) {
            arrival = max(arrival + 100_000, 1_000 * ms + i * frame + (abs(r.nextGaussian()) * jitterMs * ms).toLong())
            if (arrival >= nextSample) {
                val k = ((arrival - phase) / period).toLong()
                grid.sample((phase + k * period).roundToLong(), 1e9 / hz) // the period the system reports, not the true one
                nextSample = arrival + 500 * ms
            }
            val release = grid.releaseTimeNs(clock.presentTimeNs(i * frame / 1000, frame, arrival), arrival, frame)
            seen[ceil((max(release, arrival + deadline) - phase) / period).toLong()] = arrival // a newer frame replaces an older one
        }
        val steps = seen.keys.zipWithNext { a, b -> b - a }
        val usual = steps.groupingBy { it }.eachCount().maxBy { it.value }.key
        return Result(
            seen.entries.map { (k, a) -> (phase + k * period - a) / ms }.average(),
            100.0 * steps.count { it != usual } / steps.size,
            100.0 * (n - seen.size) / n,
        )
    }

    private fun check(fps: Int, hz: Int, jitterMs: Double, maxWaitMs: Double) {
        val all = (1L..8L).map { play(fps, hz, jitterMs, it) }
        val wait = all.map { it.waitMs }.average()
        val uneven = all.map { it.unevenPct }.average()
        val unseen = all.map { it.unseenPct }.average()
        println("PacingTest $fps fps on $hz Hz, jitter $jitterMs ms: wait %.1f ms, uneven %.2f %%, unseen %.2f %%".format(wait, uneven, unseen))
        assertTrue("wait $wait ms", wait < maxWaitMs)
        assertTrue("uneven $uneven %", uneven < 1.0)
        assertTrue("unseen $unseen %", unseen < 1.0)
    }

    // The timer this replaced waited 31 to 40 ms at 60 fps and 16 to 20 ms at 120 fps in the same model.
    @Test fun sixtyOnSixty() = check(60, 60, 2.0, 16.0)
    @Test fun sixtyOnOneTwenty() = check(60, 120, 2.0, 12.0)
    @Test fun oneTwentyOnOneTwenty() = check(120, 120, 2.0, 12.0)
    @Test fun sixtyOnSixtyWired() = check(60, 60, 0.5, 14.0)
}
