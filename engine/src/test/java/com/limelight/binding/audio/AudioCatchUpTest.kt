package com.limelight.binding.audio

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AudioCatchUpTest {
    private val packetMs = 5
    private fun catchUp() = AudioCatchUp(48_000, 240)

    /** Plays [seconds] with a queue that shrinks by whatever is left out; returns what is still queued. */
    private fun AudioCatchUp.play(seconds: Int, queuedMs: Double): Double {
        var queued = queuedMs
        repeat(seconds * 1000 / packetMs) { queued -= onPacket(queued, false) / 48.0 }
        return queued
    }

    @Test fun `delay left by a stall goes back to the reserve`() {
        val c = catchUp()
        assertEquals(10.0, c.play(60, 45.0), 0.1)
        assertEquals(35L, c.removedMs)
    }

    @Test fun `a normal queue is left alone`() {
        val c = catchUp()
        assertEquals(14.0, c.play(120, 14.0), 0.0)
        assertEquals(0L, c.removedFrames)
    }

    @Test fun `a queue that runs low now and then is needed, so it stays`() {
        val c = catchUp()
        repeat(60_000 / packetMs) { c.onPacket(if (it % 200 == 0) 8.0 else 45.0, false) }
        assertEquals(0L, c.removedFrames)
    }

    @Test fun `playback is never more than half a percent faster`() {
        val c = catchUp()
        repeat(60_000 / packetMs) { assertTrue(c.onPacket(200.0, false) <= 1) }
    }

    @Test fun `repeated dropouts keep a larger reserve, and quiet minutes shrink it again`() {
        val c = catchUp()
        c.play(3, 20.0)
        c.onPacket(0.0, true)
        assertEquals("one dropout alone changes nothing", 10, c.reserveMs)
        repeat(5) { c.play(2, 20.0); c.onPacket(0.0, true) }
        assertEquals(30, c.reserveMs)
        c.play(181, 30.0)
        assertEquals(20, c.reserveMs)
        assertEquals(6, c.dropouts)
    }

    @Test fun `a shortened packet is the same sound without a seam`() {
        fun tone(frame: Double) = 12_000 * sin(2 * PI * 1000 * frame / 48_000)
        val stereo = ShortArray(480) { (tone((it / 2).toDouble()) * if (it % 2 == 0) 1 else -1).toInt().toShort() }
        val out = ShortArray(480)
        assertEquals(478, AudioCatchUp.shorten(stereo, 2, 1, out))
        assertEquals(stereo[0], out[0])
        for (i in 0 until 238) {
            val wanted = tone(i * 240.0 / 239)
            assertTrue("frame $i", abs(out[i * 2] - wanted) < 30)
            assertTrue("other channel, frame $i", abs(out[i * 2 + 1] + wanted) < 30)
        }
    }

    @Test fun `loud sound does not wrap around`() {
        val loud = ShortArray(240) { if (it % 7 < 3) Short.MAX_VALUE else Short.MIN_VALUE }
        val out = ShortArray(240)
        AudioCatchUp.shorten(loud, 1, 1, out)
        for (i in 1 until 238) if (loud[i] == loud[i + 1] && loud[i] == loud[i - 1]) assertTrue("frame $i", loud[i] > 0 == out[i] > 0)
        val still = ShortArray(240) { 100 }
        AudioCatchUp.shorten(still, 1, 1, out)
        assertArrayEquals(ShortArray(239) { 100 }, out.copyOf(239))
    }
}
