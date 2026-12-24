package io.github.f_e_n_y_x.nebula.ui.screens

import io.github.f_e_n_y_x.nebula.domain.model.Game
import io.github.f_e_n_y_x.nebula.domain.model.GameArt
import io.github.f_e_n_y_x.nebula.domain.model.GameKind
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

    private val atom = Host(id = "1", name = "atom", address = "192.0.2.1", status = HostStatus.ONLINE, paired = true, isNova = true)
    private val game = Game("g", "1", "Game", GameKind.GAME, GameArt(), lastPlayedEpochS = System.currentTimeMillis() / 1000 - 2 * 86_400L)

    @Test fun aRunningGameSaysSoInsteadOfWhenItWasLastPlayed() {
        assertEquals("RUNNING ON ATOM", heroEyebrow(game.copy(running = true), atom, showPlaytime = true))
        assertEquals("LAST PLAYED · 2 DAYS AGO", heroEyebrow(game, atom, showPlaytime = true))
        assertEquals("IN YOUR LIBRARY", heroEyebrow(game, atom, showPlaytime = false))
    }
}
