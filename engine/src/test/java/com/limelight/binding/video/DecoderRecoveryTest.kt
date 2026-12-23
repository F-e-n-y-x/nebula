package com.limelight.binding.video

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DecoderRecoveryTest {
    @Test
    fun `a decoder that stays broken runs out of tries`() {
        val budget = DecoderRecoveryBudget()
        repeat(DecoderRecoveryBudget.MAX_TRIES) {
            assertTrue(budget.hasTriesLeft(1_000L + it))
            assertEquals(it + 1, budget.use(1_000L + it))
        }
        assertFalse(budget.hasTriesLeft(2_000L))
    }

    @Test
    fun `hiccups far apart never end a long session`() {
        val budget = DecoderRecoveryBudget()
        var now = 5_000L
        repeat(50) {
            assertTrue(budget.hasTriesLeft(now))
            assertEquals(1, budget.use(now))
            now += DecoderRecoveryBudget.QUIET_MS
        }
    }

    @Test
    fun `an expected restart gives all tries back`() {
        val budget = DecoderRecoveryBudget()
        repeat(DecoderRecoveryBudget.MAX_TRIES) { budget.use(1_000L) }
        budget.reset()
        assertTrue(budget.hasTriesLeft(1_000L))
    }

    @Test
    fun `a frame that does not fit gets a larger buffer with room to spare`() {
        assertEquals(1_250_000, DecoderInputBufferSizing.larger(1_000_000, 900_000, 0))
        assertEquals(DecoderInputBufferSizing.MAX_BYTES, DecoderInputBufferSizing.larger(DecoderInputBufferSizing.MAX_BYTES, 900_000, 0))
    }

    @Test
    fun `gives up on absurd frames and on decoders that ignore the request`() {
        assertNull(DecoderInputBufferSizing.larger(DecoderInputBufferSizing.MAX_BYTES + 1, 900_000, 0))
        assertNull(DecoderInputBufferSizing.larger(Int.MIN_VALUE, 900_000, 0))
        assertNull(DecoderInputBufferSizing.larger(1_000_000, 900_000, 1_250_000))
    }
}
