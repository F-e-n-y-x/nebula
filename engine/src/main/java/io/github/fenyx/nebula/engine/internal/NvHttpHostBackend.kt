package io.github.fenyx.nebula.engine.internal

import com.limelight.LimeLog
import com.limelight.nvstream.http.ComputerDetails
import com.limelight.nvstream.http.HostHttpResponseException
import io.github.fenyx.nebula.engine.AddressCheck
import io.github.fenyx.nebula.engine.HostRefusedException
import io.github.fenyx.nebula.engine.OtherHostException
import com.limelight.nvstream.http.LimelightCryptoProvider
import com.limelight.nvstream.http.MAX_PICTURE_BYTES
import com.limelight.nvstream.http.NvApp
import com.limelight.nvstream.http.NvHTTP
import com.limelight.nvstream.http.PairingManager
import com.limelight.nvstream.http.bytes
import com.limelight.nvstream.http.text
import com.limelight.nvstream.wol.WakeOnLanSender
import io.github.fenyx.nebula.engine.PairingIdentity
import java.io.FileNotFoundException
import java.io.IOException
import java.security.cert.CertificateException
import java.util.concurrent.Executors
import javax.net.ssl.SSLException
import javax.net.ssl.SSLPeerUnverifiedException

/** GameStream/Nova over NvHTTP, authenticated with this device's client certificate. */
class NvHttpHostBackend(
    private val uniqueId: () -> String,
    private val clientName: () -> String,
    private val crypto: LimelightCryptoProvider,
    /** Who is pairing (sent as devicename/clientapp/clientver/clientform); null sends the stock name. */
    private val pairingIdentity: () -> PairingIdentity? = { null },
) : HostBackend {

    private val pollExecutor = Executors.newCachedThreadPool { r ->
        Thread(r, "nebula-poll").apply { isDaemon = true }
    }

    private fun http(details: ComputerDetails, address: ComputerDetails.AddressTuple? = null): NvHTTP {
        val target = address ?: details.activeAddress ?: throw IOException("No active address for ${details.name}")
        val reusePort = details.httpsPort != 0 && target == details.activeAddress
        return NvHTTP(
            target,
            if (reusePort) details.httpsPort else 0,
            uniqueId(),
            clientName(),
            details.serverCert,
            crypto,
        )
    }

    override fun poll(details: ComputerDetails): ComputerDetails? {
        val active = details.activeAddress
        return AddressRace.run(details.allAddresses(), active, pollExecutor, POLL_TIMEOUT_MS) { address ->
            try {
                ask(details, address).also { it.activeAddress = address }
            } catch (e: Exception) {
                null
            }
        }
    }

    override fun check(details: ComputerDetails, address: ComputerDetails.AddressTuple): AddressCheck = try {
        ask(details, address)
        AddressCheck.ANSWERS
    } catch (e: OtherHostException) {
        AddressCheck.OTHER_HOST
    } catch (e: Exception) {
        AddressCheck.NO_ANSWER
    }

    /**
     * The serverinfo at [address], only if it comes from [details]: once paired that is proven by the
     * pinned certificate (NvHTTP refuses any other), before that the id is all there is.
     */
    private fun ask(details: ComputerDetails, address: ComputerDetails.AddressTuple): ComputerDetails {
        val likelyOnline = details.state == ComputerDetails.State.ONLINE && address == details.activeAddress
        val fresh = try {
            http(details, address).getComputerDetails(likelyOnline)
        } catch (e: SSLException) {
            if (e is SSLPeerUnverifiedException || generateSequence<Throwable>(e) { it.cause }.any { it is CertificateException }) {
                throw OtherHostException("$address has another certificate than ${details.name}")
            }
            throw e
        }
        if (details.uuid != null && details.uuid != fresh.uuid) throw OtherHostException("$address is ${fresh.name}, not ${details.name}")
        return fresh
    }

    override fun generatePin(): String = PairingManager.generatePinString()

    override fun isPaired(details: ComputerDetails): Boolean =
        http(details).getPairState() == PairingManager.PairState.PAIRED

    /** The NvHTTP of each pairing in progress, by host UUID, so [cancelPair] can abort its calls. */
    private val pairings = java.util.concurrent.ConcurrentHashMap<String, NvHTTP>()

    override fun pair(details: ComputerDetails, pin: String): PairOutcome {
        val http = http(details).also { it.pairingIdentity = pairingIdentity() }
        val key = details.uuid.orEmpty()
        pairings[key] = http
        try {
            val result = http.pairingManager.pair(http.getServerInfo(true), pin)
            return PairOutcome(result.state, result.pairName, http.pairingManager.pairedCert)
        } finally {
            pairings.remove(key, http)
        }
    }

    override fun cancelPair(details: ComputerDetails) {
        pairings[details.uuid.orEmpty()]?.cancelCalls()
    }

    override fun unpair(details: ComputerDetails) {
        http(details).unpair()
    }

    override fun appList(details: ComputerDetails): List<NvApp> = http(details).getAppList()

    override fun novaJson(details: ComputerDetails, path: String): String? = try {
        http(details).novaGet(path).use { it.text() }
    } catch (e: FileNotFoundException) {
        null
    }

    override fun novaPost(details: ComputerDetails, path: String, json: String): String? = try {
        http(details).novaPost(path, json)
    } catch (e: FileNotFoundException) {
        null
    } catch (e: com.limelight.nvstream.http.HostHttpResponseException) {
        throw io.github.fenyx.nebula.engine.HostRefusedException(e.getErrorMessage(), e.getErrorCode())
    }

    override fun novaBytes(details: ComputerDetails, path: String): ByteArray? = try {
        http(details).novaGet(path).use { it.bytes(MAX_PICTURE_BYTES) }
    } catch (e: FileNotFoundException) {
        null
    }

    override fun boxArt(details: ComputerDetails, app: NvApp): ByteArray? = try {
        http(details).getBoxArt(app).use { it.bytes(MAX_PICTURE_BYTES) }
    } catch (e: Exception) {
        LimeLog.info("Box art unavailable for ${app.appName}: ${e.message}")
        null
    }

    override fun wake(details: ComputerDetails) {
        WakeOnLanSender.sendWolPacket(details)
    }

    override fun pcSleep(details: ComputerDetails): Boolean = refusalsMapped { http(details).pcSleep() }

    override fun quitApp(details: ComputerDetails): Boolean = try {
        refusalsMapped { http(details).quitApp() }
    } catch (e: HostHttpResponseException) {
        // NvHTTP reports 599 when the host said yes but the app is still running.
        if (e.getErrorCode() == 599) throw HostRefusedException("The game is still running on the PC", 599) else throw e
    }

    override fun superCmd(details: ComputerDetails, cmdId: String): Boolean =
        refusalsMapped { http(details).sendSuperCmd(java.net.URLEncoder.encode(cmdId, "UTF-8")) }

    /** 401/403 (no permission) and 503 (busy) become [HostRefusedException]; a 404 means the host lacks the route. */
    private inline fun refusalsMapped(block: () -> Boolean): Boolean = try {
        block()
    } catch (e: HostHttpResponseException) {
        when (e.getErrorCode()) {
            401, 403 -> throw HostRefusedException(e.getErrorMessage().ifBlank { "Not allowed" }, e.getErrorCode())
            503, 409 -> throw HostRefusedException(e.getErrorMessage().ifBlank { "The PC is busy" }, e.getErrorCode())
            400, 404 -> throw HostRefusedException(e.getErrorMessage().ifBlank { "This PC doesn't support that" }, e.getErrorCode())
            else -> throw e
        }
    } catch (e: FileNotFoundException) {
        throw HostRefusedException("This PC doesn't support that", 404)
    }

    private companion object {
        const val POLL_TIMEOUT_MS = 8_000L
    }
}
