package io.github.f_e_n_y_x.nebula.domain

import io.github.f_e_n_y_x.nebula.domain.model.DisplayMode
import io.github.f_e_n_y_x.nebula.domain.model.Game
import io.github.f_e_n_y_x.nebula.domain.model.GameKind

/**
 * Hosts list their desktop more than once ("Desktop (Mirror)", "Desktop (Virtual display)"), but
 * the screen is chosen on the game page, so the library shows one "PC desktop" tile. The mirror
 * entry is kept (a stable id for the remembered screen choice), defaulting to the PC's own screen.
 */
object PcDesktop {
    const val NAME = "PC desktop"

    private fun kept(desktops: List<Game>) = desktops.firstOrNull { it.name.contains("mirror", ignoreCase = true) } ?: desktops.first()

    /** [games] with every desktop folded into one "PC desktop" entry, where the first desktop was. */
    fun merge(games: List<Game>): List<Game> {
        val desktops = games.filter { it.kind == GameKind.DESKTOP }
        if (desktops.isEmpty()) return games
        val keep = kept(desktops)
        val merged = named(keep).copy(
            running = desktops.any { it.running },
            lastPlayedEpochS = desktops.mapNotNull { it.lastPlayedEpochS }.maxOrNull(),
            playtimeS = desktops.sumOf { it.playtimeS },
        )
        var placed = false
        return games.mapNotNull { g ->
            when {
                g.kind != GameKind.DESKTOP -> g
                placed -> null
                else -> { placed = true; merged }
            }
        }
    }

    /** A desktop shown as "PC desktop"; its default screen still follows the host's entry. */
    fun named(game: Game): Game {
        if (game.kind != GameKind.DESKTOP) return game
        val mode = game.hostDefaultMode ?: when {
            game.name.contains("virtual", ignoreCase = true) -> DisplayMode.VIRTUAL
            else -> DisplayMode.MIRROR
        }
        return game.copy(name = NAME, hostDefaultMode = mode)
    }

    /** The id the merged list uses for [gameId] (a folded desktop maps to the kept one). */
    fun idIn(games: List<Game>, gameId: String): String {
        val desktops = games.filter { it.kind == GameKind.DESKTOP }
        return if (desktops.any { it.id == gameId }) kept(desktops).id else gameId
    }
}
