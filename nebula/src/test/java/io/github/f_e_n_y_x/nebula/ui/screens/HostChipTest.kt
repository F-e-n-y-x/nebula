package io.github.f_e_n_y_x.nebula.ui.screens

import io.github.f_e_n_y_x.nebula.domain.model.Host
import io.github.f_e_n_y_x.nebula.domain.model.HostStatus
import org.junit.Assert.assertEquals
import org.junit.Test

class HostChipTest {
    private fun text(status: HostStatus) = hostChipText(Host(id = "1", name = "atom", address = "192.0.2.1", status = status, paired = true, isNova = true))

    @Test fun onlyTheNameWhileThePcAnswers() {
        assertEquals("atom", text(HostStatus.ONLINE))
        assertEquals("atom", text(HostStatus.STREAMING))
    }

    @Test fun saysSoWhenThePcDoesNotAnswer() {
        assertEquals("atom · Offline", text(HostStatus.OFFLINE))
        assertEquals("atom · Checking…", text(HostStatus.UNKNOWN))
    }
}
