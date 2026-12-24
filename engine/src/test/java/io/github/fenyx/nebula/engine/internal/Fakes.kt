package io.github.fenyx.nebula.engine.internal

import com.limelight.nvstream.http.ComputerDetails
import com.limelight.nvstream.http.NvApp
import com.limelight.nvstream.http.PairingManager
import io.github.fenyx.nebula.engine.AddressCheck
import java.io.IOException

/** In-memory host that answers the way a Sunshine/Nova server would. */
class FakeBackend : HostBackend {
    var online = true
    var uuid = "host-1"
    var name = "Desk"
    var pairedOnHost = false
    var pairOutcome = PairOutcome(PairingManager.PairState.PAIRED, "nebula-phone", null)
    var pairError: Exception? = null
    var apps: List<NvApp> = emptyList()
    var novaJson: Map<String, String> = emptyMap()
    var novaBytes: Map<String, ByteArray> = emptyMap()
    var boxArt: ByteArray? = null
    var runningGameId = 0
    val pins = mutableListOf<String>()
    var boxArtCalls = 0
    var woken = 0

    /** Set to answer only at these addresses (the first one a host has wins); null answers everywhere. */
    var answersAt: List<String>? = null
    /** What serverinfo says is the PC's own address. */
    var localIp: String? = null
    /** The certificate the PC shows; null accepts whatever a client pinned. */
    var cert: java.security.cert.X509Certificate? = null
    var beforeAnswer: () -> Unit = {}
    var polls = 0
    var mac = "aa:bb:cc:dd:ee:ff"

    override fun poll(details: ComputerDetails): ComputerDetails? {
        polls++
        beforeAnswer()
        if (!online) return null
        if (details.serverCert != null && cert != null && details.serverCert !== cert) return null
        val at = answersAt
        val active = if (at == null) details.allAddresses().firstOrNull() ?: details.activeAddress
        else at.firstNotNullOfOrNull { a -> details.allAddresses().firstOrNull { it.address == a } } ?: return null
        return ComputerDetails().also {
            it.uuid = uuid
            it.name = name
            it.state = ComputerDetails.State.ONLINE
            it.activeAddress = active
            it.localAddress = localIp?.let { ip -> ComputerDetails.AddressTuple(ip, 47989) }
            it.macAddress = mac
            it.runningGameId = runningGameId
            // Like a real host: without the pinned certificate the poll is plain HTTP, which never says paired.
            it.pairState = if (pairedOnHost && details.serverCert != null) PairingManager.PairState.PAIRED else PairingManager.PairState.NOT_PAIRED
        }
    }

    override fun check(details: ComputerDetails, address: ComputerDetails.AddressTuple) =
        if (online && answersAt?.contains(address.address) != false) AddressCheck.ANSWERS else AddressCheck.NO_ANSWER

    override fun generatePin() = "1234"

    override fun isPaired(details: ComputerDetails) = pairedOnHost

    /** When set, [pair] blocks (like getservercert waiting for the PIN) until [cancelPair]. */
    var pairGate: java.util.concurrent.CountDownLatch? = null
    @Volatile var pairCancels = 0

    override fun pair(details: ComputerDetails, pin: String): PairOutcome {
        pins += pin
        pairGate?.let { gate ->
            gate.await(10, java.util.concurrent.TimeUnit.SECONDS)
            throw IOException("Canceled")
        }
        pairError?.let { throw it }
        if (pairOutcome.state == PairingManager.PairState.PAIRED) pairedOnHost = true
        return pairOutcome
    }

    override fun cancelPair(details: ComputerDetails) {
        pairCancels++
        pairGate?.countDown()
    }

    override fun unpair(details: ComputerDetails) {
        if (!online) throw IOException("offline")
        pairedOnHost = false
    }

    var appListCalls = 0
    override fun appList(details: ComputerDetails): List<NvApp> {
        appListCalls++
        if (!online) throw IOException("offline")
        return apps
    }

    override fun novaJson(details: ComputerDetails, path: String) = novaJson[path]

    override fun novaBytes(details: ComputerDetails, path: String) = novaBytes[path]

    /** Replies to POSTs by path; each body sent is recorded in [posted]. */
    var novaPostReplies: Map<String, String> = emptyMap()
    val posted = mutableListOf<Pair<String, String>>()
    var postRefusal: io.github.fenyx.nebula.engine.HostRefusedException? = null

    override fun novaPost(details: ComputerDetails, path: String, json: String): String? {
        posted += path to json
        postRefusal?.let { throw it }
        return novaPostReplies[path]
    }

    override fun boxArt(details: ComputerDetails, app: NvApp): ByteArray? {
        boxArtCalls++
        return boxArt
    }

    override fun wake(details: ComputerDetails) {
        woken++
    }

    var sleepRefusal: String? = null
    var slept = 0
    val commandsRun = mutableListOf<String>()

    override fun pcSleep(details: ComputerDetails): Boolean {
        if (!online) throw IOException("offline")
        sleepRefusal?.let { throw io.github.fenyx.nebula.engine.HostRefusedException(it, 403) }
        slept++
        return true
    }

    var quitResult: Boolean = true
    var quitError: Exception? = null
    var quits = 0

    override fun quitApp(details: ComputerDetails): Boolean {
        if (!online) throw IOException("offline")
        quitError?.let { throw it }
        quits++
        if (quitResult) runningGameId = 0
        return quitResult
    }

    override fun superCmd(details: ComputerDetails, cmdId: String): Boolean {
        if (!online) throw IOException("offline")
        commandsRun += cmdId
        return true
    }
}

class FakeStore : HostStore {
    val saved = linkedMapOf<String, ComputerDetails>()
    val pairNames = mutableMapOf<String, String>()

    override fun all() = saved.values.toList()
    override fun save(details: ComputerDetails) {
        saved[details.uuid!!] = details
    }
    override fun delete(details: ComputerDetails) {
        saved.remove(details.uuid)
    }
    override fun pairName(uuid: String) = pairNames[uuid].orEmpty()
    override fun savePairName(uuid: String, pairName: String) {
        pairNames[uuid] = pairName
    }
    val removedHosts = mutableSetOf<String>()
    override fun removed() = removedHosts.toSet()
    override fun setRemoved(uuid: String, removed: Boolean) {
        if (removed) removedHosts.add(uuid) else removedHosts.remove(uuid)
    }
    val appLists = mutableMapOf<String, String>()
    override fun appList(uuid: String) = appLists[uuid]
    override fun saveAppList(uuid: String, json: String?) {
        if (json == null) appLists.remove(uuid) else appLists[uuid] = json
    }
}

/** Minimal certificate; the repository only stores it and checks it for null. */
class FakeCert : java.security.cert.X509Certificate() {
    override fun getEncoded() = byteArrayOf(1)
    override fun verify(key: java.security.PublicKey?) = Unit
    override fun verify(key: java.security.PublicKey?, sigProvider: String?) = Unit
    override fun toString() = "FakeCert"
    override fun getPublicKey(): java.security.PublicKey? = null
    override fun checkValidity() = Unit
    override fun checkValidity(date: java.util.Date?) = Unit
    override fun getVersion() = 3
    override fun getSerialNumber(): java.math.BigInteger = java.math.BigInteger.ONE
    override fun getIssuerDN(): java.security.Principal? = null
    override fun getSubjectDN(): java.security.Principal? = null
    override fun getNotBefore() = java.util.Date(0)
    override fun getNotAfter() = java.util.Date(0)
    override fun getTBSCertificate() = byteArrayOf()
    override fun getSignature() = byteArrayOf()
    override fun getSigAlgName() = "none"
    override fun getSigAlgOID() = "0"
    override fun getSigAlgParams(): ByteArray? = null
    override fun getIssuerUniqueID(): BooleanArray? = null
    override fun getSubjectUniqueID(): BooleanArray? = null
    override fun getKeyUsage(): BooleanArray? = null
    override fun getBasicConstraints() = -1
    override fun hasUnsupportedCriticalExtension() = false
    override fun getCriticalExtensionOIDs(): MutableSet<String>? = null
    override fun getNonCriticalExtensionOIDs(): MutableSet<String>? = null
    override fun getExtensionValue(oid: String?): ByteArray? = null
}
