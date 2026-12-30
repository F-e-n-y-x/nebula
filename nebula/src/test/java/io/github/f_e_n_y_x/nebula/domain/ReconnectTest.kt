package io.github.f_e_n_y_x.nebula.domain

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ReconnectTest {
    private val failure = Result.failure<Unit>(IllegalStateException("unreachable"))

    @Test fun `stops at the first try that works`() = runTest {
        val tries = mutableListOf<Int>()
        assertTrue(Reconnect.run(tries::add) { if (tries.size < 3) failure else Result.success(Unit) })
        assertEquals(listOf(1, 2, 3), tries)
        assertEquals(6_500L, currentTime)
    }

    @Test fun `gives up after the last try, also when one throws`() = runTest {
        var n = 0
        assertFalse(Reconnect.run({}) { if (++n == 2) error("no surface") else failure })
        assertEquals(Reconnect.PAUSES_MS.size, n)
    }

    @Test fun `a try that hangs is cut off`() = runTest {
        var n = 0
        assertTrue(Reconnect.run({}) { if (++n == 1) awaitCancellation() else Result.success(Unit) })
        assertEquals(500 + Reconnect.ATTEMPT_TIMEOUT_MS + 2_000, currentTime)
    }

    @Test fun `only a lost network is retried`() {
        assertTrue(Reconnect.worthIt(errorCode = -1, liveMs = 60_000))
        assertTrue(Reconnect.worthIt(errorCode = 110, liveMs = 60_000))
        assertFalse("closed on the PC", Reconnect.worthIt(errorCode = 0, liveMs = 60_000))
        assertFalse("no video", Reconnect.worthIt(errorCode = -100, liveMs = 60_000))
        assertFalse("protected content", Reconnect.worthIt(errorCode = -103, liveMs = 60_000))
        assertFalse("never really worked", Reconnect.worthIt(errorCode = -1, liveMs = 1_000))
    }
}
