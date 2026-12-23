package com.limelight.nvstream

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.Semaphore
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

/** The process-wide native connection slot: one connection at a time, released exactly once. */
class ConnectionGateTest {
    private val slot = Semaphore(1)

    @Test fun `a connection stopped while starting never takes the slot`() {
        val gate = ConnectionGate(slot)
        var tornDown = false
        gate.stop { tornDown = true }
        assertTrue(gate.isStopped)
        assertFalse("a stopped start must not open the native connection", gate.enter())
        assertFalse("nothing native ran, so nothing to tear down", tornDown)
        assertEquals(1, slot.availablePermits())
    }

    @Test fun `stopping twice frees the slot once`() {
        val gate = ConnectionGate(slot)
        assertTrue(gate.enter())
        var teardowns = 0
        gate.stop { teardowns++ }
        gate.stop { teardowns++ }
        assertEquals(1, teardowns)
        assertEquals(1, slot.availablePermits())
    }

    @Test fun `an early stop does not let two connections run at once`() {
        // Upstream released the semaphore on every stop(), even for a connection that never held it.
        ConnectionGate(slot).stop {}
        val running = ConnectionGate(slot)
        assertTrue(running.enter())
        assertFalse("the slot is taken while the first connection runs", slot.tryAcquire())
    }

    @Test fun `a failed native start frees the slot, and a later stop doesn't free it again`() {
        val gate = ConnectionGate(slot)
        assertTrue(gate.enter())
        gate.leave()
        gate.stop {}
        assertEquals(1, slot.availablePermits())
    }

    @Test fun `the next connection waits for the previous one and gives up if stopped meanwhile`() {
        val first = ConnectionGate(slot)
        assertTrue(first.enter())
        val second = ConnectionGate(slot)
        var entered: Boolean? = null
        val t = thread { entered = second.enter() }
        Thread.sleep(50)
        assertEquals("still waiting for the slot", null, entered)
        second.stop {}
        first.stop {}
        t.join(TimeUnit.SECONDS.toMillis(2))
        assertEquals(false, entered)
        assertEquals(1, slot.availablePermits())
    }
}
