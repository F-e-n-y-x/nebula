package io.github.fenyx.nebula.engine

import org.junit.Assert.assertEquals
import org.junit.Test

class BackgroundPolicyTest {
    @Test fun `waits a shorter time on mobile data`() {
        val policy = BackgroundPolicy(graceMs = 60_000, meteredGraceMs = 15_000)
        assertEquals(60_000, policy.graceMs(metered = false))
        assertEquals(15_000, policy.graceMs(metered = true))
    }

    @Test fun `one time for both when nothing else is said`() {
        assertEquals(120_000, BackgroundPolicy(graceMs = 120_000).graceMs(metered = true))
        assertEquals(0, BackgroundPolicy(graceMs = 0).graceMs(metered = true))
    }
}
