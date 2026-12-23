package io.github.f_e_n_y_x.nebula.data.engine

import io.github.f_e_n_y_x.nebula.domain.model.PcAddress
import io.github.f_e_n_y_x.nebula.domain.model.PcAddressCheck
import io.github.f_e_n_y_x.nebula.domain.model.PcNetwork
import io.github.f_e_n_y_x.nebula.ui.screens.addressStatus
import io.github.fenyx.nebula.engine.AddressEdit
import io.github.fenyx.nebula.engine.AddressKind
import io.github.fenyx.nebula.engine.Host
import io.github.fenyx.nebula.engine.HostAddress
import io.github.fenyx.nebula.engine.HostState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** What the PCs page says about a PC's addresses. */
class PcAddressesTest {
    private val home = HostAddress("192.168.1.20", 47989, AddressKind.LOCAL)
    private val tailscale = HostAddress("100.101.102.103", 48010, AddressKind.MANUAL)

    private fun host(state: HostState, vararg all: HostAddress, active: HostAddress? = null) =
        Host("h", "atom", all.toList(), active, state, paired = true, isNova = true, novaCapabilities = null, runningAppId = null, macAddress = null).toDomain()

    @Test fun `the card says which address is in use, in plain words`() {
        assertEquals("192.168.1.20 · Home network", host(HostState.ONLINE, home, tailscale, active = home).addressLine)
        assertEquals("100.101.102.103:48010 · Tailscale", host(HostState.ONLINE, home, tailscale, active = tailscale).addressLine)
    }

    @Test fun `a PC that is off uses none of them`() {
        val off = host(HostState.OFFLINE, home, tailscale, active = home)
        assertFalse(off.addresses.any { it.inUse })
        assertEquals("2 addresses", off.addressLine)
        assertEquals("192.168.1.20", host(HostState.OFFLINE, home).addressLine)
    }

    @Test fun `each row says what it is and whether it works`() {
        val a = PcAddress("100.101.102.103", PcNetwork.TAILSCALE)
        assertEquals("Tailscale · Checking…", addressStatus(a, null))
        assertEquals("Tailscale · No answer", addressStatus(a, PcAddressCheck.NO_ANSWER))
        assertEquals("Tailscale · In use now", addressStatus(a.copy(inUse = true), null))
        assertTrue("isn't used" in addressStatus(a, PcAddressCheck.OTHER_PC))
    }

    @Test fun `every refusal says what is wrong`() {
        assertTrue(addressEditResult(AddressEdit.SAVED).isSuccess)
        AddressEdit.entries.filter { it != AddressEdit.SAVED }.forEach { assertTrue(it.name, !addressEditResult(it).exceptionOrNull()?.message.isNullOrBlank()) }
        assertTrue(isWebPort("https://192.168.1.20:47990/pin"))
        assertFalse(isWebPort("192.168.1.20"))
    }
}
