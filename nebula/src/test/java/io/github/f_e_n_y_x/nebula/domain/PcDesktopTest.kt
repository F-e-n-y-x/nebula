package io.github.f_e_n_y_x.nebula.domain

import io.github.f_e_n_y_x.nebula.domain.model.DisplayMode
import io.github.f_e_n_y_x.nebula.domain.model.Game
import io.github.f_e_n_y_x.nebula.domain.model.GameArt
import io.github.f_e_n_y_x.nebula.domain.model.GameKind
import io.github.f_e_n_y_x.nebula.domain.model.StreamSettings
import org.junit.Assert.assertEquals
import org.junit.Test

class PcDesktopTest {
    private fun g(id: String, kind: GameKind = GameKind.GAME, name: String = id, played: Long? = null, running: Boolean = false) =
        Game(id, "h", name, kind, GameArt(), running = running, lastPlayedEpochS = played)

    @Test fun twoDesktopsBecomeOneTileWhereTheFirstWas() {
        val list = listOf(g("gta5"), g("dv", GameKind.DESKTOP, "Desktop (Virtual display)", played = 50, running = true), g("dm", GameKind.DESKTOP, "Desktop (Mirror)", played = 10), g("z"))
        val merged = PcDesktop.merge(list)
        assertEquals(listOf("gta5", "dm", "z"), merged.map { it.id })
        val desk = merged[1]
        assertEquals("PC desktop", desk.name)
        assertEquals(50L, desk.lastPlayedEpochS)
        assertEquals(true, desk.running)
        // Plays on the PC's own screen unless chosen otherwise on its page.
        assertEquals(DisplayMode.MIRROR, ResolvePlayModeUseCase.resolve(desk, null, StreamSettings(defaultMode = DisplayMode.VIRTUAL)))
    }

    @Test fun foldedDesktopIdsMapToTheKeptOne() {
        val list = listOf(g("dv", GameKind.DESKTOP, "Desktop (Virtual display)"), g("dm", GameKind.DESKTOP, "Desktop (Mirror)"))
        assertEquals("dm", PcDesktop.idIn(list, "dv"))
        assertEquals("gta5", PcDesktop.idIn(list, "gta5"))
    }

    @Test fun aVirtualOnlyDesktopKeepsItsScreen() {
        val one = PcDesktop.named(g("dv", GameKind.DESKTOP, "Desktop (Virtual display)"))
        assertEquals("PC desktop", one.name)
        assertEquals(DisplayMode.VIRTUAL, one.hostDefaultMode)
    }

    @Test fun noDesktopsLeavesTheListAlone() {
        val list = listOf(g("a"), g("b"))
        assertEquals(list, PcDesktop.merge(list))
    }
}
