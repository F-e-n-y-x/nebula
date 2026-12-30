package io.github.f_e_n_y_x.nebula.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Dns
import androidx.compose.material.icons.outlined.SportsEsports
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.CompositionLocalProvider
import androidx.activity.compose.BackHandler
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.SnapshotStateList
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.navigation3.rememberViewModelStoreNavEntryDecorator
import androidx.navigation3.runtime.entryProvider
import androidx.navigation3.runtime.rememberSaveableStateHolderNavEntryDecorator
import androidx.navigation3.ui.NavDisplay
import io.github.f_e_n_y_x.nebula.AppContainer
import io.github.f_e_n_y_x.nebula.domain.model.DisplayMode
import io.github.f_e_n_y_x.nebula.domain.model.Host
import io.github.f_e_n_y_x.nebula.ui.components.NebulaStar
import io.github.f_e_n_y_x.nebula.ui.components.nebulaClickable
import io.github.f_e_n_y_x.nebula.controls.ui.ControlsEditorScreen
import io.github.f_e_n_y_x.nebula.ui.screens.DetailsScreen
import io.github.f_e_n_y_x.nebula.ui.screens.HostsScreen
import io.github.f_e_n_y_x.nebula.ui.screens.LibraryScreen
import io.github.f_e_n_y_x.nebula.ui.screens.OnboardingScreen
import io.github.f_e_n_y_x.nebula.ui.screens.PairScreen
import io.github.f_e_n_y_x.nebula.ui.screens.SettingsScreen
import io.github.f_e_n_y_x.nebula.ui.screens.StreamScreen
import io.github.f_e_n_y_x.nebula.ui.theme.Nebula
import io.github.f_e_n_y_x.nebula.ui.theme.NebulaColors
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.first
import io.github.f_e_n_y_x.nebula.domain.HomeLayout
import io.github.f_e_n_y_x.nebula.domain.HomeStyle
import io.github.f_e_n_y_x.nebula.domain.ResolveHomeLayout
import io.github.f_e_n_y_x.nebula.ui.tv.TvDetailsScreen

sealed interface Route {
    data object Onboarding : Route
    data object Hosts : Route
    data class Pair(val hostId: String) : Route
    data class Library(val hostId: String) : Route
    data class Details(val hostId: String, val gameId: String) : Route
    /** [launch] tells a fresh start of the same game apart from the screen of a stream that ended. */
    data class Stream(val hostId: String, val gameId: String, val mode: DisplayMode, val launch: Int = 0) : Route
    /** [section] opens one settings section directly (its enum name, e.g. "Library"). */
    data class Settings(val section: String? = null) : Route
    /** The on-screen controls editor over a preview; with a game, it can assign a profile to it. */
    data class ControlsEditor(val hostId: String? = null, val gameId: String? = null) : Route
}

/**
 * Navigation actions shared by every screen.
 *
 * [pairedHostIds] is read live (the last used PC first), so a PC paired mid-session becomes the
 * Library tab's target and Back's home at once, not only after the next app start.
 */
class Navigator(
    private val stack: SnapshotStateList<Route>,
    private val pairedHostIds: () -> List<String> = { emptyList() },
) {
    val current: Route get() = stack.last()

    /** Opens [r]. A stream never opens over another stream (a double tap on Play, a second Resume). */
    fun push(r: Route) {
        if (r is Route.Stream && stack.any { it is Route.Stream }) return
        stack.add(r)
    }

    /** Starts the stream on top again on a fresh screen (Reconnect, resume after the app was away). */
    fun restartStream() {
        val s = stack.last() as? Route.Stream ?: return
        stack[stack.lastIndex] = s.copy(launch = s.launch + 1)
    }

    /** Opens a game's details; from the tablet list pane it swaps the game shown instead of stacking pages. */
    fun showDetails(hostId: String, gameId: String) {
        val r = Route.Details(hostId, gameId)
        if (stack.last() is Route.Details) stack[stack.lastIndex] = r else stack.add(r)
    }

    /** Replaces the whole stack (a validated play link builds Library → Details → Stream). */
    fun reset(routes: List<Route>) {
        stack.clear()
        stack.addAll(routes)
    }

    /**
     * Pops one screen. At the root of Hosts or Settings it returns to the home section (the
     * library, or Hosts before any PC is paired), like a real app's tabs. Returns false only at
     * home, where Back should leave the app. Back from a finished pairing opens that PC's library:
     * setup is done, so it does what "Open library" does.
     */
    fun back(): Boolean {
        val cur = stack.last()
        if (cur is Route.Pair && cur.hostId in pairedHostIds()) { top(Route.Library(cur.hostId)); return true }
        if (stack.size > 1) { stack.removeAt(stack.lastIndex); return true }
        if (isAtHome) return false
        top(home)
        return true
    }

    /** Switch top-level section (rail / bottom bar): reset to just that section. */
    fun top(r: Route) { stack.clear(); stack.add(r) }

    /** The library shown last this session. Only used while its PC is still paired. */
    var lastLibrary: Route.Library? = null

    /** The Library tab and Back's home: the last library, else the preferred paired PC's, else Hosts. */
    val home: Route get() {
        val paired = pairedHostIds()
        return lastLibrary?.takeIf { it.hostId in paired } ?: paired.firstOrNull()?.let { Route.Library(it) } ?: Route.Hosts
    }
    val isAtHome: Boolean get() = stack.size == 1 && (stack[0] == home || stack[0] == Route.Onboarding)
}

/** Width of the nav rail drawn over the screen; the library draws its hero underneath it. */
val LocalRailInset = staticCompositionLocalOf { 0.dp }

private enum class Section(val label: String, val icon: ImageVector) {
    Library("Library", Icons.Outlined.SportsEsports),
    Hosts("PCs", Icons.Outlined.Dns),
    Settings("Settings", Icons.Outlined.Tune),
}

@Composable
fun NebulaApp(container: AppContainer, startOverride: String? = null, playLinks: Channel<String>? = null) {
    var start by remember { mutableStateOf<Route?>(null) }
    val context = androidx.compose.ui.platform.LocalContext.current
    var startPaired by remember { mutableStateOf(emptyList<String>()) }
    // Paired PCs, the last used first. Live: pairing during first-run setup must update the tabs.
    val livePaired by remember(container) {
        combine(container.hosts.observeHosts(), container.prefs.lastHostId) { hosts, last -> pairedFirstLast(hosts, last) }
    }.collectAsState(initial = null)
    LaunchedEffect(Unit) {
        if (io.github.f_e_n_y_x.nebula.BuildConfig.DEBUG && startOverride == "firstrun") container.demoFirstRun()
        startPaired = pairedFirstLast(container.hosts.observeHosts().first(), container.prefs.lastHostId.first())
        // Debug QA: "asleep:<screen>" starts with the demo PC asleep; "offline:<screen>" also without its saved game list.
        val spec = startOverride?.takeIf { io.github.f_e_n_y_x.nebula.BuildConfig.DEBUG && (it.startsWith("asleep:") || it.startsWith("offline:")) }
            ?.also { container.debugPutDemoHostToSleep(noSavedList = it.startsWith("offline:")) }?.substringAfter(':') ?: startOverride
        start = debugStart(debugLauncherSetup(context, container, spec, playLinks)) ?: startPaired.firstOrNull()?.let { Route.Library(it) } ?: Route.Onboarding
    }
    val initial = start
    if (initial == null) {
        Box(Modifier.fillMaxSize().background(NebulaColors.bg))
        return
    }
    val stack = remember { mutableStateListOf(initial) }
    val paired = rememberUpdatedState(livePaired ?: startPaired)
    val nav = remember { Navigator(stack) { paired.value } }
    (stack.lastOrNull { it is Route.Library } as? Route.Library)?.let { nav.lastLibrary = it }

    // Resume from the "game running on your PC" notification: the library, then the stream on top.
    val resume by container.nowPlaying.pendingResume.collectAsState()
    LaunchedEffect(resume) {
        val t = resume ?: return@LaunchedEffect
        container.nowPlaying.consumeResume()
        if (t.hostId !in paired.value) return@LaunchedEffect
        val current = stack.lastOrNull()
        if (current is Route.Stream && current.hostId == t.hostId && current.gameId == t.gameId) {
            // Still connected (kept in the background): just come back to it. Ended: start it again.
            if (!container.stream.isActive) nav.restartStream()
            return@LaunchedEffect
        }
        val mode = t.mode ?: kotlinx.coroutines.withTimeoutOrNull(5_000) {
            container.library.observeGames(t.hostId).first().firstOrNull { it.id == t.gameId }?.let { container.resolvePlayMode(it).first() }
        } ?: container.prefs.streamSettings.first().defaultMode
        nav.top(Route.Library(t.hostId))
        nav.push(Route.Stream(t.hostId, t.gameId, mode))
    }

    val route = stack.last()
    val form = Nebula.form
    val homeStyle by container.launcher.homeStyle.collectAsState(initial = HomeStyle.SPOTLIGHT)
    val homeLayout = ResolveHomeLayout(homeStyle, form.isTv, form.isLandscape)
    val split = LibraryListDetailSceneStrategy.shouldSplit(form)
    // Library | Details side by side (tablet): the rail stays, with Library selected.
    val twoPane = split && route is Route.Details && stack.getOrNull(stack.lastIndex - 1) is Route.Library
    val section = if (twoPane) Section.Library else when (route) {
        is Route.Library -> Section.Library
        Route.Hosts -> Section.Hosts
        is Route.Settings -> Section.Settings
        else -> null
    }
    // The TV Spotlight home has its own header (Hosts, Settings), like the NebA TV design.
    val showChrome = section != null && !(route is Route.Library && homeLayout == HomeLayout.TV_SPOTLIGHT)

    // Every stream opened, from the app or a play link, becomes the newest recent game.
    LaunchedEffect(route) {
        if (route is Route.Stream) container.quick.onStreamOpened(route.hostId, route.gameId, route.mode)
    }

    // Back at a section root goes home; NavDisplay handles the pops above that. Registered first,
    // so screen-level handlers (stream overlay, settings drill-down) take priority.
    BackHandler(enabled = stack.size == 1 && !nav.isAtHome) { nav.back() }

    val content: @Composable () -> Unit = {
        NavDisplay(
            backStack = stack,
            onBack = { nav.back() },
            entryDecorators = listOf(rememberSaveableStateHolderNavEntryDecorator(), rememberViewModelStoreNavEntryDecorator()),
            sceneStrategies = listOf(remember(split) { LibraryListDetailSceneStrategy(split) }),
            entryProvider = entryProvider {
                entry<Route.Onboarding> { OnboardingScreen(container, nav) }
                entry<Route.Hosts> { HostsScreen(container, nav) }
                entry<Route.Pair> { PairScreen(container, nav, it.hostId) }
                entry<Route.Library>(metadata = { LibraryPanes.list() }) { LibraryScreen(container, nav, it.hostId, homeLayout) }
                entry<Route.Details>(metadata = { LibraryPanes.detail(it.gameId) }) {
                    if (form.isTv) TvDetailsScreen(container, nav, it.hostId, it.gameId) else DetailsScreen(container, nav, it.hostId, it.gameId)
                }
                entry<Route.Stream> { StreamScreen(container, nav, it.hostId, it.gameId, it.mode) }
                entry<Route.Settings> { SettingsScreen(container, nav, it.section) }
                entry<Route.ControlsEditor> { ControlsEditorScreen(container, nav, it.hostId, it.gameId) }
            },
        )
    }

    val go: (Section) -> Unit = { s ->
        when (s) {
            Section.Library -> nav.top(nav.home)
            Section.Hosts -> nav.top(Route.Hosts)
            Section.Settings -> nav.top(Route.Settings())
        }
    }

    // One layout tree for every route so NavDisplay keeps its state when the chrome changes.
    val rail = showChrome && form.useRail
    // Spotlight's hero runs full-bleed under the rail; Shelf and the tablet list pane sit beside a solid rail.
    val overlayRail = rail && section == Section.Library && route is Route.Library && !homeLayout.isShelf
    val railWidth = Nebula.scale.dp(RAIL_WIDTH)
    Box(Modifier.fillMaxSize().background(NebulaColors.bg)) {
        Column(Modifier.fillMaxSize()) {
            Box(Modifier.weight(1f).fillMaxWidth().padding(start = if (rail && !overlayRail) railWidth else 0.dp)) {
                CompositionLocalProvider(LocalRailInset provides if (overlayRail) railWidth else 0.dp) { content() }
            }
            if (showChrome && !rail) NebulaBottomBar(section!!, go)
        }
        if (rail) NebulaRail(section!!, go, transparent = overlayRail)
        io.github.f_e_n_y_x.nebula.controls.ui.LayoutLinkHost()
        // Last, so its wake overlay draws over every screen.
        PlayLinkHandler(container, nav, playLinks)
    }
}

private fun pairedFirstLast(hosts: List<Host>, lastHostId: String?): List<String> =
    hosts.filter { it.paired }.sortedByDescending { it.id == lastHostId }.map { it.id }

/** Debug QA hand-offs from [debugStart] to the screen it opens. */
object DebugStart {
    /** Debug QA (`--ei corners 100`): rounded corners of this radius, which an emulator doesn't have. */
    @Volatile var cornerRadius: Int = 0

    /** `gamesettings:<game>`: the details page opens with Game settings showing. */
    @Volatile var openGameSettingsFor: String? = null

    /** True once for the game [debugStart] asked to show Game settings for. */
    fun takeGameSettings(gameId: String): Boolean {
        if (openGameSettingsFor != gameId) return false
        openGameSettingsFor = null
        return true
    }
}

/** Debug builds only: `adb shell am start ... --es start details:gta5` opens a screen directly (QA screenshots). */
private fun debugStart(spec: String?): Route? {
    if (!io.github.f_e_n_y_x.nebula.BuildConfig.DEBUG || spec.isNullOrBlank()) return null
    val host = io.github.f_e_n_y_x.nebula.data.demo.DemoHost.HOST_ID
    val (name, arg) = spec.split(':', limit = 2).let { it[0] to it.getOrNull(1) }
    return when (name) {
        "onboarding", "firstrun" -> Route.Onboarding
        "hosts" -> Route.Hosts
        "pair" -> Route.Pair(arg ?: "demo-deck")
        "library" -> Route.Library(host)
        "details" -> Route.Details(host, arg ?: "gta5")
        "gamesettings" -> Route.Details(host, arg ?: "gta5").also { DebugStart.openGameSettingsFor = arg ?: "gta5" }
        "stream" -> Route.Stream(host, arg ?: "gta5", DisplayMode.VIRTUAL)
        "mirror" -> Route.Stream(host, arg ?: "gta5", DisplayMode.MIRROR)
        "streamfail" -> Route.Stream(host, arg ?: "gta5", DisplayMode.VIRTUAL).also {
            io.github.f_e_n_y_x.nebula.data.demo.DemoHost.failNextStream =
                "This session was started by another device. End it on that device or the PC. (Error code: 470)"
        }
        "streamdrop" -> Route.Stream(host, arg ?: "gta5", DisplayMode.VIRTUAL).also { io.github.f_e_n_y_x.nebula.data.demo.DemoHost.dropNextStream = true }
        "settings" -> Route.Settings(arg)
        "controls" -> if (arg == null) Route.ControlsEditor() else Route.ControlsEditor(host, arg)
        else -> null
    }
}

private const val RAIL_WIDTH = 88

@Composable
private fun NebulaRail(selected: Section, onSelect: (Section) -> Unit, transparent: Boolean) {
    val s = Nebula.scale
    Column(
        Modifier
            .fillMaxHeight()
            .width(s.dp(RAIL_WIDTH))
            .background(if (transparent) Color.Transparent else NebulaColors.bg)
            .statusBarsPadding()
            .navigationBarsPadding()
            .padding(vertical = s.dp(20)),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        NebulaStar(Modifier.size(s.dp(30)))
        Spacer(Modifier.height(s.dp(28)))
        Section.entries.forEach { sec ->
            RailItem(sec, sec == selected) { onSelect(sec) }
            Spacer(Modifier.height(s.dp(8)))
        }
    }
}

@Composable
private fun RailItem(section: Section, selected: Boolean, onClick: () -> Unit) {
    val s = Nebula.scale
    val shape = RoundedCornerShape(s.dp(14))
    Column(
        Modifier
            .width(s.dp(72))
            .semantics { this.selected = selected; contentDescription = section.label }
            .nebulaClickable(shape, onClick, role = Role.Tab)
            .background(if (selected) NebulaColors.accentTint else Color.Transparent, shape)
            .padding(vertical = s.dp(10)),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Icon(section.icon, null, tint = if (selected) NebulaColors.accentText else NebulaColors.textSecondary, modifier = Modifier.size(s.dp(24)))
        Spacer(Modifier.height(s.dp(4)))
        Text(section.label, style = Nebula.type.label, color = if (selected) NebulaColors.text else NebulaColors.textMuted)
    }
}

@Composable
private fun NebulaBottomBar(selected: Section, onSelect: (Section) -> Unit) {
    val s = Nebula.scale
    Row(
        Modifier
            .fillMaxWidth()
            .background(NebulaColors.bg)
            .navigationBarsPadding()
            .padding(horizontal = s.dp(12), vertical = s.dp(8)),
        horizontalArrangement = androidx.compose.foundation.layout.Arrangement.SpaceEvenly,
    ) {
        Section.entries.forEach { sec ->
            val on = sec == selected
            val shape = RoundedCornerShape(s.dp(16))
            Column(
                Modifier
                    .weight(1f)
                    .semantics { this.selected = on }
                    .nebulaClickable(shape, { onSelect(sec) }, role = Role.Tab)
                    .padding(vertical = s.dp(6)),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Box(
                    Modifier
                        .background(if (on) NebulaColors.accentTint else Color.Transparent, RoundedCornerShape(50))
                        .padding(horizontal = s.dp(18), vertical = s.dp(4)),
                ) {
                    Icon(sec.icon, null, tint = if (on) NebulaColors.accentText else NebulaColors.textSecondary, modifier = Modifier.size(s.dp(22)))
                }
                Spacer(Modifier.height(4.dp))
                Text(sec.label, style = Nebula.type.label, color = if (on) NebulaColors.text else NebulaColors.textMuted)
            }
        }
    }
}
