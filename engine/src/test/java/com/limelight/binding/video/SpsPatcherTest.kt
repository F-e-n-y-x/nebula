package com.limelight.binding.video

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

class SpsPatcherTest {
    private val patcher = SpsPatcher(
        constrainedHighProfile = false, needsSpsBitstreamFixup = true, isExynos4 = false,
        hasHevcDecoder = true, hasAv1Decoder = false,
    )

    private fun patch(data: ByteArray, length: Int = data.size, baseline: Boolean = false) =
        patcher.patchSps(data, length, false, 1280, 720, 60, baseline)

    // 1280x720 High profile, as x264 writes it.
    private val valid = bytes(
        0, 0, 0, 1, 0x67, 0x64, 0, 0x1f, 0xac, 0xd9, 0x40, 0x50, 0x05, 0xbb, 0x01, 0x10,
        0, 0, 3, 0, 0x10, 0, 0, 3, 3, 0xc0, 0xf1, 0x83, 0x19, 0x60,
    )

    private fun bytes(vararg values: Int) = ByteArray(values.size) { values[it].toByte() }

    @Test
    fun aReadableSpsIsPatched() {
        val result = patch(valid).patchedNalu
        assertArrayEquals(valid.copyOf(5), result.copyOf(5))
        assertTrue("level 3.2 for 720p60", result[7].toInt() == 32)
    }

    @Test
    fun aUnitWithoutAnSpsReachesTheDecoderUnchanged() {
        // The renderer hands over a reused buffer that is longer than the unit.
        val buffer = valid.copyOf(4) + ByteArray(40) { 0x7f }
        val result = patch(buffer, length = 4, baseline = true)
        assertArrayEquals(valid.copyOf(4), result.patchedNalu)
        assertNull(result.savedSps)
    }

    @Test
    fun noSpsEndsTheStream() {
        val random = Random(1)
        repeat(20_000) {
            val length = random.nextInt(6, 64)
            patch(valid.copyOf(5) + random.nextBytes(length))
        }
    }
}
