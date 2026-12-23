package io.github.f_e_n_y_x.nebula.ui

import io.github.f_e_n_y_x.nebula.ui.screens.connectStep
import org.junit.Assert.assertEquals
import org.junit.Test

class ConnectStepsTest {
    @Test fun `engine stages map to the three steps in order`() {
        assertEquals(0, connectStep(null))
        assertEquals(0, connectStep("1234567")) // the app launch, named by its id
        assertEquals(1, connectStep("RTSP handshake"))
        assertEquals(1, connectStep("video stream initialization"))
        assertEquals(2, connectStep("video stream establishment"))
    }
}
