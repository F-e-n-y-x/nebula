package io.github.f_e_n_y_x.nebula.ui.screens

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.DesktopWindows
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import io.github.f_e_n_y_x.nebula.ui.components.statusBarScrim
import io.github.f_e_n_y_x.nebula.ui.LocalRailInset
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.layout.layout
import androidx.compose.ui.BiasAlignment
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import androidx.compose.runtime.rememberCoroutineScope
import io.github.f_e_n_y_x.nebula.domain.model.DisplayMode
import io.github.f_e_n_y_x.nebula.AppContainer
import io.github.f_e_n_y_x.nebula.container
import io.github.f_e_n_y_x.nebula.domain.model.Game
import io.github.f_e_n_y_x.nebula.domain.model.GameKind
import io.github.f_e_n_y_x.nebula.domain.model.Host
import io.github.f_e_n_y_x.nebula.domain.HomeLayout
import io.github.f_e_n_y_x.nebula.domain.HostGating
import io.github.f_e_n_y_x.nebula.ui.LocalLibraryPane
import io.github.f_e_n_y_x.nebula.ui.tv.TvHomeScreen
import io.github.f_e_n_y_x.nebula.ui.LibraryUi
import io.github.f_e_n_y_x.nebula.ui.LibraryViewModel
import io.github.f_e_n_y_x.nebula.ui.Navigator
import io.github.f_e_n_y_x.nebula.ui.Route
import io.github.f_e_n_y_x.nebula.ui.components.ArtImage
import io.github.f_e_n_y_x.nebula.ui.components.ButtonStyle
import io.github.f_e_n_y_x.nebula.ui.components.NebulaButton
import io.github.f_e_n_y_x.nebula.ui.components.Pill
import io.github.f_e_n_y_x.nebula.ui.components.SectionTitle
import io.github.f_e_n_y_x.nebula.ui.components.StatusDot
import io.github.f_e_n_y_x.nebula.ui.components.bottomScrim
import io.github.f_e_n_y_x.nebula.ui.components.heroTextScrim
import io.github.f_e_n_y_x.nebula.ui.components.label
import io.github.f_e_n_y_x.nebula.ui.components.leftScrim
import io.github.f_e_n_y_x.nebula.ui.components.nebulaClickable
import io.github.f_e_n_y_x.nebula.ui.theme.Nebula
import io.github.f_e_n_y_x.nebula.ui.theme.NebulaColors

/**
 * What every home layout (Spotlight, Shelf, TV) does with a game, built once by [LibraryScreen] so
 * they all behave the same: Play wakes a sleeping PC first, the Now playing card resumes on the
 * display the game runs on, and favourites are the same pins everywhere.
 */
class HomeActions(
    /** Plays [Game]; a null mode means "whatever Play would use" (remembered choice, host default…). */
    val play: (Game, DisplayMode?) -> Unit,
    val details: (Game) -> Unit,
    val hosts: () -> Unit,
    /** The Now playing card for this PC ([Modifier], compact); draws nothing when no game runs. */
    val nowPlaying: @Composable (Modifier, Boolean) -> Unit,
)

@Composable
fun LibraryScreen(container: AppContainer, nav: Navigator, hostId: String, layout: HomeLayout = HomeLayout.SPOTLIGHT_WIDE) {
    val pane = LocalLibraryPane.current
    val hostVm = viewModel(key = "host-actions-library-$hostId") { io.github.f_e_n_y_x.nebula.ui.HostActionsViewModel(container, hostId, null) }
    val wake by hostVm.wake.collectAsStateWithLifecycle()
    val host by hostVm.host.collectAsStateWithLifecycle()
    var waking by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    // A sleeping PC is woken first; the game launches once it answers.
    val start: (String, String, DisplayMode) -> Unit = { gameId, name, mode ->
        waking = name
        hostVm.play(gameId) { waking = null; nav.push(Route.Stream(hostId, gameId, mode)) }
    }
    val games = remember(container, hostId) { container.library.observeGames(hostId) }
    val actions = HomeActions(
        play = { g, m -> if (m != null) start(g.id, g.name, m) else scope.launch { start(g.id, g.name, container.resolvePlayMode(g).first()) } },
        details = { g -> nav.showDetails(hostId, g.id) },
        hosts = { nav.top(Route.Hosts) },
        // "Now playing": a game left running on this PC (after Disconnect, or started elsewhere).
        nowPlaying = { mod, compact ->
            NowPlayingSection(container, hostId, games, compact = compact, modifier = mod, onResume = { np, mode -> start(np.gameId, np.gameName, mode) })
        },
    )
    Box(Modifier.fillMaxSize()) {
        when {
            // Tablet list-detail: the library is the list beside a game's details.
            pane.isListPane -> LibraryListPane(container, nav, hostId, pane.selectedGameId, actions)
            else -> when (layout) {
            HomeLayout.TV_SPOTLIGHT -> TvHomeScreen(container, nav, hostId, actions)
            HomeLayout.SHELF_WIDE, HomeLayout.SHELF_PORTRAIT -> ShelfHome(container, nav, hostId, wide = layout == HomeLayout.SHELF_WIDE, actions)
            HomeLayout.SPOTLIGHT_WIDE, HomeLayout.SPOTLIGHT_PORTRAIT -> SpotlightHome(container, nav, hostId, portrait = layout == HomeLayout.SPOTLIGHT_PORTRAIT, actions)
            }
        }
        WakeOverlay(host?.name ?: "your PC", waking, wake, onCancel = { waking = null; hostVm.cancelWake() }, onRetry = hostVm::retryWake)
        SwitchGameDialog(hostVm, waking)
    }
}

@Composable
private fun SpotlightHome(container: AppContainer, nav: Navigator, hostId: String, portrait: Boolean, a: HomeActions) {
    val vm = viewModel { LibraryViewModel(container, hostId) }
    val ui by vm.ui.collectAsStateWithLifecycle()
    // Spotlight's Play uses the mode already shown on its button.
    val play: (Game) -> Unit = { g -> a.play(g, if (g.id == ui.focused?.id) ui.focusedMode else null) }
    val details: (Game) -> Unit = { g -> nav.push(Route.Details(hostId, g.id)) }
    when {
        !ui.loading && ui.games.isEmpty() -> EmptyLibrary(ui.host, nav)
        portrait -> PortraitLibrary(ui, vm::focus, play, details, vm::toggleFavourite, a.hosts, a.nowPlaying)
        else -> SpotlightLibrary(ui, vm::focus, play, details, vm::toggleFavourite, a.hosts, a.nowPlaying)
    }
}

/** The PC's name, top right on every home. Says more only when the PC doesn't answer. Opens PCs. */
@Composable
internal fun HostChip(host: Host?, onClick: () -> Unit) {
    host ?: return
    Pill(
        text = hostChipText(host),
        modifier = Modifier.semantics { contentDescription = "${host.name}, ${host.status.label()}. Open PCs" }
            .nebulaClickable(RoundedCornerShape(50), onClick),
        color = NebulaColors.text,
        background = Color(0xB30A0A0B),
        leading = { StatusDot(host.status) },
    )
}

internal fun hostChipText(host: Host): String = if (host.status.answers) host.name else "${host.name} · ${host.status.label()}"

/** The small line above the game's title. */
internal fun heroEyebrow(game: Game, host: Host?, showPlaytime: Boolean): String = when {
    HostGating.isRunning(game, host) -> "RUNNING ON ${host?.name?.uppercase() ?: "PC"}"
    game.lastPlayedEpochS != null && showPlaytime -> "LAST PLAYED · ${relativeAgo(game.lastPlayedEpochS)!!.uppercase()}"
    game.kind == GameKind.DESKTOP -> "DESKTOP"
    else -> "IN YOUR LIBRARY"
}

/** The focused game's art behind a home; fades to the next game's art when another is picked. */
@Composable
private fun HeroBackdrop(game: Game) {
    val fade = tween<Float>(if (Nebula.reducedMotion) 0 else 450)
    AnimatedContent(
        targetState = game,
        transitionSpec = { fadeIn(fade) togetherWith fadeOut(fade) },
        contentKey = { it.id },
        label = "hero",
    ) { g ->
        ArtImage(
            url = g.art.hero ?: g.art.header ?: g.art.poster, seed = g.name, contentDescription = null,
            modifier = Modifier.fillMaxSize(), alignment = HeroFocus,
        )
    }
}

/** Console-style home: the focused game fills the screen; a poster row at the bottom drives focus. */
@Composable
private fun SpotlightLibrary(
    ui: LibraryUi, onFocus: (Game) -> Unit, onPlay: (Game) -> Unit, onDetails: (Game) -> Unit, onToggleFavourite: (Game) -> Unit,
    onHosts: () -> Unit, nowPlaying: @Composable (Modifier, Boolean) -> Unit,
) {
    val s = Nebula.scale
    val t = Nebula.type
    val ctx = LocalContext.current
    val focused = ui.focused ?: return
    val playRequester = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { playRequester.requestFocus() } }

    BoxWithConstraints(Modifier.fillMaxSize().background(NebulaColors.bg)) {
        // The Now playing card needs room too; without it the posters would be cut.
        val compactHeight = maxHeight < if (ui.games.any { HostGating.isRunning(it, ui.host) }) 680.dp else 600.dp
        HeroBackdrop(focused)
        Box(Modifier.fillMaxSize().leftScrim())
        Box(Modifier.fillMaxSize().bottomScrim())
        Box(Modifier.fillMaxWidth().statusBarScrim())

        Column(
            Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
                .padding(start = LocalRailInset.current + s.dp(40), end = s.dp(32), top = s.dp(if (compactHeight) 12 else 24), bottom = s.dp(if (compactHeight) 10 else 24)),
        ) {
            Row(verticalAlignment = Alignment.Top) {
                // The card sits top-left, above the hero text; D-pad up from Play reaches it.
                Box(Modifier.weight(1f)) { nowPlaying(Modifier.widthIn(max = s.dp(560)), compactHeight) }
                Spacer(Modifier.width(s.dp(16)))
                HostChip(ui.host, onHosts)
            }
            Spacer(Modifier.weight(1f))
            Column(Modifier.widthIn(max = s.dp(560))) {
                val running = HostGating.isRunning(focused, ui.host)
                val eyebrow = heroEyebrow(focused, ui.host, ui.options.showPlaytime)
                // Short screens: the Now playing strip already says it runs; the line would crowd it.
                if (!(compactHeight && running)) {
                    Text(eyebrow, style = t.eyebrow, color = NebulaColors.accentText)
                    Spacer(Modifier.height(s.dp(10)))
                }
                GameTitle(focused, maxHeight = s.dp(if (compactHeight) 64 else 96), small = compactHeight)
                val meta = listOfNotNull(focused.metaLine().ifBlank { null }, playtime(focused.playtimeS)?.takeIf { ui.options.showPlaytime }).joinToString("  ·  ")
                if (meta.isNotBlank()) {
                    Spacer(Modifier.height(s.dp(10)))
                    Text(meta, style = t.secondary, color = NebulaColors.textSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                Spacer(Modifier.height(s.dp(if (compactHeight) 14 else 20)))
                Row(horizontalArrangement = Arrangement.spacedBy(s.dp(12)), verticalAlignment = Alignment.CenterVertically) {
                    NebulaButton(
                        text = HostGating.playAction(focused, ui.host).label, sublabel = modeLabel(ctx, ui.focusedMode, ui.settings), icon = Icons.Rounded.PlayArrow,
                        onClick = { onPlay(focused) }, modifier = Modifier.focusRequester(playRequester),
                    )
                    NebulaButton(text = "Details", icon = Icons.Outlined.Info, style = ButtonStyle.Secondary, onClick = { onDetails(focused) })
                    FavouriteButton(focused.id in ui.favouriteIds, { onToggleFavourite(focused) })
                }
            }
            Spacer(Modifier.height(s.dp(if (compactHeight) 14 else 28)))
            val tileH = if (compactHeight) s.dp(96) else s.dp(168)
            LazyRow(
                modifier = Modifier.fillMaxWidth().height(tileH + s.dp(if (compactHeight) 16 else 46)).focusGroup(),
                horizontalArrangement = Arrangement.spacedBy(s.dp(14)),
                contentPadding = PaddingValues(vertical = s.dp(8), horizontal = s.dp(4)),
                verticalAlignment = Alignment.Top,
            ) {
                // Favourites lead the row (ui.games starts with them), each with a star.
                items(ui.games, key = { it.id }) { g ->
                    PosterTile(
                        game = g, selected = g.id == focused.id, height = tileH, labels = !compactHeight,
                        onFocus = { onFocus(g) },
                        onClick = { if (g.id == focused.id) onDetails(g) else onFocus(g) },
                        favourite = g.id in ui.favouriteIds,
                        onToggleFavourite = { onToggleFavourite(g) },
                        onDetails = { onDetails(g) },
                    )
                }
            }
        }
    }
}

@Composable
internal fun GameTitle(game: Game, maxHeight: androidx.compose.ui.unit.Dp, small: Boolean = false) {
    val t = Nebula.type
    if (game.art.logo != null) {
        Box(Modifier.heightIn(max = maxHeight).widthIn(max = maxHeight * 6f)) {
            coil3.compose.AsyncImage(
                model = game.art.logo, contentDescription = game.name, contentScale = ContentScale.Fit,
                alignment = Alignment.CenterStart, modifier = Modifier.heightIn(max = maxHeight),
            )
        }
    } else {
        Text(game.name, style = if (small) t.title else t.display, color = NebulaColors.text, maxLines = 2, overflow = TextOverflow.Ellipsis)
    }
}

/** [labels]: the running mark and the name; off on short screens, where the title and strip above already say both. */
@Composable
private fun PosterTile(
    game: Game, selected: Boolean, height: androidx.compose.ui.unit.Dp, labels: Boolean, onFocus: () -> Unit, onClick: () -> Unit,
    favourite: Boolean, onToggleFavourite: () -> Unit, onDetails: () -> Unit,
) {
    val s = Nebula.scale
    val shape = RoundedCornerShape(s.dp(12))
    var menu by remember { mutableStateOf(false) }
    Column(Modifier.width(height * (2f / 3f))) {
        Box(
            Modifier
                .fillMaxWidth()
                .height(height)
                .onFocusChanged { if (it.isFocused) onFocus() }
                .nebulaClickable(shape, onClick, focusScale = 1.06f, onLongClick = { menu = true })
                .then(if (selected) Modifier.border(2.dp, NebulaColors.accentText, shape) else Modifier.border(1.dp, NebulaColors.border, shape)),
        ) {
            ArtImage(url = game.art.poster, seed = game.name, contentDescription = game.name, modifier = Modifier.fillMaxSize())
            if (game.art.poster == null && game.kind == GameKind.DESKTOP) {
                androidx.compose.material3.Icon(
                    Icons.Outlined.DesktopWindows, null, tint = Color.White.copy(alpha = 0.9f),
                    modifier = Modifier.align(Alignment.TopStart).padding(s.dp(10)).size(s.dp(26)),
                )
            }
            if (game.art.poster == null) {
                Text(
                    game.name, style = Nebula.type.label, color = NebulaColors.text, maxLines = 2, overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.align(Alignment.BottomStart).padding(s.dp(10)),
                )
            }
            if (labels && game.running) {
                Pill("Running", color = NebulaColors.success, background = Color(0xE610231A), modifier = Modifier.align(Alignment.TopStart).padding(s.dp(6)))
            }
            if (favourite) FavouriteBadge(Modifier.align(Alignment.TopEnd))
            GameCardMenu(menu, favourite, { menu = false }, onToggleFavourite, onDetails)
        }
        if (labels && selected) {
            Spacer(Modifier.height(s.dp(8)))
            Text(game.name, style = Nebula.type.label, color = NebulaColors.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

/** Phone held upright: a hero card for the focused game, then the whole library as posters. */
@Composable
private fun PortraitLibrary(
    ui: LibraryUi, onFocus: (Game) -> Unit, onPlay: (Game) -> Unit, onDetails: (Game) -> Unit, onToggleFavourite: (Game) -> Unit,
    onHosts: () -> Unit, nowPlaying: @Composable (Modifier, Boolean) -> Unit,
) {
    val s = Nebula.scale
    val t = Nebula.type
    val ctx = LocalContext.current
    val focused = ui.focused ?: return
    val compact = Nebula.form.isCompact
    val cols = if (compact) 3 else 5
    val side = s.dp(if (compact) 16 else 24)
    val start = LocalRailInset.current + side
    // Low enough that two rows of posters show under it. It grows when the Now playing card needs room.
    val heroHeight = (LocalConfiguration.current.screenHeightDp * 0.4f).dp
    LazyVerticalGrid(
        columns = GridCells.Fixed(cols),
        modifier = Modifier.fillMaxSize().background(NebulaColors.bg),
        contentPadding = PaddingValues(start = start, end = side, bottom = s.dp(24)),
        horizontalArrangement = Arrangement.spacedBy(s.dp(10)),
        verticalArrangement = Arrangement.spacedBy(s.dp(12)),
    ) {
        item(span = { GridItemSpan(maxLineSpan) }) {
            // Full-bleed: the hero ignores the grid's side padding (and the rail) and runs under the status bar.
            Box(Modifier.fillMaxWidth().bleed(start, side)) {
                Box(Modifier.matchParentSize()) {
                    HeroBackdrop(focused)
                    Box(Modifier.fillMaxSize().heroTextScrim())
                    Box(Modifier.fillMaxWidth().statusBarScrim())
                }
                Column(
                    Modifier.fillMaxWidth().heightIn(min = heroHeight).statusBarsPadding().padding(top = s.dp(12), bottom = s.dp(4)),
                    verticalArrangement = Arrangement.SpaceBetween,
                ) {
                    Column(Modifier.fillMaxWidth().padding(end = side)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Spacer(Modifier.weight(1f))
                            HostChip(ui.host, onHosts)
                        }
                        Spacer(Modifier.height(s.dp(10)))
                        nowPlaying(Modifier.padding(start = start).fillMaxWidth(), compact)
                        Spacer(Modifier.height(s.dp(16)))
                    }
                    Column(Modifier.fillMaxWidth().padding(start = start, end = side)) {
                        Text(heroEyebrow(focused, ui.host, ui.options.showPlaytime), style = t.eyebrow, color = NebulaColors.accentText)
                        Spacer(Modifier.height(s.dp(8)))
                        GameTitle(focused, maxHeight = s.dp(72), small = true)
                        val meta = focused.metaLine()
                        if (meta.isNotBlank()) {
                            Spacer(Modifier.height(s.dp(8)))
                            Text(meta, style = t.secondary, color = NebulaColors.textSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        Spacer(Modifier.height(s.dp(14)))
                        Row(horizontalArrangement = Arrangement.spacedBy(s.dp(10)), verticalAlignment = Alignment.CenterVertically) {
                            NebulaButton(
                                text = HostGating.playAction(focused, ui.host).label, sublabel = modeLabel(ctx, ui.focusedMode, ui.settings, short = compact), icon = Icons.Rounded.PlayArrow,
                                onClick = { onPlay(focused) }, modifier = Modifier.weight(1f),
                            )
                            NebulaButton(text = "Details", style = ButtonStyle.Secondary, onClick = { onDetails(focused) })
                            FavouriteButton(focused.id in ui.favouriteIds, { onToggleFavourite(focused) })
                        }
                    }
                }
            }
        }
        val tile: @Composable (Game) -> Unit = { g ->
            GridTile(g, g.id == focused.id, g.id in ui.favouriteIds,
                onClick = { if (g.id == focused.id) onDetails(g) else onFocus(g) },
                onToggleFavourite = { onToggleFavourite(g) }, onDetails = { onDetails(g) })
        }
        // Pinned games get their own section on top, in pin order; the library below skips them.
        if (ui.favourites.isNotEmpty()) {
            item(span = { GridItemSpan(maxLineSpan) }) {
                SectionTitle("Favourites · ${ui.favourites.size}", Modifier.padding(top = s.dp(12)))
            }
            items(ui.favourites, key = { "fav-" + it.id }) { tile(it) }
        }
        val rest = if (ui.favourites.isEmpty()) ui.games else ui.games.filter { it.id !in ui.favouriteIds }
        item(span = { GridItemSpan(maxLineSpan) }) {
            SectionTitle(
                if (ui.favourites.isEmpty()) "Library · ${ui.games.size} on ${ui.host?.name ?: "PC"}" else "All games · ${rest.size}",
                Modifier.padding(top = s.dp(12)),
            )
        }
        items(rest, key = { it.id }) { tile(it) }
    }
}

@Composable
private fun GridTile(g: Game, selected: Boolean, favourite: Boolean, onClick: () -> Unit, onToggleFavourite: () -> Unit, onDetails: () -> Unit) {
    val s = Nebula.scale
    val shape = RoundedCornerShape(s.dp(10))
    var menu by remember { mutableStateOf(false) }
    Column {
        Box(
            Modifier
                .fillMaxWidth()
                .aspectRatio(2f / 3f)
                .nebulaClickable(shape, onClick, focusScale = 1.04f, onLongClick = { menu = true })
                .then(if (selected) Modifier.border(2.dp, NebulaColors.accentText, shape) else Modifier.border(1.dp, NebulaColors.border, shape)),
        ) {
            ArtImage(g.art.poster, g.name, g.name, Modifier.fillMaxSize(), fallbackIcon = if (g.kind == GameKind.DESKTOP) Icons.Outlined.DesktopWindows else null)
            if (favourite) FavouriteBadge(Modifier.align(Alignment.TopEnd))
            GameCardMenu(menu, favourite, { menu = false }, onToggleFavourite, onDetails)
        }
        Spacer(Modifier.height(s.dp(6)))
        Text(g.name, style = Nebula.type.label, color = NebulaColors.textSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
internal fun EmptyLibrary(host: Host?, nav: Navigator) {
    if (host != null && !host.status.answers) {
        // The same instance LibraryScreen draws the wake overlay for.
        val container = LocalContext.current.container
        val vm = viewModel(key = "host-actions-library-${host.id}") { io.github.f_e_n_y_x.nebula.ui.HostActionsViewModel(container, host.id, null) }
        return HostUnreachable(host, vm, "Its games show up here once it answers.", "Choose another PC") { nav.top(Route.Hosts) }
    }
    val s = Nebula.scale
    Column(
        Modifier.fillMaxSize().background(NebulaColors.bg).statusBarsPadding().padding(s.dp(32)),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text("No games on ${host?.name ?: "this PC"} yet", style = Nebula.type.title, color = NebulaColors.text)
        Spacer(Modifier.height(s.dp(10)))
        Text(
            "Add games in Nova on the PC (Library → Add games), or pick another PC.",
            style = Nebula.type.body, color = NebulaColors.textSecondary,
        )
        Spacer(Modifier.height(s.dp(24)))
        NebulaButton("Choose a PC", onClick = { nav.top(Route.Hosts) }, style = ButtonStyle.Secondary)
    }
}

/** The host answered its last poll (Ready or Streaming). */
internal val io.github.f_e_n_y_x.nebula.domain.model.HostStatus.answers
    get() = this == io.github.f_e_n_y_x.nebula.domain.model.HostStatus.ONLINE || this == io.github.f_e_n_y_x.nebula.domain.model.HostStatus.STREAMING

/** Crop focus for hero art: a little right of centre and above the middle, where faces usually are. */
internal val HeroFocus = BiasAlignment(0.35f, -0.35f)

/** Lets a grid item draw past the grid's side padding (full-bleed headers). */
private fun Modifier.bleed(start: Dp, end: Dp) = layout { measurable, constraints ->
    val s = start.roundToPx()
    val e = end.roundToPx()
    val width = constraints.maxWidth + s + e
    val placeable = measurable.measure(constraints.copy(minWidth = width, maxWidth = width))
    layout(constraints.maxWidth, placeable.height) { placeable.place(-s, 0) }
}
