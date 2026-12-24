package io.github.fenyx.nebula.engine.framegen

import io.github.fenyx.nebula.engine.diagnostics.ProcessDeath
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SelfTestTest {
    private val phone = SelfTestEnvironment(35, listOf("arm64-v8a"), nativeLoaded = true)
    private val adreno830 = "vulkan=1 api=1.3.284 gpu=Adreno_(TM)_830 vendor=0x5143 driver=1 ahb=1 external_memory=1 dedicated=1 foreign_queue=1 ycbcr=1 robustness2=1 null_descriptor=1 fp16=1"
    private val dllOk = "lossless-dll-ok rcdata=100 generate_dxbc=4096B spirv=8192B"
    private fun bench(p95: Double) = "ok model=3.1 flow=1.00 size=640x352 frames=120 init_ms=180 first_ms=30.00 median_ms=%.2f p95_ms=%.2f max_ms=%.2f".format(p95 - 1, p95, p95 + 2)

    private fun eval(env: SelfTestEnvironment = phone, caps: String? = adreno830, dll: String? = dllOk, b: String? = bench(6.0), crashedAt: String? = null) =
        SelfTestEvaluator.evaluate(env, caps, dll, b, "fp", 1000L, crashedAt)

    @Test fun `a capable device passes with its frame time`() {
        val r = eval()
        assertEquals(SelfTestVerdict.PASSED, r.verdict)
        assertTrue(r.checks.all { it.passed })
        assertEquals(6.0, r.benchmark!!.p95Ms, 0.001)
        assertEquals("Adreno (TM) 830", r.gpu)
        assertTrue(r.summary, r.summary.startsWith("Supported"))
    }

    @Test fun `frame time decides passed, slow or failed`() {
        assertEquals(SelfTestVerdict.SLOW, eval(b = bench(14.0)).verdict)
        assertEquals(SelfTestVerdict.FAILED, eval(b = bench(25.0)).verdict)
    }

    @Test fun `old Android, 32-bit or x86 are unsupported before Vulkan is touched`() {
        assertEquals(SelfTestVerdict.UNSUPPORTED, eval(env = phone.copy(sdk = 28)).verdict)
        val x86 = eval(env = phone.copy(abis = listOf("x86_64")), caps = null)
        assertEquals(SelfTestVerdict.UNSUPPORTED, x86.verdict)
        assertTrue("no Vulkan check without the engine", x86.checks.none { it.id == "vulkan" })
        assertTrue(x86.summary, x86.summary.startsWith("Not supported on this device"))
    }

    @Test fun `missing Vulkan features are unsupported, naming the feature`() {
        assertEquals(SelfTestVerdict.UNSUPPORTED, eval(caps = adreno830.replace("ahb=1", "ahb=0")).verdict)
        assertEquals(SelfTestVerdict.UNSUPPORTED, eval(caps = "vulkan=1 api=1.0.61 gpu=Old").verdict)
        assertEquals(SelfTestVerdict.UNSUPPORTED, eval(caps = "vulkan=0 reason=no-loader").verdict)
    }

    @Test fun `a GPU without null descriptors is judged by the benchmark`() {
        val caps = adreno830.replace("robustness2=1 null_descriptor=1", "robustness2=0 null_descriptor=0")
        val mali = eval(caps = caps)
        assertEquals(SelfTestVerdict.PASSED, mali.verdict)
        assertTrue(mali.checks.single { it.id == "robustness2" }.detail.startsWith("using the built-in fallback; missing VK_EXT_robustness2"))
        assertEquals(SelfTestVerdict.FAILED, eval(caps = caps, b = "error=vkCreateDevice failed").verdict)
    }

    @Test fun `a failure names the missing Vulkan extension and the report text carries it in full`() {
        val noExt = eval(caps = adreno830.replace("external_memory=1", "external_memory=0"))
        assertEquals("ahb", noExt.firstFailure!!.id)
        assertEquals("missing VK_KHR_external_memory (ahb=1 external_memory=0 dedicated=1)", noExt.firstFailure!!.detail)
        val text = noExt.fullText()
        assertTrue(text, text.contains("FAIL Hardware-buffer import (VK_ANDROID_external_memory_android_hardware_buffer): missing VK_KHR_external_memory"))
        assertTrue(text, text.contains("raw caps: " + adreno830.replace("external_memory=1", "external_memory=0")))
        assertTrue(text, text.contains("GPU: Adreno (TM) 830"))
        // The raw lines survive the saved JSON.
        assertEquals(noExt.raw, SelfTestReport.fromJson(noExt.toJson())!!.raw)
    }

    @Test fun `DLL and benchmark problems are failures, not unsupported`() {
        assertEquals(SelfTestVerdict.FAILED, eval(dll = null).verdict)
        assertEquals(SelfTestVerdict.FAILED, eval(dll = "lossless-dll-probe-failed: generate-shader-missing").verdict)
        val b = eval(b = "error=vkCreateDevice failed")
        assertEquals(SelfTestVerdict.FAILED, b.verdict)
        assertEquals("vkCreateDevice failed", b.firstFailure!!.detail)
    }

    @Test fun `report round-trips through JSON and goes stale on another fingerprint`() {
        val r = eval()
        val back = SelfTestReport.fromJson(r.toJson())
        assertEquals(r, back)
        assertEquals(SelfTestVerdict.PASSED, SelfTestReport.verdictFor(r.toJson(), "fp"))
        assertEquals(SelfTestVerdict.NOT_RUN, SelfTestReport.verdictFor(r.toJson(), "other-dll"))
        assertEquals(SelfTestVerdict.NOT_RUN, SelfTestReport.verdictFor("not json", "fp"))
        assertEquals(SelfTestVerdict.NOT_RUN, SelfTestReport.verdictFor(null, "fp"))
    }

    @Test fun `benchmark line parsing`() {
        val b = BenchmarkResult.parse(bench(7.5))
        assertNotNull(b)
        assertEquals(640, b!!.width)
        assertEquals(352, b.height)
        assertEquals(6.5, b.medianMs, 0.001)
        assertEquals(null, BenchmarkResult.parse("error=x"))
        assertEquals(null, BenchmarkResult.parse("ok model=3.1"))
    }

    @Test fun `too slow settings give way to lighter ones that work`() {
        assertTrue(SelfTestEvaluator.tooSlow(bench(28.3)))
        assertFalse(SelfTestEvaluator.tooSlow(bench(14.0)))
        assertFalse(SelfTestEvaluator.tooSlow("error=x"))
        fun check(first: Double, lighter: Double?) =
            (machine().apply { start() }.done(SelfTestRaw(phone, adreno830, dllOk, bench(first), lighter?.let(::bench))) as SelfTestState.Done).report
        val better = check(28.3, 12.0)
        assertEquals(SelfTestVerdict.PASSED, better.verdict)
        assertTrue(better.needsLighter)
        assertTrue(better.summary, "12.0 ms" in better.summary && "lighter settings" in better.summary)
        assertTrue(better.checks.last().detail, "(28.3 ms)" in better.checks.last().detail && "50%" in better.checks.last().detail)
        assertTrue("the switch survives saving", SelfTestReport.fromJson(better.toJson())!!.needsLighter)
        val still = check(60.0, 30.0)
        assertEquals(SelfTestVerdict.FAILED, still.verdict)
        assertFalse(still.needsLighter)
        assertFalse(check(6.0, null).needsLighter)
    }

    // ---- State machine ----

    private fun machine() = SelfTestMachine("fp", phone) { 42L }

    @Test fun `machine runs stages then finishes once`() {
        val m = machine()
        assertEquals(SelfTestState.Running("environment"), m.start())
        assertEquals(SelfTestState.Running("benchmark"), m.stage("benchmark"))
        val done = m.done(SelfTestRaw(phone, adreno830, dllOk, bench(6.0))) as SelfTestState.Done
        assertEquals(SelfTestVerdict.PASSED, done.report.verdict)
        assertEquals(42L, done.report.finishedAtMs)
        // Late events after the finish change nothing.
        assertEquals(done, m.crashed())
        assertEquals(done, m.timedOut())
        assertEquals(done, m.stage("caps"))
    }

    @Test fun `a crash blames the running stage`() {
        fun crashIn(stage: String) = machine().apply { start(); stage(stage, caps = adreno830.takeIf { stage != "caps" }, dllProbe = dllOk.takeIf { stage == "benchmark" }) }.crashed() as SelfTestState.Done
        val caps = crashIn("caps").report
        assertEquals(SelfTestVerdict.UNSUPPORTED, caps.verdict)
        assertTrue(caps.firstFailure!!.detail.contains("crashed"))
        val dll = crashIn("dll").report
        assertEquals(SelfTestVerdict.FAILED, dll.verdict)
        assertEquals("dll", dll.firstFailure!!.id)
        val bench = crashIn("benchmark").report
        assertEquals(SelfTestVerdict.FAILED, bench.verdict)
        assertEquals("benchmark", bench.firstFailure!!.id)
        assertEquals(SelfTestVerdict.UNSUPPORTED, crashIn("environment").report.verdict)
    }

    @Test fun `a crash report keeps the real GPU data and says what crashed`() {
        val m = machine().apply { start(); stage("dll", caps = adreno830); stage("benchmark", caps = adreno830, dllProbe = dllOk) }
        val r = (m.crashed(ProcessDeath("SIGSEGV in vulkan.adreno.so", "SIGSEGV at 0x0\n#00 pc 1 vulkan.adreno.so")) as SelfTestState.Done).report
        assertEquals("Adreno (TM) 830", r.gpu)
        assertEquals("the benchmark crashed the test process: SIGSEGV in vulkan.adreno.so", r.firstFailure!!.detail)
        val text = r.fullText()
        assertTrue(text, text.contains("Vulkan 1.3.284 on Adreno (TM) 830"))
        assertTrue(text, text.contains("raw caps: $adreno830"))
        assertTrue(text, text.contains("#00 pc 1 vulkan.adreno.so"))
        assertEquals(r, SelfTestReport.fromJson(r.toJson()))
    }

    @Test fun `a process that Android stopped is not called a crash`() {
        val m = machine().apply { start(); stage("benchmark", caps = adreno830, dllProbe = dllOk) }
        val r = (m.crashed(ProcessDeath("Android ran out of memory", "reason 3", crashed = false)) as SelfTestState.Done).report
        assertEquals("the test process was stopped during this step: Android ran out of memory", r.firstFailure!!.detail)
    }

    @Test fun `timeout fails and a reply after it is ignored`() {
        val m = machine()
        m.start()
        m.stage("benchmark", caps = adreno830)
        val t = m.timedOut() as SelfTestState.Done
        assertEquals(SelfTestVerdict.FAILED, t.report.verdict)
        assertTrue(t.report.firstFailure!!.detail.contains("benchmark"))
        assertEquals("Adreno (TM) 830", t.report.gpu)
        assertEquals(t, m.done(SelfTestRaw(phone, adreno830, dllOk, bench(6.0))))
    }

    @Test fun `nothing happens before start`() {
        val m = machine()
        assertEquals(SelfTestState.Idle, m.crashed())
        assertEquals(SelfTestState.Idle, m.stage("caps"))
        assertFalse(m.state is SelfTestState.Done)
    }
}
