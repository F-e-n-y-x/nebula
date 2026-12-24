package io.github.fenyx.nebula.engine.framegen

import com.limelight.binding.video.PerformanceInfo
import org.junit.Assert.assertEquals
import org.junit.Test

class FramegenAdaptiveControllerTest {
    private fun controller() = FramegenAdaptiveController().apply {
        configure(
            FramegenAdaptiveController.Config(
                inputFps = 60, presentationFps = 120, adaptiveEnabled = true, allowAdaptiveWithoutDoubling = false,
                internalWidth = 1280, presentMode = 0, slowFrameThresholdMs = 12, presentQueueMax = 1,
            ),
        )
    }

    private fun window(received: Float, rendered: Float, loss: Float = 0f) = PerformanceInfo().apply {
        receivedFps = received
        renderedFps = rendered
        lostFrameRate = loss
        decodeTimeMs = 4f
    }

    private fun FramegenAdaptiveController.after(n: Int, info: PerformanceInfo): String {
        repeat(n) { onPerformanceInfo(info) }
        return modeName
    }

    @Test fun `a still screen keeps full frame generation`() {
        assertEquals("NORMAL", controller().after(20, window(received = 30f, rendered = 30f)))
    }

    @Test fun `a phone that drops arrived frames is limited`() {
        val c = controller()
        assertEquals("DEVICE_LIMITED", c.after(5, window(received = 60f, rendered = 40f)))
        assertEquals(60, c.activePresentationFps)
    }

    @Test fun `real loss still smooths, and a still screen afterwards recovers`() {
        val c = controller()
        assertEquals("LOSS_SMOOTH", c.after(3, window(received = 55f, rendered = 55f, loss = 5f)))
        assertEquals("NORMAL", c.after(10, window(received = 30f, rendered = 30f)))
    }
}
