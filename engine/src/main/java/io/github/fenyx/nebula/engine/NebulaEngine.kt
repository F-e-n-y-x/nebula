package io.github.fenyx.nebula.engine

import android.app.Activity
import android.content.Context
import android.net.ConnectivityManager
import android.os.Build
import android.provider.Settings
import android.view.SurfaceHolder
import com.limelight.LimeLog
import com.limelight.binding.PlatformBinding
import com.limelight.binding.audio.SmartAudioRenderer
import com.limelight.binding.video.MediaCodecDecoderRenderer
import com.limelight.computers.IdentityManager
import com.limelight.nvstream.NvConnection
import com.limelight.nvstream.StreamConfiguration
import com.limelight.nvstream.http.ComputerDetails
import com.limelight.nvstream.http.NvApp
import com.limelight.nvstream.jni.MoonBridge
import com.limelight.nvstream.mdns.JmDNSDiscoveryAgent
import com.limelight.nvstream.mdns.MdnsComputer
import com.limelight.nvstream.mdns.MdnsDiscoveryAgent
import com.limelight.nvstream.mdns.MdnsDiscoveryListener
import com.limelight.nvstream.mdns.NsdManagerDiscoveryAgent
import com.limelight.preferences.PreferenceConfiguration
import com.limelight.utils.HdrCapabilityHelper
import io.github.fenyx.nebula.engine.framegen.FramegenController
import io.github.fenyx.nebula.engine.framegen.FramegenPlanner
import io.github.fenyx.nebula.engine.internal.ArtCache
import io.github.fenyx.nebula.engine.internal.DatabaseHostStore
import io.github.fenyx.nebula.engine.internal.DecoderSupport
import io.github.fenyx.nebula.engine.internal.HostRepository
import io.github.fenyx.nebula.engine.internal.NvHttpHostBackend
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import com.limelight.nvstream.http.NvHTTP
import java.io.File
import kotlin.math.roundToInt

/**
 * Entry point to Nebula's streaming engine: hosts, pairing, apps and artwork, and streams.
 * One instance per process; get it with [create]. Everything is main-safe: suspend functions and
 * flows do their network and disk work on an IO dispatcher.
 */
class NebulaEngine private constructor(context: Context) {
    private val appContext = context.applicationContext
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val identity by lazy { IdentityManager(appContext) }
    private val connectivity by lazy { appContext.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager }
    private val crypto by lazy { PlatformBinding.getCryptoProvider(appContext) }

    private val art = ArtCache(File(appContext.cacheDir, "nebula-art"))

    /** Artwork cache size, usage and clearing. */
    val artCache = ArtCacheControl(art)

    private val repository = HostRepository(
        backend = NvHttpHostBackend(
            uniqueId = { identity.uniqueId },
            clientName = ::clientName,
            crypto = crypto,
            pairingIdentity = ::pairingIdentity,
        ),
        store = DatabaseHostStore(appContext),
        art = art,
        scope = scope,
        io = Dispatchers.IO,
    )

    private var discovery: MdnsDiscoveryAgent? = null
    private var networkWatch: ConnectivityManager.NetworkCallback? = null

    /** The user's streaming settings (shared with V+). */
    val preferences = EnginePreferences(appContext)

    /**
     * Saved and discovered hosts, sorted by name. The first emission is the saved list (in UNKNOWN
     * state), once it has been read: nothing is emitted before, so callers never see a false "no PCs".
     */
    val hosts: Flow<List<Host>> = repository.hosts

    /** The hosts now; empty until the saved list has been read. */
    val hostList: List<Host> get() = repository.hostList

    init {
        scope.launch { repository.load() }
        // Warm up decoder support (GL renderer probe + MediaCodecHelper) off the main thread.
        scope.launch { runCatching { DecoderSupport.ensure(appContext) } }
    }

    // ---- Hosts ----

    /** Starts mDNS discovery and background polling of known hosts. Call from onStart(). */
    @Synchronized
    fun startDiscovery() {
        repository.startPolling()
        watchNetwork()
        if (discovery != null) return
        val listener = object : MdnsDiscoveryListener {
            override fun notifyComputerAdded(computer: MdnsComputer) {
                val candidate = ComputerDetails().apply {
                    computer.getLocalAddress()?.hostAddress?.let { localAddress = ComputerDetails.AddressTuple(it, computer.getPort()) }
                    computer.getIpv6Address()?.hostAddress?.let { ipv6Address = ComputerDetails.AddressTuple(it, computer.getPort()) }
                }
                scope.launch { repository.addDiscovered(candidate) }
            }

            override fun notifyDiscoveryFailure(e: Exception) {
                LimeLog.warning("mDNS discovery failed: ${e.message}")
            }
        }
        // Same split as V+: jmDNS handles multi-address services better before Android 14,
        // NsdManager works behind mDNS proxies (ChromeOS, emulator) from 14 on.
        discovery = if (Build.VERSION.SDK_INT < Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            JmDNSDiscoveryAgent(appContext, listener)
        } else {
            NsdManagerDiscoveryAgent(appContext, listener)
        }.also { it.startDiscovery(DISCOVERY_INTERVAL_MS) }
    }

    /** Asks every host again, and looks for hosts again, when this device moves to another network or VPN. */
    private fun watchNetwork() {
        if (networkWatch != null || Build.VERSION.SDK_INT < Build.VERSION_CODES.N) return
        val callback = NetworkWatch()
        networkWatch = callback
        connectivity.registerDefaultNetworkCallback(callback)
    }

    private inner class NetworkWatch : ConnectivityManager.NetworkCallback() {
        private var first = true // the first call only says what we are on now

        override fun onAvailable(network: android.net.Network) {
            if (!first) scope.launch { onNetworkChanged(this@NetworkWatch) }
            first = false
        }
    }

    @Synchronized
    private fun onNetworkChanged(from: NetworkWatch) {
        if (networkWatch !== from) return // stopped meanwhile
        LimeLog.info("Network changed: looking for PCs again")
        repository.onNetworkChanged()
        discovery?.stopDiscovery()
        discovery = null
        startDiscovery()
    }

    /** Stops mDNS and polling. Call from onStop(). */
    @Synchronized
    fun stopDiscovery() {
        networkWatch?.let(connectivity::unregisterNetworkCallback)
        networkWatch = null
        discovery?.stopDiscovery()
        discovery = null
        repository.stopPolling()
    }

    /**
     * Adds a host by "address", "address:port" or "[ipv6]:port". Throws IllegalArgumentException for
     * malformed input and IOException when no host answers.
     */
    suspend fun addHostManually(address: String): Host = repository.addManually(address)

    /** Adds ([old] null), changes, or removes ([new] null) one of a host's addresses, written as [HostAddress.text]. */
    suspend fun editAddress(hostId: String, old: String?, new: String?): AddressEdit = repository.editAddress(hostId, old, new)

    /** Asks one of a host's addresses now, checking that it is that host. */
    suspend fun checkAddress(hostId: String, address: String): AddressCheck = repository.checkAddress(hostId, address)

    /** Finds the best address again unless the host answered moments ago; call before starting a stream. */
    suspend fun freshen(hostId: String) = repository.freshen(hostId)

    /** Polls a host now; null if the id is unknown. */
    suspend fun refresh(hostId: String): Host? = repository.refresh(hostId)

    /** Sends Wake-on-LAN; false when the host has no known MAC address or sending failed. */
    suspend fun wake(hostId: String): Boolean = repository.wake(hostId)

    /**
     * Puts the host to sleep (`/pcsleep`). Throws [HostRefusedException] when the host refuses and
     * IOException when it can't be reached. Check [NovaCapabilities.has] ([NovaFeature.PC_SLEEP]) first.
     */
    suspend fun sleepHost(hostId: String) = repository.sleep(hostId)

    /** Host-wide commands the host's owner defined; per-app ones are on [HostApp.commands]. */
    suspend fun hostCommands(hostId: String): HostCommandList = repository.commands(hostId)

    /** Runs a host command (`/supercmd?cmdId=`). Same errors as [sleepHost]. */
    suspend fun runHostCommand(hostId: String, commandId: String) = repository.runCommand(hostId, commandId)

    /**
     * What runs on the host now (null when nothing does): /nova/v1/running on Nova hosts with the
     * "running" feature, else serverinfo `currentgame`. Throws IOException when unreachable.
     */
    suspend fun running(hostId: String): RunningApp? = repository.running(hostId)

    /** Quits the app running on the host (`/cancel`). Same errors as [sleepHost]. */
    suspend fun quitApp(hostId: String) = repository.quitApp(hostId)

    suspend fun unpair(hostId: String) = repository.unpair(hostId)

    /** Removes a host and its pairing from this device; discovery won't add it again by itself. */
    suspend fun forget(hostId: String) = repository.forget(hostId)

    /** Removed hosts that answer on this network. */
    val removedNearby: Flow<List<RemovedHost>> = repository.removedNearby

    /** Adds the [removedNearby] hosts back; they need pairing again. */
    suspend fun restoreRemoved() = repository.restoreRemoved()

    /**
     * Pairs with a host. Emits [PairingState.GeneratingPin] with the PIN to show (or [pin] if you
     * pass one), then [PairingState.WaitingForHost] while the user enters it on the host, then
     * [PairingState.Paired] or [PairingState.Failed]. Cancel collection to abandon the attempt.
     */
    fun pair(hostId: String, pin: String? = null): Flow<PairingState> = repository.pair(hostId, pin)

    // ---- Apps ----

    /** The host's apps, re-fetched every 10 s while collected. Nova hosts add art and play stats. */
    fun apps(hostId: String): Flow<List<HostApp>> = repository.apps(hostId)

    /** One fresh app-list fetch (live per-app commands); null when the host can't be reached. */
    suspend fun fetchApps(hostId: String): List<HostApp>? = repository.loadApps(hostId)

    /** Rich metadata; Nova hosts only (null elsewhere). */
    suspend fun details(hostId: String, appId: String): AppDetails? = repository.appDetails(hostId, appId)

    /** [appId]'s host performance profile; null when the host has none (older or non-Nova hosts). */
    suspend fun appProfile(hostId: String, appId: String): HostAppProfile? = repository.appProfile(hostId, appId)

    /** Changes [appId]'s host profile (wire keys); throws [HostRefusedException] with the host's reason. */
    suspend fun setAppProfile(hostId: String, appId: String, changes: Map<String, Any>): HostAppProfile =
        repository.setAppProfile(hostId, appId, changes)

    /** Sends a crash/error report (a JSON object) to a paired Nova host; false when it didn't take it. */
    suspend fun sendReport(hostId: String, json: String): Boolean = repository.sendReport(hostId, json)

    /** Encoded image bytes (decode with BitmapFactory or Coil), disk-cached. */
    suspend fun loadArt(hostId: String, appId: String, kind: ArtKind): ByteArray? = repository.loadArt(hostId, appId, kind)

    /** One of [AppDetails.screenshots], disk-cached. */
    suspend fun loadScreenshot(hostId: String, path: String): ByteArray? = repository.loadScreenshot(hostId, path)

    // ---- Connection test ----

    /**
     * Measures the link to [hostId] before streaming: RTT and jitter from a few small requests, a
     * short download (up to 4 MB) for throughput and, on Nova, packet loss from the host's TCP
     * retransmissions; then suggests settings for [display]. [onProgress] gets 0..1 during the
     * download. Throws [ConnectionTestException]; cancelling the coroutine aborts the download.
     * Hosts refuse it while any device streams ([ConnectionTestFailure.STREAM_ACTIVE]).
     */
    suspend fun testConnection(hostId: String, display: DisplaySpec, onProgress: (Float) -> Unit = {}): ConnectionTestResult =
        withContext(Dispatchers.IO) {
            repository.freshen(hostId)
            val host = repository.details(hostId) ?: throw ConnectionTestException(ConnectionTestFailure.FAILED)
            val address = host.activeAddress ?: throw ConnectionTestException(ConnectionTestFailure.OFFLINE)
            val cert = host.serverCert ?: throw ConnectionTestException(ConnectionTestFailure.NOT_PAIRED)
            val http = NvHTTP(address, host.httpsPort, identity.uniqueId, repository.pairName(hostId), cert, crypto)
            val cancel = coroutineContext[Job]?.invokeOnCompletion { if (it != null) http.cancelNetworkProbe() }
            try {
                runInterruptible {
                    val m = http.runNetworkProbe { received, total -> if (total > 0) onProgress(received.toFloat() / total) }
                    // The host records the result once its last write completes, just after we read it.
                    var loss: Double? = null
                    for (attempt in 0 until PROBE_RESULT_ATTEMPTS) {
                        loss = ProbeParsing.lossPercent(http.getNetworkProbeResult(m.nonce))
                        if (loss != null) break
                        Thread.sleep(PROBE_RESULT_RETRY_MS)
                    }
                    ConnectionAdvisor.result(m.responseLatencyMs, m.responseJitterMs, loss, m.bandwidthMbps, null, display, duringStream = false)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                throw ProbeParsing.failureOf(e)
            } finally {
                cancel?.dispose()
            }
        }

    // ---- Streaming ----

    /**
     * Starts streaming [appId] from [hostId] into [surface]. Call on the main thread once the
     * surface exists (from SurfaceHolder.Callback.surfaceChanged). The session stops itself when the
     * surface is destroyed; [activity] is used for decoder selection and HDR window mode.
     *
     * Settings not covered by [request] come from [preferences].
     */
    fun startStream(
        activity: Activity,
        hostId: String,
        appId: String,
        request: StreamRequest,
        surface: SurfaceHolder,
        listener: StreamListener,
    ): StreamSession {
        val host = requireNotNull(repository.details(hostId)) { "Unknown host $hostId" }
        val address = requireNotNull(host.activeAddress) { "Host ${host.name} hasn't been reached yet; refresh it first" }
        val cert = requireNotNull(host.serverCert) { "Host ${host.name} isn't paired" }
        val gameStreamId = requireNotNull(appId.toIntOrNull()) { "Not a GameStream app id: $appId" }

        DecoderSupport.ensure(activity)
        val prefs = PreferenceConfiguration.readPreferences(activity).also { request.applyTo(it) }
        // V+'s "Swap stream width and height" (portrait streams from a landscape request).
        if (prefs.reverseResolution) prefs.width = prefs.height.also { prefs.height = prefs.width }
        // Frame generation doubles streams of at most 60 fps: with it on, a 120 Hz phone asks for 60.
        val fgFps = FramegenPlanner.streamFps(prefs.fps) { FramegenController.plan(activity, prefs.width, prefs.height, it) }
        if (fgFps != prefs.fps) {
            LimeLog.info("Frame generation on: streaming ${prefs.fps} fps as $fgFps fps, doubled on screen")
            prefs.fps = fgFps
        }
        val abr = request.abr ?: AbrSettings.read(preferences.sharedPreferences)
        val session = StreamSession(activity, surface, listener, prefs.width, prefs.height, backgroundPolicy(activity), abr, prefs.bitrate)

        val hdrSupport = HdrCapabilityHelper.getHdrTypeSupport(activity)
        var hdr = prefs.enableHdr && Build.VERSION.SDK_INT >= Build.VERSION_CODES.N && when (prefs.hdrMode) {
            MoonBridge.HDR_MODE_HLG -> hdrSupport.hasHlg
            else -> hdrSupport.hasHdr10 || hdrSupport.hasHdr10Plus
        }
        // Dynamic-metadata formats need V+'s negotiation path; the engine streams them as static HDR10.
        if (prefs.hdrMode != MoonBridge.HDR_MODE_HLG) prefs.hdrMode = MoonBridge.HDR_MODE_HDR10

        val tombstones = activity.getSharedPreferences("DecoderTombstone", 0)
        val decoder = MediaCodecDecoderRenderer(
            activity,
            prefs,
            { tombstones.edit().putInt("CrashCount", tombstones.getInt("CrashCount", 0) + 1).commit() },
            tombstones.getInt("CrashCount", 0),
            (activity.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager).isActiveNetworkMetered,
            hdr,
            false,
            DecoderSupport.glRenderer(activity),
            session.perfListener,
        )

        val hevcHdr = if (prefs.hdrMode == MoonBridge.HDR_MODE_HLG) decoder.isHevcMain10Supported() else decoder.isHevcMain10Hdr10Supported()
        val av1Hdr = if (prefs.hdrMode == MoonBridge.HDR_MODE_HLG) decoder.isAv1Main10Supported() else decoder.isAv1Main10Hdr10Supported()
        hdr = hdr && when (prefs.videoFormat) {
            PreferenceConfiguration.FormatOption.FORCE_HEVC -> hevcHdr
            PreferenceConfiguration.FormatOption.FORCE_AV1 -> av1Hdr
            PreferenceConfiguration.FormatOption.FORCE_H264 -> false
            PreferenceConfiguration.FormatOption.AUTO -> hevcHdr || av1Hdr
        }
        decoder.setHdr10PlusRequested(false)

        var formats = MoonBridge.VIDEO_FORMAT_H264
        if (decoder.isHevcSupported()) {
            formats = formats or MoonBridge.VIDEO_FORMAT_H265
            if (hdr && hevcHdr) formats = formats or MoonBridge.VIDEO_FORMAT_H265_MAIN10
        }
        if (decoder.isAv1Supported()) {
            formats = formats or MoonBridge.VIDEO_FORMAT_AV1_MAIN8
            if (hdr && av1Hdr) formats = formats or MoonBridge.VIDEO_FORMAT_AV1_MAIN10
        }

        val caps = repository.hostList.firstOrNull { it.id == hostId }?.novaCapabilities
        // Hosts from Nova phase 1 on list the caller's permissions and advertise mic/clipboard as
        // features; older hosts don't, so for them the stream handshake alone decides.
        val phase1 = caps?.permissions != null
        // Asking for a mic the host has turned off makes its RTSP SETUP answer 404, which aborts the
        // whole connection, so only ask when a phase-1 host advertises "mic".
        val micRequested = prefs.enableMic && (!phase1 || caps!!.has(NovaFeature.MIC))

        // The panel's highest refresh rate, not Display.getRefreshRate(): adaptive refresh reports 60 while idle.
        val refreshRate = DisplayRefresh.nativeRefresh(activity)
        val extras = request.extras
        val config = StreamConfiguration.Builder()
            .setResolution(prefs.width, prefs.height)
            .setLaunchRefreshRate(prefs.fps)
            .setRefreshRate(prefs.fps)
            .setApp(NvApp(appId, gameStreamId, hdr))
            .setBitrate(prefs.bitrate)
            .setResolutionScale(prefs.resolutionScale)
            .setEnableSops(prefs.enableSops)
            .enableLocalAudioPlayback(prefs.playHostAudio)
            .setMaxPacketSize(extras[StreamExtras.MAX_PACKET_SIZE] as? Int ?: DEFAULT_PACKET_SIZE)
            .setRemoteConfiguration(StreamConfiguration.STREAM_CFG_AUTO)
            .setSupportedVideoFormats(formats)
            .setAttachedGamepadMask(extras[StreamExtras.GAMEPAD_MASK] as? Int ?: 1)
            .setClientRefreshRateX100((refreshRate * 100).roundToInt())
            .setAudioConfiguration(prefs.audioConfiguration)
            .setAudioCodec(if (prefs.enableAudioPassthrough) prefs.audioCodec else MoonBridge.AUDIO_CODEC_OPUS)
            .setAudioBitrate(prefs.audioCodecBitrate)
            .setHostGamepad(prefs.hostGamepadSelection.resolve(prefs.screenDs5Touchpad, false))
            .setColorSpace(decoder.getPreferredColorSpace())
            .setColorRange(decoder.getPreferredColorRange())
            .setHdrMode(if (hdr) prefs.hdrMode else MoonBridge.HDR_MODE_SDR)
            .setHdrBrightnessOverride(hdr && prefs.hdrBrightnessOverride, prefs.hdrPeakBrightnessNits)
            .setPersistGamepadsAfterDisconnect(!prefs.multiController)
            .setUseVdd(extras[StreamExtras.USE_VDD] as? Boolean)
            .setTouchKeyboard(prefs.touchKeyboardAutoInvoke)
            .setEnableMic(micRequested)
            .setControlOnly(prefs.controlOnly)
            .setCustomScreenMode(prefs.screenCombinationMode)
            .setNovaDisplayMode(request.novaDisplay?.wire)
            .setNovaOrientation(request.orientation.wire)
            .build()

        val connection = NvConnection(
            appContext,
            address,
            host.httpsPort,
            identity.uniqueId,
            repository.pairName(hostId),
            config,
            crypto,
            cert,
            forceResumeCurrentSession = request.resumeOnly,
        )
        // Audio haptics runs for every stream (output gated by its setting) so it can be turned on live.
        val haptics = runCatching { AudioHapticsDriver(activity, AudioHapticsConfig.from(prefs)) }
            .onFailure { LimeLog.warning("Audio haptics unavailable: ${it.message}") }
            .getOrNull()
        session.useAudioHaptics(haptics)
        val audio = SmartAudioRenderer(
            context = activity,
            enableAudioFx = prefs.enableAudioFx,
            enableSpatializer = prefs.enableSpatializer,
            passthroughBufferBytes = prefs.audioPassthroughBufferBytes,
            enableSystemAudioHaptics = haptics?.wantsSystemCoupled == true,
            onSystemAudioHapticsActiveChanged = { active -> haptics?.setSystemCoupledActive(active) },
            onAudioPresentationClock = { position, nanos, rate -> haptics?.updatePresentationClock(position, nanos, rate) },
            useAc3Iec61937 = prefs.useAc3Iec61937,
        )
        session.linkConfig = StreamHostLink.Config(
            enableMic = micRequested,
            micInitialState = com.limelight.preferences.MicrophoneInitialState.fromPreferenceValue(prefs.micInitialState),
            hostId = hostId,
            clipboardText = prefs.enableClipboardSyncText,
            clipboardImage = prefs.enableClipboardSyncImage,
            requireClipboardFlag = caps != null,
            clipboardDenied = phase1 && !(caps!!.has(NovaFeature.CLIPBOARD) && caps.allows(NovaFeature.PERMISSION_CLIPBOARD)),
        )
        session.start(
            connection, decoder, audio,
            videoFps = prefs.fps,
            hdrMode = if (hdr) prefs.hdrMode else MoonBridge.HDR_MODE_SDR,
            hdrFullRange = hdr && com.limelight.nvstream.ColorRangePolicy.isFullRangeHdr(prefs.hdrMode, decoder.getPreferredColorRange()),
        )
        return session
    }

    /**
     * V+'s "When Moonlight goes to the background" choice; unset means keep the stream connected.
     * The grace period is Nebula's own setting (seconds). Unset it is 60, and 15 on mobile data: the PC
     * keeps sending meanwhile.
     */
    private fun backgroundPolicy(context: Context): BackgroundPolicy {
        val sp = context.getSharedPreferences(context.packageName + "_preferences", Context.MODE_PRIVATE)
        val chosen = (sp.all[BACKGROUND_GRACE_KEY] as? Int)?.coerceAtLeast(0)
        val grace = (chosen ?: DEFAULT_BACKGROUND_GRACE_S) * 1000L
        val metered = (chosen ?: METERED_BACKGROUND_GRACE_S) * 1000L
        return when (sp.getString("list_background_stream_behavior", null)) {
            "disconnect", "resume" -> BackgroundPolicy(graceMs = 0)
            "keep_audio" -> BackgroundPolicy(graceMs = grace, keepAudio = true)
            "keep_connected" -> BackgroundPolicy(graceMs = grace, keepAudio = false, meteredGraceMs = metered)
            else -> sp.getBoolean("checkbox_background_audio", false).let { audio ->
                BackgroundPolicy(graceMs = grace, keepAudio = audio, meteredGraceMs = if (audio) grace else metered)
            }
        }
    }

    private fun clientName(): String =
        Settings.Global.getString(appContext.contentResolver, "device_name") ?: Build.MODEL ?: "Nebula"

    // ---- Pairing name ----

    private val pairingPrefs get() = appContext.getSharedPreferences(appContext.packageName + "_preferences", Context.MODE_PRIVATE)

    /**
     * How this device introduces itself when pairing: "Nebula from Ayush's S25 Ultra". The device
     * part is the user's own choice when they set one, else Android's device name when it names an
     * owner, else the marketing model (Nova then adds its user as the owner).
     */
    fun pairingIdentity(): PairingIdentity {
        val custom = PairingName.clean(pairingPrefs.getString(PAIRING_DEVICE_NAME_KEY, null))
        val device = custom.ifEmpty {
            PairingName.deviceName(
                Settings.Global.getString(appContext.contentResolver, Settings.Global.DEVICE_NAME),
                Build.MODEL,
                Build.MANUFACTURER,
            )
        }
        return PairingIdentity(deviceName = device, version = appVersion(), form = formFactor())
    }

    /** Sets the device part of the pairing name; null or blank goes back to the automatic one. */
    fun setPairingDeviceName(name: String?) {
        val clean = PairingName.clean(name)
        pairingPrefs.edit().apply {
            if (clean.isEmpty()) remove(PAIRING_DEVICE_NAME_KEY) else putString(PAIRING_DEVICE_NAME_KEY, clean)
        }.apply()
    }

    private fun appVersion(): String = runCatching {
        appContext.packageManager.getPackageInfo(appContext.packageName, 0).versionName
    }.getOrNull().orEmpty()

    private fun formFactor(): FormFactor {
        val pm = appContext.packageManager
        val ui = appContext.getSystemService(Context.UI_MODE_SERVICE) as? android.app.UiModeManager
        return when {
            pm.hasSystemFeature(android.content.pm.PackageManager.FEATURE_LEANBACK) ||
                ui?.currentModeType == android.content.res.Configuration.UI_MODE_TYPE_TELEVISION -> FormFactor.TV
            appContext.resources.configuration.smallestScreenWidthDp >= 600 -> FormFactor.TABLET
            else -> FormFactor.PHONE
        }
    }

    /**
     * Readies hardware decoding (GL renderer probe, decoder whitelists). startStream does this
     * itself; call it early, off the main thread, to avoid the one-time cost at stream start.
     * Returns the decoder that would handle [mimeType], or null if the device has none.
     */
    fun prepareDecoders(mimeType: String = "video/avc"): String? {
        DecoderSupport.ensure(appContext)
        return com.limelight.binding.video.MediaCodecHelper.findProbableSafeDecoder(mimeType, -1)?.name
    }

    companion object {
        private const val DISCOVERY_INTERVAL_MS = 1500
        private const val PROBE_RESULT_ATTEMPTS = 3
        private const val PROBE_RESULT_RETRY_MS = 150L
        private const val DEFAULT_PACKET_SIZE = 1392
        /** Seconds a backgrounded stream stays connected (SharedPreferences Int). */
        const val BACKGROUND_GRACE_KEY = "nebula_background_grace_s"
        const val DEFAULT_BACKGROUND_GRACE_S = 60
        const val METERED_BACKGROUND_GRACE_S = 15
        /** The user's own device part of the pairing name (SharedPreferences String). */
        const val PAIRING_DEVICE_NAME_KEY = "nebula_pairing_device_name"

        @Volatile
        private var instance: NebulaEngine? = null

        /** The process-wide engine; safe to call repeatedly from anywhere. */
        @JvmStatic
        fun create(context: Context): NebulaEngine =
            instance ?: synchronized(this) { instance ?: NebulaEngine(context).also { instance = it } }
    }
}
