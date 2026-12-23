package io.github.fenyx.nebula.engine.internal

import com.limelight.nvstream.http.ComputerDetails
import com.limelight.nvstream.http.NvApp
import com.limelight.nvstream.http.PairingManager.PairState
import io.github.fenyx.nebula.engine.ArtKind
import io.github.fenyx.nebula.engine.HostState
import io.github.fenyx.nebula.engine.PairingFailure
import io.github.fenyx.nebula.engine.PairingState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.IOException
import java.net.UnknownHostException
import java.security.cert.X509Certificate

@OptIn(ExperimentalCoroutinesApi::class)
class HostRepositoryTest {
    @get:Rule val tmp = TemporaryFolder()

    private val backend = FakeBackend()
    private val store = FakeStore()

    private suspend fun TestScope.repo(art: ArtCache? = null) = HostRepository(
        backend, store, art, backgroundScope, StandardTestDispatcher(testScheduler),
    ).also { it.load() }

    /** A cert stand-in; the repository only stores and null-checks it. */
    private val cert: X509Certificate = FakeCert()

    private suspend fun HostRepository.addPaired(): String {
        val id = addManually("192.168.1.5").id
        backend.pairOutcome = PairOutcome(PairState.PAIRED, "nebula-phone", cert)
        pair(id, null).toList()
        return id
    }

    @Test fun `manual add polls, saves and publishes the host`() = runTest {
        val repo = repo()
        val host = repo.addManually("192.168.1.5:47989")

        assertEquals("host-1", host.id)
        assertEquals(HostState.ONLINE, host.state)
        assertFalse(host.paired)
        assertEquals(listOf("host-1"), repo.hostList.map { it.id })
        assertEquals("192.168.1.5", store.saved["host-1"]?.manualAddress?.address)
    }

    @Test(expected = IllegalArgumentException::class)
    fun `manual add rejects garbage`() = runTest {
        repo().addManually("not a host")
    }

    @Test(expected = IOException::class)
    fun `manual add fails when nothing answers`() = runTest {
        backend.online = false
        repo().addManually("192.168.1.5")
    }

    @Test fun `saved hosts load as unknown and refresh flips them offline`() = runTest {
        store.saved["host-1"] = ComputerDetails().apply {
            uuid = "host-1"
            name = "Desk"
            manualAddress = ComputerDetails.AddressTuple("10.0.0.2", 47989)
            state = ComputerDetails.State.ONLINE
        }
        val repo = repo()
        repo.load()
        assertEquals(HostState.UNKNOWN, repo.hostList.single().state)

        backend.online = false
        assertEquals(HostState.OFFLINE, repo.refresh("host-1")?.state)
        backend.online = true
        assertEquals(HostState.ONLINE, repo.refresh("host-1")?.state)
        assertNull(repo.refresh("nope"))
    }

    @Test fun `pairing emits pin, waits, then pairs and pins the certificate`() = runTest {
        val repo = repo()
        val id = repo.addManually("192.168.1.5").id
        backend.pairOutcome = PairOutcome(PairState.PAIRED, "nebula-phone", cert)

        val states = repo.pair(id).toList()

        assertEquals(listOf(PairingState.GeneratingPin("1234"), PairingState.WaitingForHost, PairingState.Paired), states)
        assertEquals(listOf("1234"), backend.pins)
        assertTrue(repo.hostList.single().paired)
        assertTrue(store.saved[id]?.serverCert === cert)
        assertEquals("nebula-phone", store.pairName(id))
    }

    @Test fun `pairing uses a caller supplied pin`() = runTest {
        val repo = repo()
        val id = repo.addManually("192.168.1.5").id
        val first = repo.pair(id, "9876").first()
        assertEquals(PairingState.GeneratingPin("9876"), first)
    }

    @Test fun `pairing failures map to reasons`() = runTest {
        val repo = repo()
        val id = repo.addManually("192.168.1.5").id

        backend.pairOutcome = PairOutcome(PairState.PIN_WRONG, "", null)
        assertEquals(PairingState.Failed(PairingFailure.WRONG_PIN), repo.pair(id).toList().last())

        backend.pairOutcome = PairOutcome(PairState.FAILED, "", null)
        backend.runningGameId = 881
        repo.refresh(id)
        assertEquals(PairingState.Failed(PairingFailure.HOST_BUSY), repo.pair(id).toList().last())

        backend.pairError = UnknownHostException("desk")
        assertEquals(PairingFailure.UNKNOWN_HOST, (repo.pair(id).toList().last() as PairingState.Failed).reason)

        backend.pairError = IOException("reset")
        assertEquals(PairingFailure.UNREACHABLE, (repo.pair(id).toList().last() as PairingState.Failed).reason)

        assertEquals(listOf(PairingState.Failed(PairingFailure.UNKNOWN_HOST)), repo.pair("missing").toList())
        assertFalse(repo.hostList.single().paired)
    }

    @Test fun `already paired host skips the pin`() = runTest {
        val repo = repo()
        val id = repo.addPaired()
        assertEquals(listOf(PairingState.Paired), repo.pair(id).toList())
    }

    @Test fun `unpair drops the certificate even when the host is unreachable`() = runTest {
        val repo = repo()
        val id = repo.addPaired()
        backend.online = false

        repo.unpair(id)

        assertFalse(repo.hostList.single().paired)
        assertNull(store.saved[id]?.serverCert)
    }

    @Test fun `forget removes the host`() = runTest {
        val repo = repo()
        val id = repo.addManually("192.168.1.5").id
        repo.forget(id)
        assertTrue(repo.hostList.isEmpty())
        assertTrue(store.saved.isEmpty())
    }

    private fun discovered() = ComputerDetails().apply { localAddress = ComputerDetails.AddressTuple("192.168.1.5", 47989) }

    @Test fun `discovery does not bring a removed host back, even after a restart`() = runTest {
        val repo = repo()
        repo.forget(repo.addManually("192.168.1.5").id)

        assertNull(repo.addDiscovered(discovered()))
        assertTrue(repo.hostList.isEmpty())

        val restarted = repo()
        assertTrue(restarted.removedNearby.first().isEmpty())
        assertNull(restarted.addDiscovered(discovered()))
        assertTrue(restarted.hostList.isEmpty())
        assertEquals(listOf("host-1"), restarted.removedNearby.first().map { it.id })
    }

    @Test fun `an offline host can be removed`() = runTest {
        val repo = repo()
        val id = repo.addManually("192.168.1.5").id
        backend.online = false
        repo.refresh(id)

        repo.forget(id)

        assertTrue(repo.hostList.isEmpty())
        assertTrue(repo.removedNearby.first().isEmpty())
    }

    @Test fun `a removed host comes back unpaired by its address or by restoring it`() = runTest {
        val repo = repo()
        val id = repo.addPaired()

        repo.forget(id)
        assertEquals(id, repo.addManually("192.168.1.5").id)
        assertTrue(repo.removedNearby.first().isEmpty())

        repo.forget(id)
        backend.online = false
        repo.restoreRemoved()
        assertTrue(repo.hostList.isEmpty())
        backend.online = true
        repo.restoreRemoved()
        assertFalse(repo.hostList.single().paired)
        assertTrue(repo.removedNearby.first().isEmpty())
        assertTrue(store.removedHosts.isEmpty())
    }

    @Test fun `wake needs a mac address`() = runTest {
        val repo = repo()
        val id = repo.addManually("192.168.1.5").id
        assertTrue(repo.wake(id))
        assertEquals(1, backend.woken)
        assertFalse(repo.wake("missing"))
    }

    @Test fun `nova hosts merge metadata into the app list`() = runTest {
        backend.apps = listOf(NvApp("Dota 2", 881, false))
        backend.novaJson = mapOf(
            NovaApi.CAPABILITIES to """{"nova":true,"version":"1","features":["apps"]}""",
            NovaApi.APPS to """[{"id":"steam-570","appid":881,"name":"Dota 2","has":{"hero":true}}]""",
        )
        val repo = repo()
        val id = repo.addPaired()
        repo.refresh(id)

        assertTrue(repo.hostList.single().isNova)
        val apps = repo.apps(id).first()
        assertEquals("steam-570", apps.single().novaId)
        assertEquals(setOf(ArtKind.HERO), apps.single().availableArt)
    }

    @Test fun `game profiles are read and changed through the nova profile api`() = runTest {
        backend.apps = listOf(NvApp("Cyberpunk 2077", 881, false))
        val reply = """{"profile":{"fps_cap":60,"fsr":2,"vkbasalt":false,"vkbasalt_cas":50,"mangohud":false,"bitrate_kbps":40000,"power":"performance"},"launcher":"proton","applies":true,"can_edit":true}"""
        backend.novaJson = mapOf(
            NovaApi.CAPABILITIES to """{"nova":true,"version":"0.3","features":["apps","app_profiles"]}""",
            NovaApi.APPS to """[{"id":"0123456789abcdef","appid":881,"name":"Cyberpunk 2077"}]""",
            NovaApi.profile("0123456789abcdef") to reply,
        )
        backend.novaPostReplies = mapOf(NovaApi.profile("0123456789abcdef") to reply.replace("\"fps_cap\":60", "\"fps_cap\":90"))
        val repo = repo()
        val id = repo.addPaired()
        repo.refresh(id)
        repo.loadApps(id)

        val p = repo.appProfile(id, "881")!!
        assertEquals(60, p.fpsCap)
        assertEquals(40_000, p.bitrateKbps)
        assertEquals(io.github.fenyx.nebula.engine.HostPowerMode.PERFORMANCE, p.power)

        assertEquals(90, repo.setAppProfile(id, "881", mapOf("fps_cap" to 90)).fpsCap)
        assertEquals(NovaApi.profile("0123456789abcdef") to """{"fps_cap":90}""", backend.posted.single())
        assertNull(repo.appProfile(id, "999"))
    }

    @Test fun `reports post to the nova reports api and fail softly`() = runTest {
        val repo = repo()
        val id = repo.addPaired()
        assertFalse(repo.sendReport(id, "{}")) // host without the endpoint (null reply)
        backend.novaPostReplies = mapOf(NovaApi.REPORTS to """{"stored":"x.json"}""")
        assertTrue(repo.sendReport(id, """{"kind":"crash"}"""))
        assertEquals(NovaApi.REPORTS to """{"kind":"crash"}""", backend.posted.last())
        backend.postRefusal = io.github.fenyx.nebula.engine.HostRefusedException("too many reports", 429)
        assertFalse(repo.sendReport(id, "{}"))
        assertFalse(repo.sendReport("unknown", "{}"))
    }

    @Test fun `hosts without app_profiles have no game profile`() = runTest {
        backend.apps = listOf(NvApp("Dota 2", 881, false))
        backend.novaJson = mapOf(
            NovaApi.CAPABILITIES to """{"nova":true,"version":"0.2","features":["apps"]}""",
            NovaApi.APPS to """[{"id":"steam-570","appid":881,"name":"Dota 2"}]""",
            NovaApi.profile("steam-570") to """{"profile":{}}""",
        )
        val repo = repo()
        val id = repo.addPaired()
        repo.refresh(id)
        assertNull(repo.appProfile(id, "881"))
    }

    @Test fun `plain hosts are never probed before pairing`() = runTest {
        backend.novaJson = mapOf(NovaApi.CAPABILITIES to """{"nova":true}""")
        val repo = repo()
        repo.addManually("192.168.1.5")
        assertFalse(repo.hostList.single().isNova)
    }

    @Test fun `art prefers nova, falls back to box art and is cached on disk`() = runTest {
        backend.apps = listOf(NvApp("Dota 2", 881, false), NvApp("Notepad", 7, false))
        backend.novaJson = mapOf(
            NovaApi.CAPABILITIES to """{"nova":true}""",
            NovaApi.APPS to """[{"id":"steam-570","appid":881,"name":"Dota 2","has":{"hero":true}}]""",
        )
        backend.novaBytes = mapOf(NovaApi.art("steam-570", ArtKind.HERO) to byteArrayOf(1, 2))
        backend.boxArt = byteArrayOf(9)
        val repo = repo(ArtCache(tmp.newFolder("art")))
        val id = repo.addPaired()
        repo.loadApps(id)

        assertArrayEquals(byteArrayOf(1, 2), repo.loadArt(id, "881", ArtKind.HERO))
        assertArrayEquals(byteArrayOf(9), repo.loadArt(id, "7", ArtKind.POSTER))
        assertArrayEquals(byteArrayOf(9), repo.loadArt(id, "7", ArtKind.POSTER))
        assertEquals(1, backend.boxArtCalls)
        assertNull(repo.loadArt(id, "7", ArtKind.LOGO))
    }

    @Test fun `app list failures emit nothing instead of an empty list`() = runTest {
        val repo = repo()
        val id = repo.addManually("192.168.1.5").id
        backend.online = false
        assertNull(repo.loadApps(id))
    }

    @Test fun `hosts are not published until the saved list has loaded`() = runTest {
        store.saved["host-1"] = ComputerDetails().apply { uuid = "host-1"; name = "Desk" }
        val repo = HostRepository(backend, store, null, backgroundScope, StandardTestDispatcher(testScheduler))
        val first = async { repo.hosts.first() }
        runCurrent()
        assertFalse("an empty list before load() reads as 'no PCs'", first.isCompleted)
        repo.load()
        assertEquals(listOf("host-1"), first.await().map { it.id })
    }

    @Test fun `an unreachable host with no saved list emits an empty list instead of nothing`() = runTest {
        val repo = repo()
        val id = repo.addManually("192.168.1.5").id
        backend.online = false
        assertEquals(emptyList<Any>(), withTimeout(30_000) { repo.apps(id).first() })
    }

    @Test fun `the last app list is saved and shown first while the host is unreachable`() = runTest {
        backend.apps = listOf(NvApp("Dota 2", 881, false))
        backend.runningGameId = 881
        val id = repo().run { addManually("192.168.1.5").id.also { apps(it).first() } }

        // Next launch: the PC sleeps.
        backend.online = false
        val repo = repo()
        val apps = withTimeout(30_000) { repo.apps(id).first() }
        assertEquals(listOf("Dota 2"), apps.map { it.name })
        assertFalse("a saved list can't say what runs now", apps.single().running)
    }

    @Test fun `forget drops the saved app list`() = runTest {
        backend.apps = listOf(NvApp("Dota 2", 881, false))
        val repo = repo()
        val id = repo.addManually("192.168.1.5").id
        repo.apps(id).first()
        repo.forget(id)
        assertTrue(store.appLists.isEmpty())
    }

    @Test fun `the app list is fetched again as soon as the host answers`() = runTest {
        backend.apps = listOf(NvApp("Dota 2", 881, false))
        val repo = repo()
        val id = repo.addManually("192.168.1.5").id
        backend.online = false
        repo.refresh(id)
        val seen = mutableListOf<List<String>>()
        backgroundScope.launch { repo.apps(id).collect { l -> seen += l.map { it.name } } }
        runCurrent()
        assertEquals(listOf(emptyList<String>()), seen)

        backend.online = true
        repo.refresh(id) // Retry / Wake found it
        advanceTimeBy(1_000) // well inside the 10 s poll interval
        runCurrent()
        assertEquals(listOf("Dota 2"), seen.last())
    }

    @Test fun `leaving the pin screen frees the host for the next attempt`() = runTest {
        // A real dispatcher: the fake blocks its thread like getservercert does.
        val repo = HostRepository(backend, store, null, backgroundScope, Dispatchers.IO).also { it.load() }
        val id = repo.addManually("192.168.1.5").id
        backend.pairGate = java.util.concurrent.CountDownLatch(1)
        val screen = launch(Dispatchers.Default) { repo.pair(id).collect {} }
        withContext(Dispatchers.Default) { withTimeout(5_000) { while (backend.pins.isEmpty()) delay(10) } }

        screen.cancelAndJoin() // Back
        assertEquals(1, backend.pairCancels)

        backend.pairGate = null
        backend.pairOutcome = PairOutcome(PairState.PAIRED, "nebula-phone", cert)
        assertEquals(PairingState.Paired, withContext(Dispatchers.Default) { withTimeout(5_000) { repo.pair(id).toList().last() } })
    }

    @Test fun `a pin nobody enters times out and frees the host`() = runTest {
        val repo = HostRepository(backend, store, null, backgroundScope, Dispatchers.IO, pairTimeoutMs = 200).also { it.load() }
        val id = repo.addManually("192.168.1.5").id
        backend.pairGate = java.util.concurrent.CountDownLatch(1)
        val last = withContext(Dispatchers.Default) { withTimeout(5_000) { repo.pair(id).toList().last() } }
        assertEquals(PairingFailure.FAILED, (last as PairingState.Failed).reason)
        assertEquals(1, backend.pairCancels)
        backend.pairGate = null
        assertEquals(PairingState.Paired, withContext(Dispatchers.Default) { repo.pair(id).toList().last() })
    }

    @Test fun `an offline pc gets no pin, even with a last known address`() = runTest {
        val repo = repo()
        val id = repo.addManually("192.168.1.5").id // has an active address now
        backend.online = false
        assertEquals(listOf(PairingState.Failed(PairingFailure.UNREACHABLE)), repo.pair(id).toList())
    }

    @Test fun `screens showing the same games share one poll`() = runTest {
        val repo = repo()
        val id = repo.addManually("192.168.1.5").id
        val before = backend.appListCalls
        val screens = List(4) { backgroundScope.launch { repo.apps(id).collect {} } }
        advanceTimeBy(9_000)
        assertEquals(1, backend.appListCalls - before)
        advanceTimeBy(10_000)
        assertEquals(2, backend.appListCalls - before)

        screens.forEach { it.cancelAndJoin() }
        advanceTimeBy(60_000)
        assertEquals("no polling once every screen is gone", 2, backend.appListCalls - before)

        repo.apps(id).first()
        runCurrent()
        backgroundScope.launch { repo.apps(id).collect {} }
        runCurrent()
        assertTrue("a new screen asks again", backend.appListCalls - before >= 3)
    }
}
