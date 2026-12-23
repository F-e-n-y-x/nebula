package io.github.fenyx.nebula.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** What a failed stream says instead of "error 0" or an app crash. */
class StageFailureTest {
    @Test fun `a failing HEVC decoder suggests H264`() {
        val m = decoderFailureMessage("HEVC")
        assertTrue(m, "HEVC" in m && "Try H.264" in m)
    }

    @Test fun `a failing H264 decoder suggests a lower resolution, not H264 again`() {
        val m = decoderFailureMessage("H.264")
        assertTrue(m, "lower resolution" in m && "Try H.264" !in m)
    }

    @Test fun `the decoder refusing the stream at setup is explained`() {
        assertEquals(decoderFailureMessage("AV1"), stageFailureHint("video stream establishment", -5, null, "AV1"))
    }

    @Test fun `a blocked port gets a firewall hint`() {
        assertEquals("Check that the PC's firewall allows TCP 48010.", stageFailureHint("RTSP handshake", 10060, "TCP 48010", null))
    }

    @Test fun `nothing to add when the stage reported its own reason`() {
        assertNull(stageFailureHint("1234", 0, null, null))
    }
}
