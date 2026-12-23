package io.github.fenyx.nebula.engine.internal

import com.limelight.nvstream.http.ComputerDetails
import com.limelight.nvstream.http.NvApp
import com.limelight.nvstream.http.PairingManager
import io.github.fenyx.nebula.engine.AddressCheck
import java.security.cert.X509Certificate

/** Result of a pairing exchange with a host. */
data class PairOutcome(
    val state: PairingManager.PairState,
    val pairName: String,
    val serverCert: X509Certificate?,
)

/**
 * Everything the engine asks of the network. [NvHttpHostBackend] is the real GameStream/Nova
 * implementation; tests use fakes. All calls block and must run off the main thread.
 */
interface HostBackend {
    /**
     * Asks every address of [details] at once; returns fresh details with the best address that
     * answered as this PC (its id and, once paired, its certificate) as activeAddress, or null.
     */
    fun poll(details: ComputerDetails): ComputerDetails?

    /** Asks one address, with the same identity check as [poll]. */
    fun check(details: ComputerDetails, address: ComputerDetails.AddressTuple): AddressCheck

    fun generatePin(): String

    /** True when the host already considers this client paired. */
    fun isPaired(details: ComputerDetails): Boolean

    /** Blocks until the PIN is entered on the host (getservercert has no read timeout); see [cancelPair]. */
    fun pair(details: ComputerDetails, pin: String): PairOutcome

    /** Aborts a [pair] call blocked on [details] (it then throws IOException). */
    fun cancelPair(details: ComputerDetails)

    fun unpair(details: ComputerDetails)

    fun appList(details: ComputerDetails): List<NvApp>

    /** Body of a /nova/v1 JSON endpoint, or null when the host doesn't implement it. */
    fun novaJson(details: ComputerDetails, path: String): String?

    /**
     * POST [json] to a /nova/v1 endpoint and return the reply body; null when the host doesn't
     * implement it. Throws [io.github.fenyx.nebula.engine.HostRefusedException] with the host's
     * message when it refuses (bad value, not allowed).
     */
    fun novaPost(details: ComputerDetails, path: String, json: String): String? = null

    /** Bytes of a /nova/v1 binary endpoint (art, screenshots), or null when absent. */
    fun novaBytes(details: ComputerDetails, path: String): ByteArray?

    fun boxArt(details: ComputerDetails, app: NvApp): ByteArray?

    fun wake(details: ComputerDetails)

    /** GET /pcsleep. True when the host accepted; throws HostRefusedException when it refused. */
    fun pcSleep(details: ComputerDetails): Boolean

    /**
     * GET /cancel: quits the app running on the host. True once the host closed it; throws
     * HostRefusedException when it refused or the app kept running, IOException when unreachable.
     */
    fun quitApp(details: ComputerDetails): Boolean

    /** GET /supercmd?cmdId=. True when the host ran it; throws HostRefusedException when it refused. */
    fun superCmd(details: ComputerDetails, cmdId: String): Boolean
}
