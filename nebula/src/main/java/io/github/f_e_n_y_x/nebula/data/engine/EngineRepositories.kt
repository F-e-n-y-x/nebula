package io.github.f_e_n_y_x.nebula.data.engine

import android.app.Activity
import android.view.SurfaceHolder
import io.github.f_e_n_y_x.nebula.data.PreferencesStore
import io.github.f_e_n_y_x.nebula.domain.ArtworkRepository
import io.github.f_e_n_y_x.nebula.domain.HostGating
import io.github.f_e_n_y_x.nebula.domain.HostRepository
import io.github.f_e_n_y_x.nebula.domain.model.ClipboardMode
import io.github.f_e_n_y_x.nebula.domain.model.ClipboardSendResult
import io.github.f_e_n_y_x.nebula.domain.model.Gate
import io.github.f_e_n_y_x.nebula.domain.model.HostCommand
import io.github.f_e_n_y_x.nebula.domain.model.HostCommands
import io.github.f_e_n_y_x.nebula.domain.model.StreamLink
import io.github.fenyx.nebula.engine.ClipboardSend
import io.github.fenyx.nebula.engine.ClipboardSync
import io.github.fenyx.nebula.engine.HostRefusedException
import io.github.fenyx.nebula.engine.HostCommand as EngineHostCommand
import io.github.f_e_n_y_x.nebula.domain.LibraryRepository
import io.github.f_e_n_y_x.nebula.domain.PreferencesRepository
import io.github.f_e_n_y_x.nebula.domain.StreamRepository
import io.github.f_e_n_y_x.nebula.domain.StreamTarget
import io.github.f_e_n_y_x.nebula.domain.model.DisplayMode
import io.github.f_e_n_y_x.nebula.domain.model.Game
import io.github.f_e_n_y_x.nebula.domain.model.GameArt
import io.github.f_e_n_y_x.nebula.domain.model.GameDetails
import io.github.f_e_n_y_x.nebula.domain.model.GameKind
import io.github.f_e_n_y_x.nebula.domain.model.Host
import io.github.f_e_n_y_x.nebula.domain.model.HostStatus
import io.github.f_e_n_y_x.nebula.domain.model.LastSession
import io.github.f_e_n_y_x.nebula.domain.model.PairingAs
import io.github.f_e_n_y_x.nebula.domain.model.PairingState
import io.github.f_e_n_y_x.nebula.domain.model.RemoteCursor
import io.github.f_e_n_y_x.nebula.domain.model.RemoteCursorImage
import io.github.f_e_n_y_x.nebula.domain.model.RemoteCursorMode
import io.github.f_e_n_y_x.nebula.domain.model.Resolution
import io.github.f_e_n_y_x.nebula.domain.model.StreamSettings
import io.github.f_e_n_y_x.nebula.domain.model.StreamState
import io.github.f_e_n_y_x.nebula.domain.model.StreamStats
import io.github.f_e_n_y_x.nebula.domain.model.VideoCodec
import io.github.f_e_n_y_x.nebula.domain.model.VideoMode
import io.github.f_e_n_y_x.nebula.domain.model.AbrInfo
import io.github.f_e_n_y_x.nebula.domain.model.AbrSource
import io.github.f_e_n_y_x.nebula.domain.model.ConnectionReport
import io.github.f_e_n_y_x.nebula.domain.model.ConnectionTestError
import io.github.f_e_n_y_x.nebula.domain.model.LinkQuality
import io.github.f_e_n_y_x.nebula.domain.model.SuggestedSettings
import io.github.fenyx.nebula.engine.AbrMode
import io.github.fenyx.nebula.engine.AbrState
import io.github.fenyx.nebula.engine.ArtKind
import io.github.fenyx.nebula.engine.ConnectionQuality
import io.github.fenyx.nebula.engine.ConnectionTestException
import io.github.fenyx.nebula.engine.ConnectionTestFailure
import io.github.fenyx.nebula.engine.ConnectionTestResult
import io.github.fenyx.nebula.engine.DisplaySpec
import io.github.fenyx.nebula.engine.CodecPreference
import io.github.fenyx.nebula.engine.HostCursorState
import io.github.fenyx.nebula.engine.LocalCursorStatus
import io.github.fenyx.nebula.engine.HostApp
import io.github.fenyx.nebula.engine.AddressCheck
import io.github.fenyx.nebula.engine.AddressEdit
import io.github.fenyx.nebula.engine.AddressNetwork
import io.github.fenyx.nebula.engine.OtherHostException
import io.github.fenyx.nebula.engine.internal.parseHostAddress
import io.github.f_e_n_y_x.nebula.domain.model.PcAddress
import io.github.f_e_n_y_x.nebula.domain.model.PcAddressCheck
import io.github.f_e_n_y_x.nebula.domain.model.PcNetwork
import io.github.fenyx.nebula.engine.HostState
import io.github.fenyx.nebula.engine.InputBridge
import io.github.fenyx.nebula.engine.NebulaEngine
import io.github.fenyx.nebula.engine.NovaDisplayMode
import io.github.fenyx.nebula.engine.PairingFailure
import io.github.fenyx.nebula.engine.StreamEndReason
import io.github.fenyx.nebula.engine.StreamListener
import io.github.fenyx.nebula.engine.StreamRequest
import io.github.fenyx.nebula.engine.StreamSession
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.ProducerScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt
import io.github.fenyx.nebula.engine.Host as EngineHost
import io.github.fenyx.nebula.engine.PairingState as EnginePairing
import io.github.fenyx.nebula.engine.StreamStats as EngineStats

/** The video target the stream screen hands to [EngineStreamRepository]. */
class SurfaceStreamTarget(val activity: Activity, val holder: SurfaceHolder) : StreamTarget

/** This device's screen for connection-test suggestions: width, height and highest refresh rate. */
typealias DeviceDisplay = () -> Triple<Int, Int, Int>

private fun DeviceDisplay.spec() = invoke().let { (w, h, fps) -> DisplaySpec(w, h, fps) }

class EngineHostRepository(private val engine: NebulaEngine, private val display: DeviceDisplay = { Triple(1920, 1080, 60) }) : HostRepository {
    override fun observeHosts(): Flow<List<Host>> = engine.hosts.map { list -> list.map { it.toDomain() } }

    override suspend fun discover() {
        engine.startDiscovery()
        coroutineScope { engine.hostList.map { h -> async { runCatching { engine.refresh(h.id) } } }.awaitAll() }
    }

    override suspend fun addManual(address: String): Result<Host> =
        runCatching { engine.addHostManually(address.trim()).toDomain() }
            .recoverCatching {
                throw IllegalStateException(
                    when (it) {
                        is IllegalArgumentException -> NOT_AN_ADDRESS
                        is OtherHostException -> "That PC says it's one you already paired, but it can't prove it. If you set it up again, remove it from this list and pair again."
                        else -> if (isWebPort(address)) WEB_PORT else "No PC answered at ${address.trim()}."
                    },
                )
            }

    override suspend fun editAddress(hostId: String, old: String?, new: String?): Result<Unit> {
        if (new != null && isWebPort(new)) return Result.failure(IllegalArgumentException(WEB_PORT))
        return addressEditResult(engine.editAddress(hostId, old, new))
    }

    override suspend fun checkAddress(hostId: String, address: String): PcAddressCheck = when (engine.checkAddress(hostId, address)) {
        AddressCheck.ANSWERS -> PcAddressCheck.ANSWERS
        AddressCheck.NO_ANSWER -> PcAddressCheck.NO_ANSWER
        AddressCheck.OTHER_HOST -> PcAddressCheck.OTHER_PC
    }

    override fun pair(hostId: String): Flow<PairingState> {
        var pin: String? = null
        return engine.pair(hostId).map { st ->
            when (st) {
                is EnginePairing.GeneratingPin -> PairingState.ShowPin(st.pin).also { pin = st.pin }
                EnginePairing.WaitingForHost -> pin?.let { PairingState.ShowPin(it) } ?: PairingState.Connecting
                EnginePairing.Paired -> PairingState.Paired
                is EnginePairing.Failed -> PairingState.Failed(
                    when (st.reason) {
                        PairingFailure.WRONG_PIN -> "The PIN didn't match. Try again and enter the new PIN."
                        PairingFailure.HOST_BUSY -> "The PC is streaming to another device. End that stream first."
                        PairingFailure.ALREADY_IN_PROGRESS -> "The PC is already pairing with another device."
                        PairingFailure.UNREACHABLE -> "The PC isn't answering. Check that it's on, awake and on the same network as this device, then try again."
                        PairingFailure.UNKNOWN_HOST -> "This PC is no longer in the list."
                        PairingFailure.FAILED -> st.message ?: "Pairing failed."
                    },
                )
            }
        }.catch { emit(PairingState.Failed(it.message ?: "Pairing failed.")) }
    }

    override suspend fun wake(hostId: String): Result<Unit> = when {
        engine.wake(hostId) -> Result.success(Unit)
        engine.hostList.firstOrNull { it.id == hostId }?.macAddress.isNullOrEmpty() ->
            Result.failure(IllegalStateException("This PC hasn't shared a network address for Wake-on-LAN yet."))
        else -> Result.failure(IllegalStateException("Couldn't send the wake-up signal. Check that this device is connected to the PC's network."))
    }

    override suspend fun remove(hostId: String): Result<Unit> = runCatching { engine.forget(hostId) }

    override fun observeRemoved(): Flow<List<String>> = engine.removedNearby.map { l -> l.map { it.name } }

    override suspend fun restoreRemoved() = engine.restoreRemoved()

    override suspend fun refresh(hostId: String): Host? = runCatching { engine.refresh(hostId)?.toDomain() }.getOrNull()

    override suspend fun sendReport(hostId: String, json: String): Boolean = engine.sendReport(hostId, json)

    override suspend fun sleep(hostId: String): Result<Unit> =
        runCatching { engine.sleepHost(hostId) }.recoverCatching { throw IllegalStateException(hostActionMessage(it, sleep = true)) }

    override suspend fun running(hostId: String): Result<io.github.f_e_n_y_x.nebula.domain.model.RunningGame?> =
        runCatching {
            engine.running(hostId)?.let { r ->
                io.github.f_e_n_y_x.nebula.domain.model.RunningGame(
                    gameId = r.appId, name = r.name, sinceEpochS = r.sinceEpochS,
                    display = when (r.display) {
                        NovaDisplayMode.VIRTUAL -> DisplayMode.VIRTUAL
                        NovaDisplayMode.MIRROR -> DisplayMode.MIRROR
                        null -> null
                    },
                    connectedClients = r.connectedClients,
                    tracked = r.tracked,
                    displayError = r.displayError,
                )
            }
        }.recoverCatching { throw IllegalStateException(if (it is java.io.IOException) "Couldn't reach the PC." else it.message ?: "Couldn't ask the PC.") }

    override suspend fun quitApp(hostId: String): Result<Unit> =
        runCatching { engine.quitApp(hostId) }.recoverCatching { throw io.github.f_e_n_y_x.nebula.domain.QuitFailure(
                quitMessage(it),
                unreachable = it is java.io.IOException && it !is HostRefusedException && it !is com.limelight.nvstream.http.HostHttpResponseException,
            ) }

    override suspend fun commands(hostId: String, gameId: String?): HostCommands = withContext(Dispatchers.IO) {
        val host = engine.hostList.firstOrNull { it.id == hostId }?.toDomain() ?: return@withContext HostCommands.None
        val listed = if (host.features.commands == Gate.AVAILABLE) runCatching { engine.hostCommands(hostId) }.getOrNull() else null
        val global = listed?.commands.orEmpty()
        // A game's SuperCmds are its own commands followed by the host-wide ones; the Nova list says which is which.
        val app = gameId?.let { id -> engine.fetchApps(hostId)?.firstOrNull { it.id == id } }
        val byId = global.associateBy { it.id }
        val forApp = app?.commands.orEmpty().map { c -> (byId[c.id] ?: c.copy(appNovaId = app?.novaId ?: "app")).toDomain() }
        val visible = HostGating.visibleCommands(host, global.filter { it.appNovaId == null }.map { it.toDomain() }, forApp)
        if (listed?.allowed == false) visible.copy(notAllowed = true) else visible
    }

    override suspend fun runCommand(hostId: String, commandId: String): Result<Unit> =
        runCatching { engine.runHostCommand(hostId, commandId) }.recoverCatching { throw IllegalStateException(hostActionMessage(it, sleep = false)) }

    override suspend fun gameProfile(hostId: String, gameId: String): Result<io.github.f_e_n_y_x.nebula.domain.HostGameProfile?> =
        runCatching { engine.appProfile(hostId, gameId)?.toDomain() }
            .recoverCatching { throw IllegalStateException("Couldn't read this game's settings from the PC: ${it.message ?: it.javaClass.simpleName}") }

    override suspend fun setGameProfile(hostId: String, gameId: String, change: io.github.f_e_n_y_x.nebula.domain.HostProfileChange): Result<io.github.f_e_n_y_x.nebula.domain.HostGameProfile> =
        runCatching { engine.setAppProfile(hostId, gameId, mapOf(change.key to change.value)).toDomain() }
            .recoverCatching {
                val reason = (it as? io.github.fenyx.nebula.engine.HostRefusedException)?.let { r ->
                    if (r.code == 403) "This device isn't allowed to change game settings. Allow \"Change game settings\" for it on the PC's Devices page." else r.message
                } ?: it.message
                throw IllegalStateException(reason ?: "The PC didn't save the change.")
            }

    override fun pairingAs(): PairingAs = engine.pairingIdentity().let { PairingAs(it.displayName, it.deviceName) }

    override fun setPairingDeviceName(name: String) = engine.setPairingDeviceName(name)
    override suspend fun testConnection(hostId: String, onProgress: (Float) -> Unit): Result<ConnectionReport> =
        runConnectionTest { engine.testConnection(hostId, display.spec(), onProgress) }

    override fun startWatching() = engine.startDiscovery()
    override fun stopWatching() = engine.stopDiscovery()
}

private fun io.github.fenyx.nebula.engine.HostAppProfile.toDomain() = io.github.f_e_n_y_x.nebula.domain.HostGameProfile(
    fpsCap = fpsCap, fsr = fsr, sharpening = vkbasalt, bitrateKbps = bitrateKbps,
    power = io.github.f_e_n_y_x.nebula.domain.HostPower.entries.firstOrNull { it.wire == power.wire } ?: io.github.f_e_n_y_x.nebula.domain.HostPower.DEFAULT,
    launchSettingsApply = applies, canEdit = canEdit, maxFpsCap = maxFpsCap, minBitrateKbps = minBitrateKbps, maxBitrateKbps = maxBitrateKbps,
)

private fun EngineHostCommand.toDomain() = HostCommand(
    id = id, name = name, confirm = confirm, appScoped = appNovaId != null, icon = icon, runnable = runnable, running = running,
)

/** Turns an engine failure into a sentence for a toast (phase-1 wire contract refusal codes). */
internal fun hostActionMessage(e: Throwable, sleep: Boolean): String = when (e) {
    is HostRefusedException -> when (e.code) {
        401, 403 -> "This device isn't allowed to ${if (sleep) "put the PC to sleep" else "run host commands"}. ${HostGating.PERMISSION_HINT}."
        409 -> if (sleep) "Another device is streaming from this PC, so it stays awake." else "That command is already running."
        404 -> if (sleep) "This PC can't be put to sleep from Nebula." else "The PC doesn't have that command right now (app commands need their game running)."
        503 -> "The PC refused: ${e.message}"
        else -> e.message ?: "The PC refused."
    }
    is java.io.IOException -> "Couldn't reach the PC."
    else -> e.message ?: "Something went wrong."
}

internal fun quitMessage(e: Throwable): String = when (e) {
    is HostRefusedException -> when (e.code) {
        401, 403 -> "This device isn't allowed to close games on the PC."
        599 -> "The PC tried, but the game is still running."
        else -> e.message ?: "The PC refused."
    }
    is java.io.IOException -> "Couldn't reach the PC. It may be asleep or off."
    else -> e.message ?: "Something went wrong."
}

private const val NOT_AN_ADDRESS = "That isn't a full address. Try one like 192.168.1.20 or pc.example.com."
private const val WEB_PORT = "Leave out :47990. That's the port of the PC's web page."

/** Pasting the address of Nova's or Sunshine's web page is the easy mistake; streaming uses another port. */
internal fun isWebPort(address: String) = parseHostAddress(address)?.port == 47990

internal fun addressEditResult(edit: AddressEdit): Result<Unit> = when (edit) {
    AddressEdit.SAVED -> Result.success(Unit)
    AddressEdit.INVALID -> Result.failure(IllegalArgumentException(NOT_AN_ADDRESS))
    AddressEdit.DUPLICATE -> Result.failure(IllegalArgumentException("This PC already has that address."))
    AddressEdit.LAST_ONE -> Result.failure(IllegalStateException("This is the PC's only address. Add another one first."))
    AddressEdit.UNKNOWN_HOST -> Result.failure(IllegalStateException("This PC is no longer in the list."))
}

internal fun AddressNetwork.toDomain() = when (this) {
    AddressNetwork.HOME -> PcNetwork.HOME
    AddressNetwork.TAILSCALE -> PcNetwork.TAILSCALE
    AddressNetwork.INTERNET -> PcNetwork.INTERNET
}

internal fun EngineHost.toDomain() = Host(
    id = id,
    name = name,
    address = (activeAddress ?: addresses.firstOrNull())?.address ?: "",
    status = when (state) {
        HostState.ONLINE -> if (runningAppId != null) HostStatus.STREAMING else HostStatus.ONLINE
        HostState.OFFLINE -> HostStatus.OFFLINE
        HostState.UNKNOWN -> HostStatus.UNKNOWN
    },
    paired = paired,
    isNova = isNova,
    version = novaCapabilities?.version?.let { "Nova $it" },
    novaFeatures = novaCapabilities?.features,
    runningGameId = runningAppId?.toString(),
    features = HostGating.features(paired, novaCapabilities?.features, novaCapabilities?.permissions),
    canWake = HostGating.canWake(paired, macAddress),
    addresses = addresses.map { PcAddress(it.text, it.network.toDomain(), inUse = state == HostState.ONLINE && it == activeAddress) },
)

class EngineLibraryRepository(private val engine: NebulaEngine) : LibraryRepository {
    override fun observeGames(hostId: String): Flow<List<Game>> =
        engine.apps(hostId).map { apps -> apps.map { it.toGame(hostId) } }.catch { emit(emptyList()) }

    override suspend fun details(hostId: String, gameId: String): GameDetails? {
        val d = engine.details(hostId, gameId) ?: return null
        return GameDetails(
            gameId = gameId,
            description = d.description,
            genres = d.genres,
            developer = d.developer,
            publisher = d.publisher,
            releaseDate = d.releaseDate,
            metacritic = d.metacritic,
            screenshots = d.screenshots.map { EngineArtFetcher.screenshotUri(hostId, it) },
            lastSession = d.lastSession?.takeIf { it.resolution != null }?.let {
                LastSession(it.device ?: "", it.resolution!!, it.fps ?: 0, it.codec ?: "")
            },
        )
    }
}

private fun HostApp.toGame(hostId: String): Game {
    fun art(kind: ArtKind) = if (kind == ArtKind.POSTER || kind in availableArt) EngineArtFetcher.artUri(hostId, id, kind) else null
    return Game(
        id = id,
        hostId = hostId,
        name = name,
        kind = if (isDesktop) GameKind.DESKTOP else GameKind.GAME,
        art = GameArt(poster = art(ArtKind.POSTER), hero = art(ArtKind.HERO), logo = art(ArtKind.LOGO), icon = art(ArtKind.ICON)),
        running = running,
        lastPlayedEpochS = lastPlayed,
        playtimeS = playtimeSeconds ?: 0,
        hostDefaultMode = when (modeDefault) {
            NovaDisplayMode.VIRTUAL -> DisplayMode.VIRTUAL
            NovaDisplayMode.MIRROR -> DisplayMode.MIRROR
            null -> null
        },
    )
}

/**
 * Stream settings live in the engine's (V+) preferences so both apps and every V+ option agree;
 * "match this device" and the default screen are Nebula-only and stay in [local].
 */
class EnginePreferencesRepository(
    private val engine: NebulaEngine,
    private val local: PreferencesStore,
    private val deviceResolution: () -> Pair<Int, Int>,
) : PreferencesRepository by local {
    private val changed = MutableStateFlow(0)

    override val streamSettings: Flow<StreamSettings> = combine(local.streamSettings, changed) { l, _ ->
        val r = engine.preferences.defaultRequest()
        l.copy(
            resolution = if (l.resolution == Resolution.Native) Resolution.Native else Resolution(r.width, r.height),
            fps = r.fps,
            bitrateKbps = r.bitrateKbps,
            codec = when (r.codec) {
                CodecPreference.AUTO -> VideoCodec.AUTO
                CodecPreference.H264 -> VideoCodec.H264
                CodecPreference.HEVC -> VideoCodec.HEVC
                CodecPreference.AV1 -> VideoCodec.AV1
            },
        )
    }.flowOn(Dispatchers.IO)

    override suspend fun updateStreamSettings(transform: (StreamSettings) -> StreamSettings) {
        val next = transform(streamSettings.first())
        local.updateStreamSettings { next }
        withContext(Dispatchers.IO) {
            val (w, h) = next.resolution.orDevice(deviceResolution)
            engine.preferences.save(
                engine.preferences.defaultRequest().copy(width = w, height = h, fps = next.fps, bitrateKbps = next.bitrateKbps, codec = next.codec.toEngine()),
            )
        }
        changed.value++
    }
}

private fun Resolution.orDevice(device: () -> Pair<Int, Int>) = if (width > 0 && height > 0) width to height else device()

private fun VideoCodec.toEngine() = when (this) {
    VideoCodec.AUTO -> CodecPreference.AUTO
    VideoCodec.H264 -> CodecPreference.H264
    VideoCodec.HEVC -> CodecPreference.HEVC
    VideoCodec.AV1 -> CodecPreference.AV1
}

class EngineArtworkRepository(private val engine: NebulaEngine) : ArtworkRepository {
    override suspend fun usedBytes(): Long = withContext(Dispatchers.IO) { engine.artCache.usedBytes() }
    override fun setLimit(bytes: Long) { engine.artCache.limitBytes = bytes }
    override suspend fun clear() = withContext(Dispatchers.IO) { engine.artCache.clear() }

    override suspend fun refreshHost(hostId: String) {
        withContext(Dispatchers.IO) { engine.artCache.clearHost(hostId) }
        engine.refresh(hostId)
    }

    override suspend fun refreshGame(hostId: String, gameId: String) =
        withContext(Dispatchers.IO) { engine.artCache.clearApp(hostId, gameId) }
}

class EngineStreamRepository(
    private val engine: NebulaEngine,
    private val deviceResolution: () -> Pair<Int, Int>,
    context: android.content.Context,
    private val display: DeviceDisplay = { deviceResolution().let { (w, h) -> Triple(w, h, 60) } },
) : StreamRepository {
    private val app = context.applicationContext
    private val legacy = io.github.f_e_n_y_x.nebula.settings.LegacyPrefs(app)
    @Volatile private var lookup: io.github.f_e_n_y_x.nebula.input.ControllerLookup? = null
    private var feedback: ControllerFeedback? = null
    private var motion: MotionForwarder? = null
    private var rotation: () -> Int = { 0 }

    private fun motionSettings() = io.github.f_e_n_y_x.nebula.settings.MotionSettings.read(legacy)
    private fun rumbleSettings() = io.github.f_e_n_y_x.nebula.settings.RumbleSettings.read(legacy.prefs.all)

    private val current = kotlinx.coroutines.flow.MutableStateFlow<StreamSession?>(null)
    private var session: StreamSession?
        get() = current.value
        set(value) { current.value = value }

    /** The stream [start] is running, so a live resolution change can swap its connection. */
    @Volatile
    private var run: Run? = null

    /** Input for the live stream, or null when nothing is connected. */
    val input: InputBridge? get() = session?.takeIf { it.isConnected }?.input

    override val remoteInput = io.github.f_e_n_y_x.nebula.input.BridgeInput { input }

    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    override val backgrounded: Flow<Boolean> = current.flatMapLatest { it?.backgrounded ?: kotlinx.coroutines.flow.flowOf(false) }

    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    override val link: Flow<StreamLink> = current.flatMapLatest { session ->
        val l = session?.takeIf { it.isLinkReady }?.link ?: return@flatMapLatest kotlinx.coroutines.flow.flowOf(StreamLink())
        combine(l.micSupported, l.micLive, l.micPausedInBackground, l.clipboard) { supported, live, paused, clip ->
            StreamLink(
                micEnabled = l.micEnabledInSettings,
                micSupported = supported,
                micLive = live,
                micPaused = paused,
                micWantedAtStart = l.micWantedAtStart(),
                clipboard = when (clip) {
                    ClipboardSync.OFF -> ClipboardMode.OFF
                    ClipboardSync.UNSUPPORTED -> ClipboardMode.UNSUPPORTED
                    ClipboardSync.NOT_ALLOWED -> ClipboardMode.NOT_ALLOWED
                    ClipboardSync.ACTIVE -> ClipboardMode.SYNCING
                },
            )
        }
    }

    override fun setMicLive(on: Boolean): Boolean = session?.takeIf { it.isLinkReady }?.link?.setMicLive(on) ?: false

    override fun sendClipboard(): ClipboardSendResult = when (session?.takeIf { it.isLinkReady }?.link?.sendClipboardNow()) {
        ClipboardSend.SENT -> ClipboardSendResult.SENT
        ClipboardSend.EMPTY -> ClipboardSendResult.EMPTY
        else -> ClipboardSendResult.NOT_SYNCING
    }

    override fun onWindowFocus(focused: Boolean) {
        session?.takeIf { it.isLinkReady }?.link?.onWindowFocusChanged(focused)
    }

    /** The local cursor setting; applied to every connection of the stream. Main thread. */
    private var localCursor = false

    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    override val cursor: Flow<RemoteCursor> = current.flatMapLatest { s ->
        s?.cursor?.map { it.toDomain() } ?: kotlinx.coroutines.flow.flowOf(RemoteCursor())
    }

    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    override val textField: Flow<io.github.f_e_n_y_x.nebula.domain.model.RemoteTextFocus?> = current.flatMapLatest { s ->
        s?.textField?.map { f -> f?.let { io.github.f_e_n_y_x.nebula.domain.model.RemoteTextFocus(it.activation, it.password, it.multiline, it.focusY) } }
            ?: kotlinx.coroutines.flow.flowOf(null)
    }

    override fun setLocalCursor(enabled: Boolean) {
        localCursor = enabled
        session?.setLocalCursor(enabled)
    }

    override fun reattach(target: StreamTarget) {
        val surface = target as? SurfaceStreamTarget ?: return
        // A live resolution switch waiting for its fresh surface takes it; otherwise the running
        // session moves onto it (back from the background).
        if (run?.offerSurface(surface) == true) return
        session?.attachSurface(surface.holder)
    }

    private val surfaceGen = kotlinx.coroutines.flow.MutableStateFlow(0)
    override val surfaceGeneration: Flow<Int> = surfaceGen

    override suspend fun setBitrate(kbps: Int): Boolean {
        val ok = session?.setBitrate(kbps) ?: false
        // A later resolution change reconnects at the bitrate the stream has now.
        if (ok) run?.let { it.request = it.request.copy(bitrateKbps = kbps) }
        return ok
    }

    override suspend fun setDisplayScale(percent: Int): Boolean = session?.setDisplayScale(percent) ?: false
    override fun setAdaptiveBitrate(on: Boolean): String? {
        val next = io.github.fenyx.nebula.engine.toggleAbr(legacy.prefs, on)
        val s = session ?: return null
        return if (s.setAdaptiveBitrate(next)) next.mode.name else null
    }

    override suspend fun testConnection(): Result<ConnectionReport> {
        val s = session?.takeIf { it.isConnected } ?: return Result.failure(ConnectionTestError("Nothing is streaming."))
        return runConnectionTest { s.testConnection(display.spec()) }
    }

    override suspend fun switchMode(mode: VideoMode): Result<Unit> =
        run?.switchTo(mode) ?: Result.failure(IllegalStateException("Nothing is streaming."))

    override fun setFramegenPaused(paused: Boolean, force: Boolean): Boolean = session?.setFramegenPaused(paused, force) ?: false

    override fun refreshUpscaler() {
        session?.refreshUpscaler()
    }

    override fun bindControllers(lookup: io.github.f_e_n_y_x.nebula.input.ControllerLookup?) {
        this.lookup = lookup
    }

    override fun padCapabilities(deviceId: Int, index: Int): Int {
        val device = android.view.InputDevice.getDevice(deviceId)
        val hw = PadHardware.of(device)
        var caps = hw.capabilities()
        // The phone pad (no controller): this device's vibrator plays the game's rumble.
        if (device == null) caps = caps or com.limelight.nvstream.jni.MoonBridge.LI_CCAP_RUMBLE.toInt()
        // This device's sensors stand in for controller 0 when the pad has none (passthrough only).
        if (index == 0 && !hw.gyro) caps = caps or (motion?.phoneCapabilities() ?: 0)
        return caps
    }

    override fun refreshFeedback() {
        motion?.refresh()
    }

    override fun applyAudioHaptics(settings: io.github.f_e_n_y_x.nebula.settings.HapticsSettings): Boolean =
        session?.setAudioHaptics(settings.toEngine()) ?: true

    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    override val unsupportedFeatures: Flow<List<String>> =
        current.flatMapLatest { s -> s?.unsupportedHostFeatures?.map { set -> set.map { it.title } } ?: kotlinx.coroutines.flow.flowOf(emptyList()) }

    override fun start(game: Game, mode: DisplayMode, settings: StreamSettings, target: StreamTarget): Flow<StreamState> = callbackFlow {
        val surface = target as? SurfaceStreamTarget ?: error("The engine streams into a SurfaceStreamTarget")
        send(StreamState.Starting)
        // Nobody asked the PC while the last stream ran, and this device may have changed networks since.
        engine.freshen(game.hostId)
        val (w, h) = settings.resolution.orDevice(deviceResolution)
        val request = engine.preferences.defaultRequest().copy(
            width = w, height = h, fps = settings.fps, bitrateKbps = settings.bitrateKbps, codec = settings.codec.toEngine(),
            novaDisplay = if (mode == DisplayMode.MIRROR) NovaDisplayMode.MIRROR else NovaDisplayMode.VIRTUAL,
        )
        val fb = ControllerFeedback(app, { lookup }, ::rumbleSettings, onDeviceRumble = { session?.setGameRumbleOnDevice(it) })
        val mf = MotionForwarder(app, { lookup }, ::motionSettings, rotation = { rotation() }) { c, type, x, y, z -> input?.motion(c, type, x, y, z) }
        feedback = fb
        motion = mf
        @Suppress("DEPRECATION")
        rotation = { surface.activity.windowManager.defaultDisplay.rotation }
        val r = Run(this, game, surface, request, fb, mf)
        // One stream at a time: a newer start (a second stream screen, Resume, a play link) ends
        // the older one and waits until its connection is down, so the PC never sees two sessions.
        withContext(Dispatchers.Main.immediate) { run.also { run = r } }?.end()
        // startStream must run on the main thread with a live surface.
        withContext(Dispatchers.Main.immediate) {
            if (run === r) {
                runCatching { r.open(request) }
                    .onFailure { trySend(StreamState.Failed(it.message ?: "Couldn't start the stream.")); channel.close() }
            }
        }
        awaitClose {
            fb.release()
            mf.release()
            if (feedback === fb) feedback = null
            if (motion === mf) motion = null
            // Only this stream's own connection: a newer stream may be current by now.
            if (run === r) {
                run = null
                session?.disconnect()
                session = null
            }
        }
    }

    override val isActive: Boolean get() = run != null

    override fun stop(quitApp: Boolean) {
        if (run?.stopConnecting(quitApp) == true) return
        val s = session ?: return
        // The user ended it: a reconnect or a resolution change never locks the PC.
        val lock = legacy.prefs.getBoolean("checkbox_lock_screen_after_disconnect", false)
        if (quitApp) s.quit(lock) else s.disconnect(lock)
    }

    /**
     * One [start] call: the flow the UI collects outlives the engine sessions behind it, so a
     * resolution change can end one connection and resume the app on a new one without the screen
     * seeing the stream end. Callbacks from a session that is no longer [session] are ignored.
     */
    private inner class Run(
        private val out: ProducerScope<StreamState>,
        private val game: Game,
        @Volatile private var surface: SurfaceStreamTarget,
        @Volatile var request: StreamRequest,
        private val feedback: ControllerFeedback,
        private val motion: MotionForwarder,
    ) {
        private var statsJob: Job? = null

        /** Set while a switch waits for the stream screen's new SurfaceView. */
        @Volatile
        private var surfaceWaiter: CompletableDeferred<SurfaceStreamTarget>? = null

        /** Hands a newly created surface to a switch waiting for one; false when none waits. Main thread. */
        fun offerSurface(target: SurfaceStreamTarget): Boolean {
            val w = surfaceWaiter ?: return false
            if (target.holder.surface?.isValid != true) return false
            surfaceWaiter = null
            return w.complete(target)
        }

        /**
         * Asks the stream screen for a new SurfaceView and waits for it. Keeps the current surface
         * when none arrives in time (a screen without a SurfaceView, e.g. in tests).
         */
        private suspend fun renewSurface() {
            val waiter = CompletableDeferred<SurfaceStreamTarget>()
            withContext(Dispatchers.Main.immediate) {
                surfaceWaiter = waiter
                surfaceGen.value = surfaceGen.value + 1
            }
            val fresh = withTimeoutOrNull(SURFACE_TIMEOUT_MS) { waiter.await() }
            withContext(Dispatchers.Main.immediate) { if (surfaceWaiter === waiter) surfaceWaiter = null }
            if (fresh != null) surface = fresh
            else android.util.Log.w("Nebula", "Live resolution: no new video surface within $SURFACE_TIMEOUT_MS ms; reusing the old one")
        }

        /** A newer stream replaces this one: end it for the screen and wait for its connection to stop. */
        suspend fun end() {
            val s = withContext(Dispatchers.Main.immediate) {
                statsJob?.cancel()
                recovery?.cancel()
                // Retire it first, so its "ended" callback is ignored.
                session.also { session = null }
            }
            out.trySend(StreamState.Ended("Another stream started."))
            out.channel.close()
            if (s != null) stopAndWait(s)
        }

        /** Ends [s] and waits (up to [STOP_TIMEOUT_MS]) until its connection is torn down. */
        private suspend fun stopAndWait(s: StreamSession) {
            val stopped = CompletableDeferred<Unit>()
            s.disconnect { stopped.complete(Unit) }
            if (withTimeoutOrNull(STOP_TIMEOUT_MS) { stopped.await() } == null) {
                android.util.Log.w("Nebula", "Live resolution: the old connection took over $STOP_TIMEOUT_MS ms to stop")
            }
        }

        /** Set while a switch waits for its new connection; failures complete it instead of ending the flow. */
        @Volatile
        private var pending: CompletableDeferred<Result<Unit>>? = null

        /** When the current connection came up; 0 before the first one. */
        private var liveSinceMs = 0L
        private var recovery: Job? = null

        /** The network dropped the stream: resume the game on a new connection, or end with [why]. Main thread. */
        private fun recover(why: String?) {
            android.util.Log.i("Nebula", "Connection lost; reconnecting")
            // The PC's "stop" can't arrive anymore, and motors are held for a minute.
            feedback.stopRumble()
            recovery = out.launch(Dispatchers.Main.immediate) {
                val back = io.github.f_e_n_y_x.nebula.domain.Reconnect.run(onTry = { out.trySend(StreamState.Reconnecting(it)) }) {
                    // The device may be on another network now, where another address of the PC works.
                    engine.refresh(game.hostId)
                    switchTo(VideoMode(request.width, request.height, request.fps))
                }
                if (back) return@launch
                out.trySend(StreamState.Ended(why))
                out.channel.close()
            }
        }

        /**
         * The user ended the stream while it was between two connections (reconnecting, or changing its
         * resolution): give up on the next one. False when a connection is simply running. Main thread.
         */
        fun stopConnecting(quitApp: Boolean): Boolean {
            val s = session
            if (s != null && pending == null && recovery?.isActive != true) return false
            if (quitApp) {
                if (s != null) s.quit() else kotlinx.coroutines.CoroutineScope(Dispatchers.IO).launch { runCatching { engine.quitApp(game.hostId) } }
            }
            recovery?.cancel()
            statsJob?.cancel()
            out.trySend(StreamState.Ended(null))
            out.channel.close()  // the flow's cleanup disconnects what is half open
            return true
        }

        /** Starts a session for [req] and makes it current. Main thread. */
        fun open(req: StreamRequest): StreamSession {
            var mine: StreamSession? = null
            // Callbacks are posted to the main thread, so they run after `mine` is set below.
            fun isMine() = mine != null && session === mine
            // Why this connection failed, for the stopped card (never a bare "error 0").
            val failure = StreamFailure()
            val listener = object : StreamListener {
                override fun onStageStarting(stage: String) {
                    if (isMine()) io.github.f_e_n_y_x.nebula.diagnostics.ConnectionTimeline.shared.stage(stage)
                }

                override fun onConnected() {
                    val s = mine ?: return
                    if (!isMine()) return
                    liveSinceMs = android.os.SystemClock.elapsedRealtime()
                    statsJob?.cancel()
                    statsJob = out.launch {
                        combine(s.stats, s.framegen, s.upscaling) { st, fg, up -> st.toDomain().copy(post = io.github.f_e_n_y_x.nebula.framegen.postProcessStats(fg, up)) }
                            .collect { out.trySend(StreamState.Live(it)) }
                    }
                    s.audioHapticsGamepad = feedback
                    // Each connection starts with the cursor in the video; ask again (also after a live resolution change).
                    if (localCursor) s.setLocalCursor(true)
                    pending?.complete(Result.success(Unit))
                }

                override fun onFramegenEvent(event: io.github.fenyx.nebula.engine.framegen.FramegenEvent) =
                    io.github.f_e_n_y_x.nebula.framegen.FramegenAppSetup.onEvent(surface.activity, event)

                override fun onRumble(controller: Int, lowFreq: Int, highFreq: Int) { if (isMine()) feedback.rumble(controller, lowFreq, highFreq) }
                override fun onRumbleTriggers(controller: Int, left: Int, right: Int) { if (isMine()) feedback.rumbleTriggers(controller, left, right) }
                override fun onControllerLed(controller: Int, r: Int, g: Int, b: Int) { if (isMine()) feedback.setLed(controller, r, g, b) }
                override fun onMotionRequest(controller: Int, type: io.github.fenyx.nebula.engine.MotionType, rateHz: Int) {
                    if (isMine()) motion.onRequest(controller, type, rateHz)
                }

                override fun onMessage(message: String, transient: Boolean) {
                    if (isMine()) failure.onMessage(message, transient)
                }

                override fun onStageFailed(stage: String, errorCode: Int) {
                    if (!isMine()) return
                    // The end that follows reports it, once: a second, generic "Failed" used to overwrite it.
                    val why = failure.stageFailed(stage, errorCode)
                    pending?.complete(Result.failure(IllegalStateException(why)))
                }

                override fun onEnded(reason: StreamEndReason, errorCode: Int) {
                    if (!isMine()) return
                    session = null
                    statsJob?.cancel()
                    val why = failure.ended(reason, errorCode)
                    val p = pending
                    if (p != null) {
                        p.complete(Result.failure(IllegalStateException(why ?: "The PC ended the connection.")))
                        return
                    }
                    val liveMs = if (liveSinceMs == 0L) 0 else android.os.SystemClock.elapsedRealtime() - liveSinceMs
                    if (reason == StreamEndReason.DISCONNECTED && io.github.f_e_n_y_x.nebula.domain.Reconnect.worthIt(errorCode, liveMs) &&
                        surface.holder.surface?.isValid == true
                    ) {
                        recover(why)
                        return
                    }
                    out.trySend(if (reason == StreamEndReason.ERROR) StreamState.Failed(why!!) else StreamState.Ended(why))
                    out.channel.close()
                }
            }
            val s = engine.startStream(surface.activity, game.hostId, game.id, req, surface.holder, listener)
            mine = s
            session = s
            return s
        }

        /**
         * Ends the current connection (the game keeps running on the PC), then resumes the app at
         * [mode] into the same surface. Only /resume is used, so the PC never launches or quits
         * anything; Nova applies the new size to its display when it sees no active session.
         */
        suspend fun switchTo(mode: VideoMode): Result<Unit> {
            val old = withContext(Dispatchers.Main.immediate) {
                session.also {
                    // Retire it first: its "ended" callback must not end the flow.
                    session = null
                    statsJob?.cancel()
                    feedback.stopRumble()
                }
            }
            if (old != null) {
                stopAndWait(old)
                // Let the PC see the disconnect before /resume, so it reconfigures the display.
                delay(HOST_SETTLE_MS)
            }
            // Every connection gets a new surface: the old one may still have a producer attached.
            renewSurface()
            val req = request.copy(width = mode.width, height = mode.height, fps = mode.fps, resumeOnly = true)
            val result = CompletableDeferred<Result<Unit>>()
            pending = result
            var opened: StreamSession? = null
            try {
                withContext(Dispatchers.Main.immediate) {
                    // The stream was left, or replaced by another one, while the old connection stopped.
                    if (run !== this@Run) result.complete(Result.failure(IllegalStateException("The stream ended.")))
                    else runCatching { opened = open(req) }.onFailure { result.complete(Result.failure(it)) }
                }
                val r = result.await()
                if (r.isSuccess) {
                    request = req
                } else {
                    // Tear the failed attempt down completely before a rollback starts the next one.
                    val failed = withContext(Dispatchers.Main.immediate) { opened?.also { if (session === it) session = null } }
                    if (failed != null) stopAndWait(failed)
                }
                return r
            } catch (e: kotlinx.coroutines.CancellationException) {
                // Timed out or the screen went away: don't leave a half-open connection behind.
                // Only this one: a newer stream may be current by now.
                withContext(kotlinx.coroutines.NonCancellable + Dispatchers.Main.immediate) {
                    opened?.let { if (session === it) session = null; it.disconnect() }
                }
                throw e
            } finally {
                pending = null
            }
        }
    }

    private companion object {
        const val STOP_TIMEOUT_MS = 3_000L

        /**
         * Nova (Sunshine) only reconfigures its display on /resume when no session is active. The
         * ENet disconnect is sent by the time the old connection has stopped, and /resume follows a
         * serverinfo round trip; this small pause covers a busy host.
         */
        const val HOST_SETTLE_MS = 250L

        /** How long a switch waits for the stream screen's new SurfaceView. */
        const val SURFACE_TIMEOUT_MS = 2_000L
    }
}

internal fun HostCursorState.toDomain(): RemoteCursor = RemoteCursor(
    mode = when (status) {
        LocalCursorStatus.OFF -> RemoteCursorMode.OFF
        LocalCursorStatus.WAITING -> RemoteCursorMode.WAITING
        LocalCursorStatus.ACTIVE -> RemoteCursorMode.LOCAL
        LocalCursorStatus.UNSUPPORTED -> RemoteCursorMode.UNSUPPORTED
        LocalCursorStatus.FAILED -> RemoteCursorMode.FAILED
    },
    visible = visible,
    image = shape?.let { RemoteCursorImage(it.id, it.width, it.height, it.hotspotX, it.hotspotY, it.argb) },
)

/**
 * Why a stream failed: the engine's own messages (launch refused, not paired, decoder, firewall)
 * beat a bare stage name and error code, and a later generic end never replaces them.
 */
internal class StreamFailure {
    private val messages = LinkedHashSet<String>()
    private var stageFailure: String? = null

    fun onMessage(message: String, transient: Boolean) {
        val m = message.trim()
        if (!transient && m.isNotEmpty()) messages += if (m.last() in ".!?)") m else "$m."
    }

    /** A connection stage failed; returns the reason to show. */
    fun stageFailed(stage: String, errorCode: Int): String = stageFailure ?: (messages() ?: when {
        // The app launch stage is named by its numeric id and has no code of its own.
        errorCode == 0 || stage.toIntOrNull() != null -> "Couldn't start the stream. Check that the PC is on and Nova is running, then try again."
        else -> "${plainStageFailure(stage)} (Error $errorCode at $stage.)"
    }).also { stageFailure = it }

    /** moonlight-common-c's stage names, said the way a player can act on. */
    private fun plainStageFailure(stage: String): String = when {
        stage.startsWith("name resolution") -> "Couldn't find the PC on the network. Check that both devices are on the same network."
        stage.startsWith("RTSP") -> "The PC didn't accept the stream setup. Check that Nova is running and its firewall allows streaming."
        stage.endsWith("establishment") || stage.endsWith("initialization") ->
            "The stream couldn't get through to the PC. Check the PC's firewall, or try Test connection."
        else -> "Couldn't start the stream."
    }

    /** The text for a stream that ended with [reason]; null when the user left. */
    fun ended(reason: StreamEndReason, errorCode: Int): String? =
        if (reason == StreamEndReason.ERROR) stageFailure ?: messages() ?: reason.message(errorCode) else reason.message(errorCode)

    private fun messages() = messages.takeIf { it.isNotEmpty() }?.joinToString(" ")
}

private fun StreamEndReason.message(errorCode: Int): String? = when (this) {
    StreamEndReason.USER_QUIT -> null
    StreamEndReason.HOST_ENDED -> "The PC ended the stream."
    StreamEndReason.DISCONNECTED -> "The connection to the PC was lost."
    StreamEndReason.ERROR -> "The stream stopped with error $errorCode."
}

private fun io.github.f_e_n_y_x.nebula.settings.HapticsSettings.toEngine() = io.github.fenyx.nebula.engine.AudioHapticsConfig(
    enabled = enabled,
    strength = strength,
    route = io.github.fenyx.nebula.engine.AudioHapticsRoute.fromWire(route),
    scene = io.github.fenyx.nebula.engine.AudioHapticsScene.fromWire(scene),
)

/** Runs an engine connection test and turns its failures into messages for the user. */
private suspend fun runConnectionTest(block: suspend () -> ConnectionTestResult): Result<ConnectionReport> = try {
    Result.success(block().toDomain())
} catch (e: kotlinx.coroutines.CancellationException) {
    throw e
} catch (e: ConnectionTestException) {
    Result.failure(ConnectionTestError(e.failure.message(e.retryAfterMs), e.retryAfterMs))
} catch (e: Exception) {
    Result.failure(ConnectionTestError(e.message ?: "The connection test failed."))
}

internal fun ConnectionTestFailure.message(retryAfterMs: Long): String = when (this) {
    ConnectionTestFailure.STREAM_ACTIVE -> "The PC is streaming. The full test runs between streams; use Test connection in the stream menu for a quick check."
    ConnectionTestFailure.RATE_LIMITED -> "Tested a moment ago. Try again in ${((retryAfterMs + 999) / 1000).coerceAtLeast(1)} s."
    ConnectionTestFailure.UNSUPPORTED -> "This PC can't test the connection. Nova and Sunshine Foundation hosts can."
    ConnectionTestFailure.NOT_PAIRED -> "Pair with this PC first."
    ConnectionTestFailure.OFFLINE -> "Couldn't reach the PC."
    ConnectionTestFailure.FAILED -> "The connection test failed. Try again."
}

internal fun ConnectionTestResult.toDomain() = ConnectionReport(
    rttMs = rttMs,
    jitterMs = jitterMs,
    lossPercent = lossPercent,
    throughputMbps = throughputMbps,
    quality = when (quality) {
        ConnectionQuality.EXCELLENT -> LinkQuality.EXCELLENT
        ConnectionQuality.GOOD -> LinkQuality.GOOD
        ConnectionQuality.FAIR -> LinkQuality.FAIR
        ConnectionQuality.POOR -> LinkQuality.POOR
    },
    suggestion = suggestion?.let { SuggestedSettings(VideoMode(it.width, it.height, it.fps), it.bitrateKbps, it.nativeResolution) },
    duringStream = duringStream,
)

internal fun AbrState.toDomain() = AbrInfo(
    mode = when (mode) {
        AbrMode.CONSERVATIVE -> "Conservative"
        AbrMode.AGGRESSIVE -> "Aggressive"
        else -> "Balanced"
    },
    source = when (source) {
        io.github.fenyx.nebula.engine.AbrSource.HOST -> AbrSource.HOST
        io.github.fenyx.nebula.engine.AbrSource.CONNECTING -> AbrSource.CONNECTING
        io.github.fenyx.nebula.engine.AbrSource.LOCAL -> AbrSource.LOCAL
    },
    minKbps = minKbps,
    maxKbps = maxKbps,
    lastReason = lastReason,
)

private fun EngineStats.toDomain(): StreamStats {
    val d = decoder?.lowercase().orEmpty()
    val codec = when {
        "av1" in d || "av01" in d -> "AV1"
        "hevc" in d || "h265" in d -> "HEVC"
        "avc" in d || "h264" in d -> "H.264"
        else -> "—"
    }
    return StreamStats(
        resolution = "${width}×$height",
        fps = fps.roundToInt(),
        bitrateMbps = bitrateKbps / 1000f,
        latencyMs = latency.totalMs,
        codec = if (hdr) "$codec HDR" else codec,
        width = width,
        height = height,
        receivedFps = receivedFps,
        hostFps = hostFps,
        onePercentLowFps = onePercentLowFps,
        jitterMs = jitterMs,
        lossPercent = lossPercent,
        hostMs = latency.hostMs,
        networkMs = latency.networkMs,
        decodeMs = latency.decodeMs,
        renderMs = latency.renderMs,
        decoder = decoder.orEmpty(),
        hdr = hdr,
        targetBitrateKbps = targetBitrateKbps,
        abr = abr?.toDomain(),
        displayHz = displayHz,
    )
}
