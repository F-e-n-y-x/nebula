package io.github.f_e_n_y_x.nebula.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class GameSwitchTest {
    private val gta = NowPlaying(hostId = "atom", hostName = "atom", gameId = "gta5", gameName = "GTA V", sinceEpochS = 0, exact = true)

    @Test fun `playing another game asks before quitting the running one`() {
        assertEquals(gta, gameToQuitBeforePlaying(gta, "wukong"))
    }

    @Test fun `playing the running game just resumes it`() {
        assertNull(gameToQuitBeforePlaying(gta, "gta5"))
    }

    @Test fun `nothing running, nothing to ask`() {
        assertNull(gameToQuitBeforePlaying(null, "wukong"))
    }
}
