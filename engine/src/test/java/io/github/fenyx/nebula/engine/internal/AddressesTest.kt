package io.github.fenyx.nebula.engine.internal

import com.limelight.computers.ComputerDatabaseManager
import com.limelight.nvstream.http.ComputerDetails
import com.limelight.nvstream.http.ComputerDetails.AddressTuple
import com.limelight.nvstream.http.PairingManager.PairState
import io.github.fenyx.nebula.engine.AddressEdit
import io.github.fenyx.nebula.engine.AddressKind
import io.github.fenyx.nebula.engine.AddressNetwork
import io.github.fenyx.nebula.engine.HostState
import io.github.fenyx.nebula.engine.OtherHostException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.Executors

private const val HOME = "192.168.1.5"
private const val TAILSCALE = "100.101.102.103"
private const val INTERNET = "203.0.113.7"

/** Several addresses for one host: what kind they are, which is used, and how they are kept. */
@OptIn(ExperimentalCoroutinesApi::class)
class AddressesTest {
    private fun tuple(a: String, port: Int = 47989) = AddressTuple(a, port)

    // ---- Kinds and spelling ----

    @Test fun `addresses are named after their network`() {
        mapOf(
            AddressNetwork.HOME to listOf(HOME, "10.0.0.2", "172.16.0.1", "169.254.3.4", "fe80::1", "fe80::1%wlan0", "fd12:3456::1", "desk", "desk.local", "desk.lan"),
            AddressNetwork.TAILSCALE to listOf("100.64.0.0", TAILSCALE, "100.127.255.255", "fd7a:115c:a1e0::1", "desk.tail1234.ts.net", "Desk.Tail1234.TS.net."),
            AddressNetwork.INTERNET to listOf("100.63.255.255", "100.128.0.0", INTERNET, "2001:db8::1", "pc.example.com", "172.32.0.1"),
        ).forEach { (network, list) -> list.forEach { assertEquals(it, network, AddressNetwork.of(it)) } }
    }

    @Test fun `the same address in another spelling is the same`() {
        assertEquals(parseHostAddress("Desk.LAN"), parseHostAddress("desk.lan:47989"))
        assertEquals(parseHostAddress("FD7A:115C:A1E0:0:0:0:0:1"), parseHostAddress("[fd7a:115c:a1e0::1]"))
        assertEquals(tuple(HOME), parseHostAddress("https://$HOME/pin"))
        assertEquals(tuple(HOME), parseHostAddress("HTTP://$HOME"))
    }

    @Test fun `half typed addresses are refused`() =
        listOf("192.168.1", "192.168.1.300", "192.168.1.5.", "1:2:3", "fe80::1%wlan0", "a b", "pc?x", "desk:").forEach { assertNull(it, parseHostAddress(it)) }

    @Test fun `text can be typed back in`() =
        listOf(tuple(HOME), tuple(HOME, 48010), tuple("fd12::1"), tuple("fd12::1", 48010), tuple("desk.lan", 5000)).forEach {
            assertEquals(it, parseHostAddress(it.toHostAddress(AddressKind.MANUAL).text))
        }

    // ---- Choosing ----

    private val executor = Executors.newCachedThreadPool()

    private fun race(delays: Map<String, Long?>, current: String? = null): Pair<String?, Long> {
        val start = System.nanoTime()
        val won = AddressRace.run(delays.keys.map(::tuple), current?.let(::tuple), executor, 3_000) { a ->
            try {
                Thread.sleep(delays[a.address] ?: 10_000) // null: nobody there
                ComputerDetails().apply { activeAddress = a }
            } catch (e: InterruptedException) {
                null
            }
        }
        return won?.activeAddress?.address to (System.nanoTime() - start) / 1_000_000
    }

    @Test fun `home beats tailscale beats internet, even when a little slower`() {
        assertEquals(HOME, race(mapOf(INTERNET to 0, TAILSCALE to 20, HOME to 100)).first)
        assertEquals(TAILSCALE, race(mapOf(INTERNET to 0, TAILSCALE to 100)).first)
    }

    @Test fun `among equals the fastest wins, and the one in use wins near ties`() {
        assertEquals("10.0.0.2", race(mapOf(HOME to 200, "10.0.0.2" to 0)).first)
        fun answer(a: String, ms: Long) = AddressRace.Answer(tuple(a), ms, ComputerDetails())
        val both = listOf(answer(HOME, 20), answer("10.0.0.2", 12))
        assertEquals("10.0.0.2", AddressRace.pick(both, null)?.address?.address)
        assertEquals(HOME, AddressRace.pick(both, tuple(HOME))?.address?.address)
        assertEquals("10.0.0.2", AddressRace.pick(listOf(answer(HOME, 90), both[1]), tuple(HOME))?.address?.address)
    }

    @Test fun `a dead address doesn't hold up a working one`() {
        val (won, ms) = race(mapOf(HOME to null, TAILSCALE to 0))
        assertEquals(TAILSCALE, won)
        assertTrue("took $ms ms", ms < 1_500)
        val (home, homeMs) = race(mapOf(HOME to 0, TAILSCALE to null, INTERNET to null))
        assertEquals(HOME, home)
        assertTrue("took $homeMs ms", homeMs < 250)
    }

    @Test fun `nothing answers`() {
        assertNull(AddressRace.run(listOf(tuple(HOME), tuple(TAILSCALE)), null, executor, 3_000) { null })
        assertNull(AddressRace.run(emptyList(), null, executor, 3_000) { null })
    }

    // ---- Saving ----

    @Test fun `addresses survive saving`() {
        val d = ComputerDetails().apply {
            localAddress = tuple(HOME)
            userAddresses = listOf(tuple(TAILSCALE), tuple("pc.example.com", 5000))
            removedAddresses = setOf(tuple("10.0.0.9"))
            ipv6Address = tuple("2001:db8::1")
            activeAddress = tuple(TAILSCALE)
            httpsPort = 47984
        }
        val back = ComputerDetails().also { ComputerDatabaseManager.readAddresses(JSONObject(ComputerDatabaseManager.addressesToJson(d).toString()), it) }
        assertEquals(d.userAddresses, back.userAddresses)
        assertEquals(d.removedAddresses, back.removedAddresses)
        assertEquals(d.allAddresses(), back.allAddresses())
        assertEquals(d.activeAddress, back.activeAddress)
        assertEquals(47984, back.httpsPort)
    }

    @Test fun `a PC saved by an older version keeps every address`() {
        val old = """{"local":{"address":"$HOME","port":47989},"remote":{"address":"$INTERNET","port":47989},
            "manual":{"address":"$TAILSCALE","port":48010},"ipv6":{"address":"2001:db8::1","port":47989},"ipv6Disabled":false,
            "httpsPort":47984,"lastActive":{"address":"$HOME","port":47989}}"""
        val d = ComputerDetails().also { ComputerDatabaseManager.readAddresses(JSONObject(old), it) }
        assertEquals(listOf(tuple(TAILSCALE, 48010)), d.userAddresses)
        assertEquals(setOf(tuple(HOME), tuple(INTERNET), tuple(TAILSCALE, 48010), tuple("2001:db8::1")), d.allAddresses().toSet())
        assertEquals(tuple(HOME), d.activeAddress)
        // And an older version still finds the first typed address.
        assertEquals(48010, ComputerDatabaseManager.addressesToJson(d).getJSONObject("manual").getInt("port"))
    }

    // ---- Repository ----

    private val backend = FakeBackend()
    private val store = FakeStore()
    private val cert = FakeCert()

    private suspend fun TestScope.repo() = HostRepository(backend, store, null, backgroundScope, StandardTestDispatcher(testScheduler)).also { it.load() }

    private suspend fun HostRepository.addPaired(at: String = HOME): String {
        val id = addManually(at).id
        backend.cert = cert
        backend.pairOutcome = PairOutcome(PairState.PAIRED, "nebula-phone", cert)
        pair(id).toList()
        return id
    }

    private fun HostRepository.texts() = hostList.single().addresses.map { it.text }

    @Test fun `add, change and remove, also while the PC is off`() = runTest {
        val repo = repo()
        val id = repo.addPaired()
        backend.online = false
        repo.refresh(id)

        assertEquals(AddressEdit.SAVED, repo.editAddress(id, null, "$TAILSCALE"))
        assertEquals(AddressEdit.SAVED, repo.editAddress(id, null, "pc.example.com:5000"))
        assertEquals(listOf(HOME, TAILSCALE, "pc.example.com:5000"), repo.texts())
        assertEquals(AddressEdit.SAVED, repo.editAddress(id, "pc.example.com:5000", "[2001:db8::1]:5000"))
        assertEquals(AddressEdit.SAVED, repo.editAddress(id, HOME, null))
        assertEquals(listOf(TAILSCALE, "[2001:db8::1]:5000"), repo.texts())
        assertEquals(store.saved[id]!!.userAddresses, repo.details(id)!!.userAddresses)
        assertTrue("still paired", repo.hostList.single().paired)
    }

    @Test fun `bad edits change nothing`() = runTest {
        val repo = repo()
        val id = repo.addPaired()
        assertEquals(AddressEdit.INVALID, repo.editAddress(id, null, "192.168.1"))
        assertEquals(AddressEdit.DUPLICATE, repo.editAddress(id, null, " $HOME:47989 "))
        assertEquals(AddressEdit.LAST_ONE, repo.editAddress(id, HOME, null))
        assertEquals(AddressEdit.SAVED, repo.editAddress(id, HOME, HOME))
        assertEquals(AddressEdit.UNKNOWN_HOST, repo.editAddress("nope", null, HOME))
        assertEquals(listOf(HOME), repo.texts())
    }

    @Test fun `the address that answers is used, and it moves with the device`() = runTest {
        val repo = repo()
        val id = repo.addPaired()
        repo.editAddress(id, null, TAILSCALE)
        runCurrent()
        assertEquals(HOME, repo.hostList.single().activeAddress?.text)

        backend.answersAt = listOf(TAILSCALE) // left home
        repo.onNetworkChanged()
        assertEquals(TAILSCALE, repo.refresh(id)?.activeAddress?.text)
        assertEquals(AddressNetwork.TAILSCALE, repo.hostList.single().activeAddress?.network)
        assertEquals(HostState.ONLINE, repo.hostList.single().state)
    }

    @Test fun `the PC's own Tailscale address is saved once, and stays away when removed`() = runTest {
        backend.novaJson = mapOf(
            NovaApi.CAPABILITIES to """{"nova":true,"version":"0.4.1","features":[],"addresses":[
                {"address":"192.168.7.7","kind":"lan","port":47989},{"address":"$INTERNET","port":47989},
                {"address":"$TAILSCALE","kind":"tailscale","port":47989}]}""",
        )
        val repo = repo()
        val id = repo.addPaired()
        repo.refresh(id)
        assertEquals(listOf(HOME, TAILSCALE), repo.texts())
        assertEquals("saved", listOf(tuple(HOME), tuple(TAILSCALE)), store.saved[id]!!.userAddresses)

        assertEquals(AddressEdit.SAVED, repo.editAddress(id, TAILSCALE, null))
        val restarted = repo() // asks for the capabilities again
        restarted.refresh(id)
        assertEquals(listOf(HOME), restarted.texts())
    }

    @Test fun `what the PC says over Tailscale doesn't replace its home address`() = runTest {
        val repo = repo()
        backend.localIp = HOME
        val id = repo.addPaired()
        repo.addDiscovered(ComputerDetails().apply { localAddress = tuple(HOME) })
        repo.editAddress(id, null, TAILSCALE)
        backend.answersAt = listOf(TAILSCALE)
        backend.localIp = TAILSCALE
        backend.mac = "00:00:00:00:00:00"
        repo.refresh(id)
        assertEquals(listOf(HOME, TAILSCALE), repo.texts())
        assertEquals("aa:bb:cc:dd:ee:ff", repo.hostList.single().macAddress)
    }

    @Test fun `reached through a forwarded port, the home address is learned`() = runTest {
        val repo = repo()
        backend.localIp = HOME
        repo.addPaired(INTERNET)
        assertEquals(listOf(HOME, INTERNET), repo.texts())
    }

    @Test fun `found addresses never touch typed ones, and removed ones stay away`() = runTest {
        val repo = repo()
        val id = repo.addPaired()
        repo.editAddress(id, null, TAILSCALE)
        repo.addDiscovered(ComputerDetails().apply { localAddress = tuple("10.0.0.2"); ipv6Address = tuple("2001:DB8:0:0:0:0:0:1") })
        assertEquals(listOf(HOME, "10.0.0.2", TAILSCALE, "2001:db8::1"), repo.texts())

        repo.editAddress(id, "10.0.0.2", null)
        repo.editAddress(id, HOME, null)
        repo.addDiscovered(ComputerDetails().apply { localAddress = tuple("10.0.0.2") })
        repo.addDiscovered(ComputerDetails().apply { localAddress = tuple(HOME) })
        assertEquals(listOf(TAILSCALE, "2001:db8::1"), repo.texts())

        // Typed again, it counts again.
        assertEquals(AddressEdit.SAVED, repo.editAddress(id, null, HOME))
        assertTrue(HOME in repo.texts())
    }

    @Test fun `an announced Tailscale or public address doesn't push out the home one`() = runTest {
        val repo = repo()
        repo.addDiscovered(ComputerDetails().apply { localAddress = tuple(HOME) })
        repo.addDiscovered(ComputerDetails().apply { localAddress = tuple(TAILSCALE) })
        assertEquals(listOf(HOME), repo.texts())
    }

    @Test fun `adding a known PC by another address keeps both`() = runTest {
        val repo = repo()
        repo.addPaired()
        val host = repo.addManually(TAILSCALE)
        assertEquals(listOf(HOME, TAILSCALE), host.addresses.map { it.text })
        assertTrue(host.paired)
    }

    @Test fun `a machine that only claims to be the paired PC is not added`() = runTest {
        val repo = repo()
        repo.addPaired()
        backend.cert = FakeCert() // same id, other certificate
        assertNull(repo.addDiscovered(ComputerDetails().apply { localAddress = tuple("10.0.0.66") }))
        assertThrows(OtherHostException::class.java) { kotlinx.coroutines.runBlocking { HostRepository(backend, store, null, this, kotlinx.coroutines.Dispatchers.IO).run { load(); addManually("10.0.0.66") } } }
        assertEquals(listOf(HOME), repo.texts())
        assertEquals(HOME, repo.hostList.single().activeAddress?.text)
    }

    @Test fun `an answer from before the network changed is dropped`() = runTest {
        val repo = repo()
        val id = repo.addPaired()
        backend.beforeAnswer = { backend.beforeAnswer = {}; repo.onNetworkChanged(); backend.online = false }
        assertEquals("the old network's failure doesn't count", HostState.ONLINE, repo.refresh(id)?.state)
        assertEquals(HostState.OFFLINE, repo.refresh(id)?.state)
    }

    @Test fun `removing a PC while it is being asked keeps it removed`() = kotlinx.coroutines.runBlocking<Unit> {
        val repo = HostRepository(backend, store, null, this, kotlinx.coroutines.Dispatchers.IO).also { it.load() }
        val id = repo.addPaired()
        repo.addManually(TAILSCALE)
        backend.answersAt = listOf(TAILSCALE) // so there is something new to save
        backend.beforeAnswer = { backend.beforeAnswer = {}; kotlinx.coroutines.runBlocking { repo.forget(id) } }
        repo.refresh(id)
        assertFalse(id in store.saved)
        assertTrue(repo.hostList.isEmpty())
    }

    @Test fun `a fresh answer isn't asked for twice before a stream`() = runTest {
        val repo = repo()
        val id = repo.addPaired()
        val before = backend.polls
        repo.refresh(id)
        repo.freshen(id)
        assertEquals(before + 1, backend.polls)
        repo.onNetworkChanged()
        repo.freshen(id)
        assertEquals(before + 2, backend.polls)
    }
}
