package io.github.fenyx.nebula.engine.framegen

import io.github.fenyx.nebula.engine.diagnostics.ProcessDeath
import org.json.JSONArray
import org.json.JSONObject

/** Outcome of the frame generation device check. */
enum class SelfTestVerdict {
    /** Never run, or run for another device, DLL or engine build. */
    NOT_RUN,
    /** Everything works and one generated frame fits comfortably in a 60 fps frame. */
    PASSED,
    /** Works, but generated frames take most of the frame budget; expect fallbacks. */
    SLOW,
    /** The device lacks something frame generation needs (Android, ABI or Vulkan feature). */
    UNSUPPORTED,
    /** The device should work but the engine, the DLL or the benchmark failed. */
    FAILED,
}

data class SelfTestCheck(val id: String, val title: String, val passed: Boolean, val detail: String)

/** Frame-time numbers from the synthetic LSFG benchmark, in milliseconds. */
data class BenchmarkResult(
    val model: String,
    val width: Int,
    val height: Int,
    val frames: Int,
    val initMs: Long,
    val medianMs: Double,
    val p95Ms: Double,
    val maxMs: Double,
) {
    companion object {
        /** Parses the native "ok model=3.1 size=640x360 ... p95_ms=8.1" line; null on "error=...". */
        fun parse(line: String?): BenchmarkResult? {
            if (line == null || !line.startsWith("ok")) return null
            val kv = keyValues(line)
            val size = kv["size"]?.split('x')
            return BenchmarkResult(
                model = kv["model"] ?: "?",
                width = size?.getOrNull(0)?.toIntOrNull() ?: 0,
                height = size?.getOrNull(1)?.toIntOrNull() ?: 0,
                frames = kv["frames"]?.toIntOrNull() ?: 0,
                initMs = kv["init_ms"]?.toLongOrNull() ?: 0,
                medianMs = kv["median_ms"]?.toDoubleOrNull() ?: return null,
                p95Ms = kv["p95_ms"]?.toDoubleOrNull() ?: return null,
                maxMs = kv["max_ms"]?.toDoubleOrNull() ?: 0.0,
            )
        }
    }
}

/** Parses "a=1 b=two" into a map; tokens without '=' are ignored. */
internal fun keyValues(line: String): Map<String, String> =
    line.trim().split(Regex("\\s+")).mapNotNull { t -> t.indexOf('=').takeIf { it > 0 }?.let { t.substring(0, it) to t.substring(it + 1) } }.toMap()

/** What the self-test measured, with a verdict; persisted as JSON under [FramegenKeys.SELF_TEST_REPORT]. */
data class SelfTestReport(
    val verdict: SelfTestVerdict,
    val checks: List<SelfTestCheck>,
    val benchmark: BenchmarkResult?,
    val gpu: String,
    val fingerprint: String,
    val finishedAtMs: Long,
    /** The probes' raw output lines ("caps", "dll", "benchmark"), for the copyable report. */
    val raw: Map<String, String> = emptyMap(),
) {
    /** The chosen settings were too slow and the lighter ones work: the runner switches to them. */
    val needsLighter: Boolean
        get() = RAW_TOO_SLOW in raw && (verdict == SelfTestVerdict.PASSED || verdict == SelfTestVerdict.SLOW)

    private val lighterNote get() = if (needsLighter) " · switched to lighter settings" else ""

    val summary: String
        get() = when (verdict) {
            SelfTestVerdict.PASSED -> "Supported" + (benchmark?.let { " · %.1f ms per generated frame".format(it.p95Ms) } ?: "") + lighterNote
            SelfTestVerdict.SLOW -> "Supported but slow" + (benchmark?.let { " · %.1f ms per generated frame".format(it.p95Ms) } ?: "") + lighterNote
            SelfTestVerdict.UNSUPPORTED -> "Not supported on this device" + (firstFailure?.let { ": ${it.title}" } ?: "")
            SelfTestVerdict.FAILED -> "Check failed" + (firstFailure?.let { ": ${it.detail}" } ?: "")
            SelfTestVerdict.NOT_RUN -> "Not checked yet"
        }

    val firstFailure: SelfTestCheck? get() = checks.firstOrNull { !it.passed }

    /**
     * The whole report as plain text, for "Copy details" and the app log: the verdict, every
     * requirement with its result (Vulkan feature and extension names included) and the probes'
     * raw output lines.
     */
    fun fullText(): String = buildString {
        appendLine("Nebula frame generation device check")
        appendLine("Result: $verdict · $summary")
        if (gpu.isNotEmpty()) appendLine("GPU: $gpu")
        appendLine("Build: ${fingerprint.substringBefore('|')}")
        appendLine("Engine: ${fingerprint.substringAfterLast('|')}")
        checks.forEach { c -> appendLine("${if (c.passed) "PASS" else "FAIL"} ${c.title}: ${c.detail}") }
        benchmark?.let { b -> appendLine("Benchmark: ${b.model} ${b.width}x${b.height} ${b.frames} frames, init ${b.initMs} ms, median %.2f ms, p95 %.2f ms, max %.2f ms".format(b.medianMs, b.p95Ms, b.maxMs)) }
        raw.forEach { (k, v) -> appendLine("raw $k: $v") }
    }.trimEnd()

    fun toJson(): String = JSONObject().apply {
        put("verdict", verdict.name)
        put("gpu", gpu)
        put("fingerprint", fingerprint)
        put("finishedAtMs", finishedAtMs)
        put("checks", JSONArray().apply {
            checks.forEach { c -> put(JSONObject().put("id", c.id).put("title", c.title).put("passed", c.passed).put("detail", c.detail)) }
        })
        if (raw.isNotEmpty()) put("raw", JSONObject().apply { raw.forEach { (k, v) -> put(k, v) } })
        benchmark?.let { b ->
            put("benchmark", JSONObject().put("model", b.model).put("width", b.width).put("height", b.height).put("frames", b.frames)
                .put("initMs", b.initMs).put("medianMs", b.medianMs).put("p95Ms", b.p95Ms).put("maxMs", b.maxMs))
        }
    }.toString()

    companion object {
        /** Raw line of the benchmark that was too slow, when lighter settings were tried after it. */
        const val RAW_TOO_SLOW = "benchmark_too_slow"

        fun fromJson(json: String?): SelfTestReport? = runCatching {
            val o = JSONObject(json ?: return null)
            val checks = o.getJSONArray("checks").let { a ->
                (0 until a.length()).map { i -> a.getJSONObject(i).let { SelfTestCheck(it.getString("id"), it.getString("title"), it.getBoolean("passed"), it.getString("detail")) } }
            }
            val bench = o.optJSONObject("benchmark")?.let { b ->
                BenchmarkResult(b.getString("model"), b.getInt("width"), b.getInt("height"), b.getInt("frames"), b.getLong("initMs"),
                    b.getDouble("medianMs"), b.getDouble("p95Ms"), b.getDouble("maxMs"))
            }
            val raw = o.optJSONObject("raw")?.let { r -> r.keys().asSequence().associateWith { k -> r.getString(k) } }.orEmpty()
            SelfTestReport(SelfTestVerdict.valueOf(o.getString("verdict")), checks, bench, o.optString("gpu"), o.getString("fingerprint"), o.optLong("finishedAtMs"), raw)
        }.getOrNull()

        /** The verdict that applies now: a report for another device, DLL or engine counts as not run. */
        fun verdictFor(json: String?, currentFingerprint: String): SelfTestVerdict {
            val r = fromJson(json) ?: return SelfTestVerdict.NOT_RUN
            return if (r.fingerprint == currentFingerprint) r.verdict else SelfTestVerdict.NOT_RUN
        }
    }
}

/** What the self-test process could see before touching Vulkan. */
data class SelfTestEnvironment(val sdk: Int, val abis: List<String>, val nativeLoaded: Boolean)

/**
 * Turns the raw probe outputs into checks and a verdict. Pure, so the rules are unit-tested:
 * the Android / ABI / Vulkan requirements come from the roadmap (Vulkan 1.1, AHB import, YCbCr
 * sampling, robustness2 null descriptors), the DLL must parse and translate, and one generated
 * frame must fit a 60 fps input frame ([FRAME_BUDGET_MS]).
 */
object SelfTestEvaluator {
    /** One input frame at 60 fps: LSFG must finish a generated frame within it. */
    const val FRAME_BUDGET_MS = 1000.0 / 60.0
    /** Above this share of the budget there is little headroom left: verdict SLOW. */
    const val SLOW_SHARE = 0.75
    /** Above this share LSFG cannot keep up at all: verdict FAILED. */
    const val FAIL_SHARE = 1.25

    /** True when a benchmark ran but can't keep up. */
    fun tooSlow(benchmark: String?): Boolean =
        BenchmarkResult.parse(benchmark)?.let { it.p95Ms / FRAME_BUDGET_MS > FAIL_SHARE } ?: false

    fun evaluate(
        env: SelfTestEnvironment,
        caps: String?,
        dllProbe: String?,
        benchmark: String?,
        fingerprint: String,
        nowMs: Long,
        crashedAt: String? = null,
        crash: ProcessDeath? = null,
        lighterBenchmark: String? = null,
    ): SelfTestReport {
        val checks = mutableListOf<SelfTestCheck>()
        val raw = buildMap {
            caps?.let { put("caps", it) }
            dllProbe?.let { put("dll", it) }
            (lighterBenchmark ?: benchmark)?.let { put("benchmark", it) }
            if (lighterBenchmark != null && benchmark != null) put(SelfTestReport.RAW_TOO_SLOW, benchmark)
            crashedAt?.let { put("crashed_at", it) }
            crash?.let { put("crash", it.details) }
        }
        fun ended(what: String, process: String = "the test process") = when {
            crash == null -> "$what crashed $process"
            crash.crashed -> "$what crashed $process: ${crash.summary}"
            else -> "$process was stopped during this step: ${crash.summary}"
        }
        fun add(id: String, title: String, ok: Boolean, detail: String) { checks += SelfTestCheck(id, title, ok, detail) }

        add("android", "Android 10 or newer", env.sdk >= 29, "API ${env.sdk}")
        add("abi", "64-bit ARM (arm64-v8a)", "arm64-v8a" in env.abis, env.abis.joinToString())
        add("native", "Frame generation engine library", env.nativeLoaded, if (env.nativeLoaded) "loaded" else "libmoonlight-framegen.so did not load")
        val deviceOk = checks.all { it.passed }

        val kv = caps?.let(::keyValues).orEmpty()
        val gpu = gpuName(caps)
        if (deviceOk) {
            if (crashedAt == "caps") {
                add("vulkan", "Vulkan 1.1", false, ended("the Vulkan driver"))
            } else {
                val api = kv["api"]?.split('.')?.mapNotNull { it.toIntOrNull() }.orEmpty()
                val vk11 = kv["vulkan"] == "1" && api.size >= 2 && (api[0] > 1 || api[1] >= 1)
                add(
                    "vulkan", "Vulkan 1.1", vk11,
                    when {
                        kv["vulkan"] != "1" -> "no usable Vulkan: ${kv["reason"] ?: "unknown reason"}"
                        !vk11 -> "Vulkan ${kv["api"] ?: kv["instance"] ?: "?"} on ${gpu.ifEmpty { "unknown GPU" }}; needs 1.1 (${kv["reason"] ?: "device API below 1.1"})"
                        else -> "Vulkan ${kv["api"]} on ${gpu.ifEmpty { "unknown GPU" }}"
                    },
                )
                if (vk11) {
                    val ahb = kv["ahb"] == "1" && kv["external_memory"] == "1" && kv["dedicated"] == "1"
                    add("ahb", "Hardware-buffer import (VK_ANDROID_external_memory_android_hardware_buffer)", ahb, missing(kv, "ahb", "external_memory", "dedicated"))
                    add("ycbcr", "YCbCr video sampling (samplerYcbcrConversion)", kv["ycbcr"] == "1", missing(kv, "ycbcr"))
                    // Not required: without it (most Mali GPUs) the engine binds a blank image instead, and
                    // the benchmark below still has to pass.
                    add(
                        "robustness2", "Null descriptors (VK_EXT_robustness2 nullDescriptor)", true,
                        (if (kv["null_descriptor"] == "1") "" else "using the built-in fallback; ") + missing(kv, "robustness2", "null_descriptor"),
                    )
                }
            }
        }
        val unsupported = checks.any { !it.passed }
        if (unsupported) {
            return SelfTestReport(SelfTestVerdict.UNSUPPORTED, checks, null, gpu, fingerprint, nowMs, raw)
        }

        val dllOk = dllProbe?.startsWith("lossless-dll-ok") == true
        add("dll", "Lossless.dll shaders translate", dllOk, when {
            dllProbe == null -> "no Lossless.dll imported"
            crashedAt == "dll" -> ended("translating the DLL")
            else -> dllProbe
        })
        if (!dllOk) return SelfTestReport(SelfTestVerdict.FAILED, checks, null, gpu, fingerprint, nowMs, raw)

        val bench = BenchmarkResult.parse(lighterBenchmark ?: benchmark)
        if (bench == null) {
            add("benchmark", "Generate frames", false, when {
                crashedAt == "benchmark" -> ended("the benchmark")
                benchmark == null -> "benchmark did not run"
                else -> (lighterBenchmark ?: benchmark).removePrefix("error=")
            })
            return SelfTestReport(SelfTestVerdict.FAILED, checks, null, gpu, fingerprint, nowMs, raw)
        }
        val share = bench.p95Ms / FRAME_BUDGET_MS
        val detail = "%.1f ms median, %.1f ms p95 per generated frame at %dx%d (budget %.1f ms)".format(bench.medianMs, bench.p95Ms, bench.width, bench.height, FRAME_BUDGET_MS)
        val full = BenchmarkResult.parse(benchmark).takeIf { lighterBenchmark != null }
        add("benchmark", "Generated frame fits a 60 fps frame", share <= FAIL_SHARE, when {
            share > FAIL_SHARE -> "Too slow, also with lighter settings. Try a lower render quality or flow scale, then check again: $detail"
            full != null -> "Your settings were too slow (%.1f ms), so Performance mode is on and the flow scale is at most ${FramegenConfig.LIGHTER_FLOW_SCALE}%%: ".format(full.p95Ms) + detail
            else -> detail
        })
        val verdict = when {
            share > FAIL_SHARE -> SelfTestVerdict.FAILED
            share > SLOW_SHARE -> SelfTestVerdict.SLOW
            else -> SelfTestVerdict.PASSED
        }
        return SelfTestReport(verdict, checks, bench, gpu, fingerprint, nowMs, raw)
    }

    /** "Adreno (TM) 830" from a caps line, or "". */
    internal fun gpuName(caps: String?): String = caps?.let(::keyValues)?.get("gpu")?.replace('_', ' ').orEmpty()

    private fun flags(kv: Map<String, String>, vararg keys: String) = keys.joinToString(" ") { "$it=${kv[it] ?: "?"}" }

    /** The Vulkan extension or feature each caps flag stands for. */
    private val VULKAN_NAMES = mapOf(
        "ahb" to "VK_ANDROID_external_memory_android_hardware_buffer",
        "external_memory" to "VK_KHR_external_memory",
        "dedicated" to "VK_KHR_dedicated_allocation",
        "ycbcr" to "samplerYcbcrConversion feature (VK_KHR_sampler_ycbcr_conversion)",
        "robustness2" to "VK_EXT_robustness2",
        "null_descriptor" to "nullDescriptor feature of VK_EXT_robustness2",
    )

    /** "missing VK_KHR_external_memory (ahb=1 external_memory=0 dedicated=1)", or just the flags when all are there. */
    internal fun missing(kv: Map<String, String>, vararg keys: String): String {
        val absent = keys.filter { kv[it] != "1" }.map { VULKAN_NAMES[it] ?: it }
        return if (absent.isEmpty()) flags(kv, *keys) else "missing ${absent.joinToString(", ")} (${flags(kv, *keys)})"
    }
}
