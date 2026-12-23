package io.github.fenyx.nebula.engine.framegen

import com.limelight.binding.video.PerformanceInfo
import org.junit.Assert.assertEquals
import org.junit.Test

class FramegenPerformanceEnricherTest {
    /** No native counters (here: no native library) means no generated frames, not an estimate. */
    @Test fun `armed without native stats claims no generated frames`() {
        val info = PerformanceInfo().apply { renderedFps = 60f }
        FramegenPerformanceEnricher.update(info, framegenActive = true)
        assertEquals(0f, info.framegenFps)
    }
}
