package io.github.f_e_n_y_x.nebula.diagnostics

import io.github.f_e_n_y_x.nebula.domain.model.Host
import io.github.f_e_n_y_x.nebula.domain.model.HostStatus
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

@OptIn(ExperimentalCoroutinesApi::class)
class CrashReportsTest {
    @get:Rule val tmp = TemporaryFolder()

    private var now = 1_760_000_000_000L
    private fun reports() = CrashReports(
        dir = tmp.root.resolve("reports"),
        facts = mapOf("app_version" to "0.4.4", "device" to "Google Pixel 7", "android" to "14 (API 34)"),
        settings = { mapOf("decoder" to "auto") },
        logTail = { pid -> "log of $pid" },
        connections = { "Start Game => failed (no video)" },
        wallMs = { now++ },
    )

    private fun host(id: String, status: HostStatus = HostStatus.ONLINE, paired: Boolean = true, features: Set<String>? = setOf("reports")) =
        Host(id, id, "10.0.0.2", status, paired, isNova = features != null, novaFeatures = features)

    @Test
    fun `the event ring keeps the newest lines`() {
        val r = reports()
        repeat(CrashReports.RING + 5) { r.event("line $it") }
        val events = r.events()
        assertEquals(CrashReports.RING, events.size)
        assertTrue(events.first().endsWith("line 5"))
        assertTrue(events.last().endsWith("line ${CrashReports.RING + 4}"))
    }

    @Test
    fun `a report carries the facts, stream, events and log, and old ones are pruned`() {
        val r = reports()
        r.stream = "VIRTUAL StreamSettings(fps=60)"
        r.event("connect: begin Start Game")
        val file = r.record("crash", "java.lang.IllegalStateException: boom", "at x.y(Z.kt:1)", pid = 42)!!
        val json = JSONObject(file.readText())
        assertEquals("crash", json.getString("kind"))
        assertEquals("0.4.4", json.getString("app_version"))
        assertEquals("Google Pixel 7", json.getString("device"))
        assertEquals("14 (API 34)", json.getString("android"))
        assertEquals("VIRTUAL StreamSettings(fps=60)", json.getString("stream"))
        assertEquals("auto", json.getJSONObject("settings").getString("decoder"))
        assertEquals("at x.y(Z.kt:1)", json.getString("stacktrace"))
        assertEquals("log of 42", json.getString("log"))
        assertTrue(json.getString("connections").contains("no video"))
        assertTrue(json.getJSONArray("events").getString(0).endsWith("connect: begin Start Game"))

        repeat(CrashReports.KEEP + 3) { r.record("stream_error", "lost $it") }
        val left = r.pending()
        assertEquals(CrashReports.KEEP, left.size)
        assertEquals("lost ${CrashReports.KEEP + 2}", JSONObject(left.last().readText()).getString("message"))
    }

    @Test
    fun `upload deletes what the host took and keeps the rest`() = runTest {
        val r = reports()
        r.record("crash", "a"); r.record("anr", "b")
        val sent = r.upload { body -> JSONObject(body).getString("message") == "a" }
        assertEquals(1, sent)
        assertEquals("b", JSONObject(r.pending().single().readText()).getString("message"))
    }

    @Test
    fun `only paired, online Nova hosts that take reports get them`() {
        assertTrue(CrashReports.takesReports(host("a")))
        assertTrue(CrashReports.takesReports(host("a", HostStatus.STREAMING)))
        assertFalse(CrashReports.takesReports(host("a", HostStatus.OFFLINE)))
        assertFalse(CrashReports.takesReports(host("a", paired = false)))
        assertFalse(CrashReports.takesReports(host("a", features = setOf("apps"))))
        assertFalse(CrashReports.takesReports(host("a", features = null)))
    }

    @Test
    fun `reports wait offline and go out when the host appears or a new one is filed`() = runTest {
        val r = reports().apply { sending.value = true }
        r.record("crash", "offline")
        val hosts = MutableStateFlow(listOf(host("pc", HostStatus.OFFLINE)))
        val sent = mutableListOf<Pair<String, String>>()
        r.startUploads(backgroundScope, hosts) { id, body -> sent += id to JSONObject(body).getString("message"); true }
        runCurrent()
        assertTrue(sent.isEmpty())

        hosts.value = listOf(host("old", features = setOf("apps")), host("pc"))
        runCurrent()
        assertEquals(listOf("pc" to "offline"), sent)

        r.record("stream_error", "later")
        runCurrent()
        assertEquals("pc" to "later", sent.last())
        assertTrue(r.pending().isEmpty())
    }

    @Test
    fun `nothing is sent until the user turns it on`() = runTest {
        val r = reports()
        r.record("crash", "kept here")
        val sent = mutableListOf<String>()
        r.startUploads(backgroundScope, MutableStateFlow(listOf(host("pc")))) { id, _ -> sent += id; true }
        runCurrent()
        assertTrue(sent.isEmpty())
        assertEquals(1, r.pending().size)

        r.sending.value = true
        runCurrent()
        assertEquals(listOf("pc"), sent)
    }

    @Test
    fun `a report names the version that crashed`() {
        assertEquals("0.5.1", CrashReports.crashedVersion("0.5.1".toByteArray(), 100, 200, "0.5.2"))
        // A process that noted nothing (the self-test, or versions before this one).
        assertEquals("before 0.5.2", CrashReports.crashedVersion(null, 100, 200, "0.5.2"))
        assertEquals("0.5.2", CrashReports.crashedVersion(null, 300, 200, "0.5.2"))
        val r = JSONObject(reports().record("native_crash", "x", appVersion = "0.4.3")!!.readText())
        assertEquals("0.4.3", r.getString("app_version"))
    }
}
