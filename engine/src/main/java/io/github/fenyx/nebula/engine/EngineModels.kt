package io.github.fenyx.nebula.engine

import com.limelight.utils.NetHelper
import io.github.fenyx.nebula.engine.internal.DEFAULT_HTTP_PORT

/** Reachability of a host as last seen by the engine's poller. */
enum class HostState { ONLINE, OFFLINE, UNKNOWN }

/** How the engine learned about an address. */
enum class AddressKind { LOCAL, REMOTE, MANUAL, IPV6 }

/**
 * What kind of network an address is on, best for streaming first. Guessed from the address alone
 * (internet providers use Tailscale's range too, a VPN may use home ranges), so it is only good for
 * labels and order, never for trusting a host.
 */
enum class AddressNetwork {
    HOME, TAILSCALE, INTERNET;

    companion object {
        private val homeSuffixes = listOf(".local", ".lan", ".home", ".home.arpa", ".internal", ".localdomain")

        fun of(address: String): AddressNetwork {
            val host = address.substringBefore('%').lowercase().trimEnd('.')
            if (!NetHelper.isIpLiteral(host)) return when {
                host.endsWith(".ts.net") -> TAILSCALE
                '.' !in host || homeSuffixes.any(host::endsWith) -> HOME
                else -> INTERNET
            }
            val ip = java.net.InetAddress.getByName(host).address // a literal: no lookup
            fun byte(i: Int) = ip[i].toInt() and 0xFF
            return when {
                ip.size == 4 && byte(0) == 100 && byte(1) in 64..127 -> TAILSCALE // 100.64.0.0/10
                ip.size == 16 && TAILSCALE_V6.indices.all { byte(it) == TAILSCALE_V6[it] } -> TAILSCALE
                NetHelper.isPrivateAddress(host) -> HOME
                else -> INTERNET
            }
        }

        /** fd7a:115c:a1e0::/48 */
        private val TAILSCALE_V6 = intArrayOf(0xfd, 0x7a, 0x11, 0x5c, 0xa1, 0xe0)
    }
}

/** One way to reach a host. */
data class HostAddress(val address: String, val port: Int, val kind: AddressKind) {
    val network: AddressNetwork get() = AddressNetwork.of(address)

    /** As a user would type it: the port only when it isn't the usual one. */
    val text: String get() = when {
        port == DEFAULT_HTTP_PORT -> address
        ':' in address -> "[$address]:$port"
        else -> "$address:$port"
    }
}

/** What happened to an address the user added, changed or removed. */
enum class AddressEdit {
    SAVED,
    /** Not an address. */
    INVALID,
    /** The user already added it. */
    DUPLICATE,
    /** A host needs at least one address. */
    LAST_ONE,
    UNKNOWN_HOST,
}

/** Who answers at one address right now. */
enum class AddressCheck {
    ANSWERS, NO_ANSWER,
    /** Something answers, but not the host this address was saved for. It is never used. */
    OTHER_HOST,
}

/** The address answers, but as another PC than the paired one it claims (or was expected) to be. */
class OtherHostException(message: String) : java.io.IOException(message)

/**
 * Capabilities a Nova host advertises on GET /nova/v1/capabilities. [permissions] is what this
 * client may do on the host ("power", "host_commands", ...); null when the host doesn't say, in
 * which case actions are offered and a refusal is reported when it happens.
 */
data class NovaCapabilities(
    val version: String,
    val features: Set<String>,
    val permissions: Set<String>? = null,
    /** Where else the host can be reached, as it says itself (Nova 0.4.1 and later). */
    val addresses: List<HostAddress> = emptyList(),
) {
    /** True when the host implements the named /nova/v1 feature (e.g. "apps", "art", "details"). */
    fun has(feature: String): Boolean = feature in features

    /** False only when the host listed this client's permissions and [permission] isn't among them. */
    fun allows(permission: String): Boolean = permissions?.contains(permission) ?: true
}

/** Feature and permission names used in [NovaCapabilities]. */
object NovaFeature {
    /** GET /pcsleep suspends the host. */
    const val PC_SLEEP = "pcsleep"
    /** GET /nova/v1/commands lists host commands; GET /supercmd?cmdId= runs one. */
    const val COMMANDS = "commands"
    const val SUPER_CMD = "supercmd"
    const val WOL = "wol"
    const val MIC = "mic"
    /** GET /nova/v1/running says what runs on the host now, since when and on which display. */
    const val RUNNING = "running"
    const val CLIPBOARD = "clipboard"
    const val PERMISSION_POWER = "power"
    const val PERMISSION_CLIPBOARD = "clipboard"
    const val PERMISSION_COMMANDS = "host_commands"
    /** GET/POST /nova/v1/apps/<id>/profile: a game's host settings (frame cap, FSR, bitrate cap, power). */
    const val APP_PROFILES = "app_profiles"
    const val PERMISSION_APP_PROFILES = "app_profiles"
}

/** Streaming power mode a game asks the host for ("default" follows the host's setting). */
enum class HostPowerMode(val wire: String) {
    DEFAULT("default"),
    PERFORMANCE("performance"),
    BALANCED("balanced");

    companion object {
        fun of(wire: String?): HostPowerMode = entries.firstOrNull { it.wire == wire } ?: DEFAULT
    }
}

/**
 * A game's host performance profile (GET /nova/v1/apps/<id>/profile). Launch settings ([fpsCap],
 * [fsr], [vkbasalt], [mangohud]) reach the game only when [applies]; [bitrateKbps] and [power]
 * apply to the stream whatever the launcher. Zero / false / DEFAULT mean "not set".
 */
data class HostAppProfile(
    val fpsCap: Int = 0,
    /** Proton fullscreen FSR, 1 (sharpest) to 5; 0 = off. */
    val fsr: Int = 0,
    val vkbasalt: Boolean = false,
    val vkbasaltCas: Int = 50,
    val mangohud: Boolean = false,
    /** Stream bitrate cap in kbps; 0 = none. */
    val bitrateKbps: Int = 0,
    val power: HostPowerMode = HostPowerMode.DEFAULT,
    /** "command", "proton", "steam", "lutris" or "none". */
    val launcher: String = "command",
    val applies: Boolean = true,
    val canEdit: Boolean = true,
    val maxFpsCap: Int = 1000,
    val minBitrateKbps: Int = 500,
    val maxBitrateKbps: Int = 800_000,
) {
    /** True when nothing is set. */
    val isDefault: Boolean get() = fpsCap <= 0 && fsr <= 0 && !vkbasalt && !mangohud && bitrateKbps <= 0 && power == HostPowerMode.DEFAULT
}

/**
 * A named command the host's owner defined (Foundation "super command"). [appNovaId] is null for
 * host-wide commands; per-app ones come from that app's /applist `SuperCmds`.
 */
data class HostCommand(
    val id: String,
    val name: String,
    /** Ask before running it. Hosts that don't say get a confirmation, to be safe. */
    val confirm: Boolean = true,
    val appNovaId: String? = null,
    /** Optional icon name from Nova's set: terminal, refresh, power, lock, volume, mic-off, monitor, gamepad, stop, play, folder, settings. */
    val icon: String? = null,
    /** Nova: app commands run only while their app does. Hosts that don't say are assumed runnable. */
    val runnable: Boolean = true,
    /** Nova: the command is running now (starting it again is refused). */
    val running: Boolean = false,
)

/**
 * GET /nova/v1/commands. [allowed] is false when this device lacks the host's `host_commands`
 * permission (the list is then empty), null when the host didn't say.
 */
data class HostCommandList(val allowed: Boolean?, val commands: List<HostCommand>) {
    companion object {
        val Empty = HostCommandList(null, emptyList())
    }
}

/** The host answered but refused the action (missing permission, busy, disabled in config). */
class HostRefusedException(message: String, val code: Int = 0) : java.io.IOException(message)

/**
 * What the host is running now: GET /nova/v1/running on Nova hosts with the "running" feature, else
 * serverinfo's `currentgame` (then only [appId] is known).
 */
data class RunningApp(
    /** GameStream app id as a string, when known (the same id [HostApp.id] uses). */
    val appId: String?,
    /** Nova's own app id, when the host sent one that isn't a GameStream id. */
    val novaId: String? = null,
    val name: String? = null,
    /** When the app started, epoch seconds; null when the host doesn't say. */
    val sinceEpochS: Long? = null,
    val display: NovaDisplayMode? = null,
    /** Devices streaming it right now; null when the host doesn't say. */
    val connectedClients: Int? = null,
    /** True when this came from /nova/v1/running (exact start time), false for serverinfo. */
    val fromNova: Boolean = false,
    /**
     * False when Nova started something it can't follow (a launcher that handed off and exited):
     * it counts as running until quit. Hosts that don't say are tracked.
     */
    val tracked: Boolean = true,
    /** Why it shows the desktop although a virtual display was asked for; null when it got what it asked for. */
    val displayError: String? = null,
)

/** A host the user removed that answers on this network. */
data class RemovedHost(val id: String, val name: String)

/** A saved or discovered streaming host. */
data class Host(
    /** Stable host identity (the host's GameStream UUID). */
    val id: String,
    val name: String,
    val addresses: List<HostAddress>,
    /** Address that answered the last successful poll, if any. */
    val activeAddress: HostAddress?,
    val state: HostState,
    val paired: Boolean,
    /** True once the host answered /nova/v1/capabilities. */
    val isNova: Boolean,
    val novaCapabilities: NovaCapabilities?,
    /** GameStream id of the app running on the host, or null when idle. */
    val runningAppId: Int?,
    val macAddress: String?,
)

/** Artwork variants a host may provide for an app. */
enum class ArtKind(val wire: String) { POSTER("poster"), HERO("hero"), LOGO("logo"), ICON("icon") }

/** Where a launch should run on a Nova host. */
enum class NovaDisplayMode(val wire: String) {
    VIRTUAL("virtual"),
    MIRROR("mirror");

    companion object {
        fun fromWire(value: String?): NovaDisplayMode? = entries.firstOrNull { it.wire == value }
    }
}

/** A game or app exposed by a host. */
data class HostApp(
    /** GameStream app id as a string; pass it back to [NebulaEngine.startStream] and art/details calls. */
    val id: String,
    val name: String,
    val running: Boolean,
    /** Nova's stable app id, when the host is Nova. */
    val novaId: String?,
    /** Art the host can serve for this app; [ArtKind.POSTER] is always attempted (box art fallback). */
    val availableArt: Set<ArtKind>,
    val hdrSupported: Boolean,
    /** Epoch seconds, from Nova. */
    val lastPlayed: Long?,
    val playtimeSeconds: Long?,
    val modeDefault: NovaDisplayMode?,
    /** Commands the host attached to this app (its /applist `SuperCmds`). */
    val commands: List<HostCommand> = emptyList(),
) {
    val isDesktop: Boolean get() = name.equals("Desktop", ignoreCase = true) || name.startsWith("Desktop (")
}

/** Rich metadata for an app, fetched from a Nova host. */
data class AppDetails(
    val description: String?,
    val genres: List<String>,
    val developer: String?,
    val publisher: String?,
    val releaseDate: String?,
    /** Relative Nova paths; load each with [NebulaEngine.loadScreenshot]. */
    val screenshots: List<String>,
    val metacritic: Int?,
    val lastPlayed: Long?,
    val playtimeSeconds: Long?,
    val lastSession: LastSession?,
) {
    data class LastSession(val device: String?, val resolution: String?, val fps: Int?, val codec: String?)
}

/** Progress of a pairing attempt. */
sealed interface PairingState {
    /** Enter [pin] on the host (Nova web UI → Pair a device, or Sunshine's PIN page). */
    data class GeneratingPin(val pin: String) : PairingState
    data object WaitingForHost : PairingState
    data object Paired : PairingState
    data class Failed(val reason: PairingFailure, val message: String? = null) : PairingState
}

enum class PairingFailure { WRONG_PIN, HOST_BUSY, ALREADY_IN_PROGRESS, UNREACHABLE, UNKNOWN_HOST, FAILED }

enum class CodecPreference { AUTO, H264, HEVC, AV1 }

enum class AudioLayout { STEREO, SURROUND_51, SURROUND_71, SURROUND_714 }

/** What to stream. Anything not covered here comes from the user's saved V+ preferences. */
data class StreamRequest(
    val width: Int,
    val height: Int,
    val fps: Int,
    val bitrateKbps: Int,
    val codec: CodecPreference = CodecPreference.AUTO,
    val hdr: Boolean = false,
    val audio: AudioLayout = AudioLayout.STEREO,
    /** Nova hosts only; null lets the host use the app's default. */
    val novaDisplay: NovaDisplayMode? = null,
    /**
     * Extra V+ StreamConfiguration settings, by name: "enableMic", "playHostAudio", "enableSops",
     * "controlOnly", "useVdd", "touchKeyboard", "customScreenMode" (Int), "maxPacketSize" (Int).
     */
    val extras: Map<String, Any> = emptyMap(),
    /**
     * Only resume the app already running on the host, never launch or quit one. Used to reconnect
     * a live stream at a new size (the host applies the new mode on /resume); fails if nothing is
     * running on the host any more.
     */
    val resumeOnly: Boolean = false,
    /** Adaptive bitrate for this stream; null uses the saved setting ([AbrSettings.read]). */
    val abr: AbrSettings? = null,
) {
    /** The orientation this request streams in; sent to Nova as `nova_orientation`. */
    val orientation: StreamOrientation get() = StreamOrientation.of(width, height)
}

/** Portrait when the stream is taller than wide, else landscape. */
enum class StreamOrientation(val wire: String) {
    PORTRAIT("portrait"),
    LANDSCAPE("landscape");

    companion object {
        fun of(width: Int, height: Int): StreamOrientation = if (height > width) PORTRAIT else LANDSCAPE
    }
}

/** Split of the end-to-end latency the client can measure. */
data class LatencyParts(
    /** Host capture+encode time reported by the host per frame. */
    val hostMs: Float,
    /** Network round trip. */
    val networkMs: Float,
    val decodeMs: Float,
    val renderMs: Float,
) {
    val totalMs: Float get() = hostMs + networkMs / 2f + decodeMs + renderMs
}

/** Live statistics for a running stream, updated about once per second. */
data class StreamStats(
    val fps: Float = 0f,
    val receivedFps: Float = 0f,
    /** Frames per second the host sent, lost ones included. */
    val hostFps: Float = 0f,
    /** 1% low of the rendered frame rate (inverse of the P99 frame interval). */
    val onePercentLowFps: Float = 0f,
    /** Round-trip time variance, a jitter estimate. */
    val jitterMs: Float = 0f,
    val bitrateKbps: Int = 0,
    val latency: LatencyParts = LatencyParts(0f, 0f, 0f, 0f),
    /** Share of frames lost in the last window, 0..100. */
    val lossPercent: Float = 0f,
    val decoder: String? = null,
    val width: Int = 0,
    val height: Int = 0,
    val hdr: Boolean = false,
    /** Bitrate the host encodes at (the start value, then live and ABR changes), kbps; 0 before connecting. */
    val targetBitrateKbps: Int = 0,
    /** Null while adaptive bitrate is off. */
    val abr: AbrState? = null,
    /** The screen's refresh rate right now (adaptive refresh changes it); 0 when unknown. */
    val displayHz: Float = 0f,
)

/** Controller motion sensor kinds, as the host names them. */
enum class MotionType(internal val wire: Byte) {
    ACCEL(com.limelight.nvstream.jni.MoonBridge.LI_MOTION_TYPE_ACCEL),
    GYRO(com.limelight.nvstream.jni.MoonBridge.LI_MOTION_TYPE_GYRO);

    companion object {
        internal fun fromWire(wire: Byte): MotionType? = entries.firstOrNull { it.wire == wire }
    }
}

/**
 * Host-to-client features the engine receives but Nebula doesn't implement yet. Each is reported
 * through [StreamListener.onUnsupportedHostFeature] instead of being dropped silently.
 */
enum class HostFeature(val title: String, val why: String) {
    ADAPTIVE_TRIGGERS("Adaptive triggers", "Android has no public API for DualSense trigger effects; they need the USB driver path."),
    DS5_HAPTICS("DualSense haptics", "Host-authored DualSense haptics need the USB driver path."),
}

/** Why a stream ended. */
enum class StreamEndReason { USER_QUIT, DISCONNECTED, HOST_ENDED, ERROR }

/** Callbacks from a running [StreamSession]; every method is optional. */
interface StreamListener {
    fun onStageStarting(stage: String) {}
    fun onStageFailed(stage: String, errorCode: Int) {}
    fun onConnected() {}
    fun onEnded(reason: StreamEndReason, errorCode: Int) {}
    /** A host or engine message to show the user; [transient] ones fit a toast. */
    fun onMessage(message: String, transient: Boolean) {}
    fun onConnectionQuality(poor: Boolean) {}
    /** Host game rumble for [controller]; motors are 0–65535, 0/0 stops. */
    fun onRumble(controller: Int, lowFreq: Int, highFreq: Int) {}
    /** Impulse-trigger rumble (Xbox One/Series and DualSense triggers); 0–65535 each. */
    fun onRumbleTriggers(controller: Int, left: Int, right: Int) {}
    /**
     * The host wants [type] motion samples from [controller] at [rateHz] (0 = stop). Send them with
     * [InputBridge.motion]; sensors should run only while this is non-zero.
     */
    fun onMotionRequest(controller: Int, type: MotionType, rateHz: Int) {}
    /** The host set the controller's light bar colour. */
    fun onControllerLed(controller: Int, r: Int, g: Int, b: Int) {}
    /**
     * The host used a feature Nebula can't honour yet (see [HostFeature]). Sent once per feature
     * per session, so the UI can say so instead of silently ignoring it.
     */
    fun onUnsupportedHostFeature(feature: HostFeature) {}
    fun onHdrModeChanged(enabled: Boolean) {}
    fun onResolutionChanged(width: Int, height: Int) {}
    /** Frame generation turned itself off, or can't run for this stream. */
    fun onFramegenEvent(event: io.github.fenyx.nebula.engine.framegen.FramegenEvent) {}
    /** The local cursor changed (see [StreamSession.setLocalCursor]); also in [StreamSession.cursor]. */
    fun onHostCursor(state: HostCursorState) {}
    /** A PC text field took focus after this device's tap or click, or lost it (null); also in [StreamSession.textField]. */
    fun onRemoteTextField(field: RemoteTextField?) {}
}

/** The on-disk artwork cache (posters, heroes, logos, screenshots), shared by every host. */
class ArtCacheControl internal constructor(private val cache: io.github.fenyx.nebula.engine.internal.ArtCache) {
    /** Size limit in bytes; least recently used art is evicted beyond it. */
    var limitBytes: Long
        get() = cache.maxBytes
        set(value) { cache.maxBytes = value }

    /** Bytes currently on disk. Does disk I/O; call off the main thread. */
    fun usedBytes(): Long = cache.sizeBytes()

    fun clear() = cache.clear()

    /** Forgets everything cached for [hostId], so the next load re-downloads it. */
    fun clearHost(hostId: String) = cache.clearHost(hostId)

    /** Forgets [appId]'s artwork on [hostId] (every [ArtKind]). */
    fun clearApp(hostId: String, appId: String) =
        ArtKind.entries.forEach { cache.remove(io.github.fenyx.nebula.engine.internal.ArtCache.key(hostId, "art", appId, it.wire)) }
}
