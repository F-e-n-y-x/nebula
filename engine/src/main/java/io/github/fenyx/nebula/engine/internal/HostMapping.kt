package io.github.fenyx.nebula.engine.internal

import com.limelight.nvstream.http.ComputerDetails
import com.limelight.nvstream.http.PairingManager
import com.limelight.utils.NetHelper
import io.github.fenyx.nebula.engine.AddressKind
import io.github.fenyx.nebula.engine.Host
import io.github.fenyx.nebula.engine.HostAddress
import io.github.fenyx.nebula.engine.HostState
import io.github.fenyx.nebula.engine.NovaCapabilities
import okhttp3.HttpUrl

const val DEFAULT_HTTP_PORT = 47989

/**
 * Parses what a user types into "Add host": `host`, `host:port`, `[v6]`, `[v6]:port` or a bare
 * IPv6 literal; a pasted web address works too. Returns null for blank or malformed input.
 */
fun parseHostAddress(raw: String): ComputerDetails.AddressTuple? {
    val input = raw.trim().replace(Regex("^https?://", RegexOption.IGNORE_CASE), "").substringBefore('/')
    if (input.isEmpty() || input.any { it.isWhitespace() }) return null

    val (host, portText) = when {
        input.startsWith("[") -> {
            val close = input.indexOf(']')
            if (close <= 1) return null
            val rest = input.substring(close + 1)
            when {
                rest.isEmpty() -> input.substring(1, close) to null
                rest.startsWith(":") -> input.substring(1, close) to rest.substring(1)
                else -> return null
            }
        }
        input.count { it == ':' } > 1 -> input to null // bare IPv6 literal
        ':' in input -> input.substringBefore(':') to input.substringAfter(':')
        else -> input to null
    }
    val clean = canonicalHost(host) ?: return null
    val port = if (portText == null) DEFAULT_HTTP_PORT else portText.toIntOrNull()?.takeIf { it in 1..65535 } ?: return null
    return ComputerDetails.AddressTuple(clean, port)
}

/** One spelling per address (lower case, short IPv6), so the same one is recognised; null when it can't be a host. */
private fun canonicalHost(host: String): String? {
    if (host.isEmpty()) return null
    // 192.168.1 or 192.168.1.300: a slip of the finger, not a name.
    if (host.all { it.isDigit() || it == '.' } && !NetHelper.isIpLiteral(host)) return null
    return runCatching { HttpUrl.Builder().scheme("http").host(host).build().host }.getOrNull()
}

/** [canonicalHost] for an address that was found automatically (kept as it is when that fails). */
internal fun ComputerDetails.AddressTuple.canonical() = ComputerDetails.AddressTuple(canonicalHost(address) ?: address, port)

internal fun ComputerDetails.AddressTuple.toHostAddress(kind: AddressKind) = HostAddress(address, port, kind)

/** Maps V+'s mutable [ComputerDetails] into the engine's immutable [Host]. */
fun ComputerDetails.toHost(nova: NovaCapabilities?): Host {
    val addresses = allAddresses().map {
        it.toHostAddress(
            when (it) {
                in userAddresses -> AddressKind.MANUAL
                localAddress -> AddressKind.LOCAL
                remoteAddress -> AddressKind.REMOTE
                else -> AddressKind.IPV6
            },
        )
    }.sortedBy { it.network }
    val active = activeAddress?.let { a -> addresses.firstOrNull { it.address == a.address && it.port == a.port } }
    return Host(
        id = uuid.orEmpty(),
        name = name ?: activeAddress?.address ?: "Unknown host",
        addresses = addresses,
        activeAddress = active,
        state = when (state) {
            ComputerDetails.State.ONLINE -> HostState.ONLINE
            ComputerDetails.State.OFFLINE -> HostState.OFFLINE
            else -> HostState.UNKNOWN
        },
        // A pinned server certificate is what makes a host usable, even while it's offline.
        paired = pairState == PairingManager.PairState.PAIRED || (pairState == null && serverCert != null),
        isNova = nova != null,
        novaCapabilities = nova,
        runningAppId = runningGameId.takeIf { it != 0 && state == ComputerDetails.State.ONLINE },
        macAddress = macAddress?.takeIf { it != "00:00:00:00:00:00" },
    )
}
