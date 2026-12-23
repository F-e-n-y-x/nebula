package io.github.f_e_n_y_x.nebula.data.engine

import io.github.fenyx.nebula.engine.StreamEndReason
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test

/** The stopped card used to say "The stream stopped with error 0" for every launch failure. */
class StreamFailureTest {
    @Test fun `the host's reason survives the generic end that follows`() {
        val f = StreamFailure()
        f.onMessage("This session was started by another device. End it on that device or the PC. (Error code: 470)", transient = false)
        f.stageFailed("12345", 0)
        assertEquals(
            "This session was started by another device. End it on that device or the PC. (Error code: 470)",
            f.ended(StreamEndReason.ERROR, 0),
        )
    }

    @Test fun `messages read as sentences and a firewall hint is kept`() {
        val f = StreamFailure()
        f.onMessage("Failed to launch application", transient = false)
        f.onMessage("Check that the PC's firewall allows TCP 47989.", transient = false)
        f.onMessage("4K isn't supported; streaming at 1080p", transient = true)
        assertEquals("Failed to launch application. Check that the PC's firewall allows TCP 47989.", f.stageFailed("12345", 0))
    }

    @Test fun `no message and no code is never error 0`() {
        val text = StreamFailure().stageFailed("12345", 0)
        assertFalse(text, "error 0" in text)
    }

    @Test fun `a decoder failure says so`() {
        val f = StreamFailure()
        f.onMessage("The video decoder on this device stopped working (HEVC). Try H.264 or a lower resolution in Settings.", transient = false)
        assertEquals(
            "The video decoder on this device stopped working (HEVC). Try H.264 or a lower resolution in Settings.",
            f.ended(StreamEndReason.ERROR, 0),
        )
    }

    @Test fun `leaving the stream has no reason`() {
        assertNull(StreamFailure().ended(StreamEndReason.USER_QUIT, 0))
    }

    @Test fun `native stage failures read as plain language, code kept for support`() {
        val text = StreamFailure().stageFailed("RTSP handshake", 10060)
        assertEquals("The PC didn't accept the stream setup. Check that Nova is running and its firewall allows streaming. (Error 10060 at RTSP handshake.)", text)
    }
}
