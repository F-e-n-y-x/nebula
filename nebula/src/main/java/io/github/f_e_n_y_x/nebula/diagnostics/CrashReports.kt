package io.github.f_e_n_y_x.nebula.diagnostics

import android.app.ActivityManager
import android.app.ApplicationExitInfo
import android.content.Context
import android.os.Build
import io.github.f_e_n_y_x.nebula.BuildConfig
import io.github.f_e_n_y_x.nebula.domain.model.Host
import io.github.f_e_n_y_x.nebula.domain.model.HostStatus
import io.github.f_e_n_y_x.nebula.settings.LegacyPrefs
import io.github.fenyx.nebula.engine.diagnostics.ProcessDeath
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.logging.Handler
import java.util.logging.LogRecord
import java.util.logging.Logger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject

/**
 * Crash and error reports, kept on this device. Only when the user turns [sending] on (off by
 * default) do they go to a paired Nova host that takes reports ("reports" feature), never anywhere
 * else: a report is POSTed to /nova/v1/reports once such a host is online, then deleted. A report holds the app version, device model,
 * Android version, stream settings, the message / stack trace, the recent [event] ring (engine log
 * lines, stream starts and ends) and the app's own log tail.
 */
class CrashReports(
    private val dir: File,
    private val facts: Map<String, String>,
    /** Stream-related preferences at the time of the report (no keys or certificates). */
    private val settings: () -> Map<String, String> = { emptyMap() },
    /** The app's own log; [Int] is the process id to filter on, null for this process. */
    private val logTail: (Int?) -> String = { "" },
    /** Recent connection attempts: stage timings and why they failed or ended. */
    private val connections: () -> String = { "" },
    private val wallMs: () -> Long = System::currentTimeMillis,
) {
    private val ring = ArrayDeque<String>()
    private val filed = MutableStateFlow(0)

    /** The current (or last) stream's settings, set when a stream starts. */
    @Volatile var stream: String = ""

    /** The user's "Send crash reports" choice. */
    val sending = MutableStateFlow(false)

    /** Adds one line to the recent-events ring. */
    fun event(line: String) {
        val stamped = "${time(wallMs())} ${line.take(LINE_MAX)}"
        synchronized(ring) {
            ring.addLast(stamped)
            while (ring.size > RING) ring.removeFirst()
        }
    }

    fun events(): List<String> = synchronized(ring) { ring.toList() }

    /**
     * Writes a report ([kind]: crash, native_crash, anr, killed, stream_error) and wakes the
     * uploader. [appVersion] is the version that crashed, when an update came in between. Never throws: a failing report must not hide the crash it describes.
     */
    fun record(kind: String, message: String, stacktrace: String? = null, pid: Int? = null, atMs: Long = wallMs(), appVersion: String? = null): File? = runCatching {
        val json = JSONObject()
        json.put("schema", 1).put("kind", kind).put("time", time(atMs))
        facts.forEach { (k, v) -> json.put(k, v) }
        if (appVersion != null && appVersion != facts["app_version"]) json.put("app_version", appVersion).remove("version_code")
        json.put("stream", stream)
        json.put("settings", JSONObject(runCatching(settings).getOrDefault(emptyMap<String, String>())))
        json.put("message", message.take(MESSAGE_MAX))
        stacktrace?.let { json.put("stacktrace", it.take(TRACE_MAX)) }
        json.put("connections", runCatching(connections).getOrDefault("").takeLast(LINE_MAX * 20))
        json.put("events", JSONArray(events()))
        json.put("log", runCatching { logTail(pid) }.getOrDefault("").takeLast(LOG_MAX))
        dir.mkdirs()
        val file = File(dir, "$atMs-${wallMs()}-$kind.json")
        file.writeText(json.toString())
        pending().dropLast(KEEP).forEach { it.delete() }
        filed.value++
        file
    }.getOrNull()

    /** Reports not yet sent, oldest first. */
    fun pending(): List<File> = dir.listFiles { f -> f.name.endsWith(".json") }?.sortedBy { it.name }.orEmpty()

    /** Tries every pending report once; deletes the ones [send] accepted. Returns how many were sent. */
    suspend fun upload(send: suspend (String) -> Boolean): Int {
        var sent = 0
        for (f in pending()) {
            val body = runCatching { f.readText() }.getOrNull()
            if (body == null || send(body)) {
                f.delete()
                if (body != null) sent++
            }
        }
        return sent
    }

    /** Uploads whenever a host that takes reports comes online, and after each new report. */
    fun startUploads(scope: CoroutineScope, hosts: Flow<List<Host>>, send: suspend (hostId: String, json: String) -> Boolean) = scope.launch {
        combine(hosts.map { list -> list.firstOrNull(::takesReports)?.id }.distinctUntilChanged(), filed, sending) { id, _, on -> id.takeIf { on } }
            .collectLatest { id -> if (id != null && pending().isNotEmpty()) upload { send(id, it) } }
    }

    companion object {
        const val RING = 200
        const val KEEP = 20
        private const val LINE_MAX = 400
        private const val MESSAGE_MAX = 4_000
        private const val TRACE_MAX = 64_000
        private const val LOG_MAX = 64_000

        /** The process-wide reporter; null until [install] ran (and in the frame generation self-test process). */
        @Volatile var shared: CrashReports? = null
            private set

        private val engineLog: Logger = Logger.getLogger("com.limelight.LimeLog")

        private const val SEND = "send"

        private fun prefs(context: Context) = context.getSharedPreferences("crash_reports", Context.MODE_PRIVATE)

        fun setSending(context: Context, on: Boolean) {
            prefs(context).edit().putBoolean(SEND, on).apply()
            shared?.sending?.value = on
        }

        fun takesReports(h: Host): Boolean =
            h.paired && (h.status == HostStatus.ONLINE || h.status == HostStatus.STREAMING) && h.advertises("reports")

        private fun time(ms: Long): String =
            SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSSZ", Locale.US).format(Date(ms))

        /**
         * Catches uncaught exceptions, mirrors the engine log into the event ring and, in the
         * background, files reports for the previous run's native crashes, ANRs and kills.
         */
        fun install(context: Context, scope: CoroutineScope): CrashReports {
            val app = context.applicationContext
            val reports = CrashReports(
                dir = File(app.filesDir, "crash-reports"),
                facts = mapOf(
                    "app_version" to BuildConfig.VERSION_NAME,
                    "version_code" to BuildConfig.VERSION_CODE.toString(),
                    "build_type" to BuildConfig.BUILD_TYPE,
                    "device" to "${Build.MANUFACTURER} ${Build.MODEL}",
                    "android" to "${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})",
                ),
                settings = {
                    LegacyPrefs(app).prefs.all.filterKeys { !DiagnosticsExport.isSecret(it) }
                        .toSortedMap().mapValues { it.value.toString() }
                },
                logTail = ::logcat,
                connections = { ConnectionTimeline.shared.describe() },
            )
            shared = reports
            reports.sending.value = prefs(app).getBoolean(SEND, false)

            val previous = Thread.getDefaultUncaughtExceptionHandler()
            Thread.setDefaultUncaughtExceptionHandler { thread, e ->
                reports.record("crash", "${e.javaClass.name}: ${e.message}", "Thread ${thread.name}\n${e.stackTraceToString()}", android.os.Process.myPid())
                previous?.uncaughtException(thread, e)
            }

            // LimeLog (the engine's log: decoder errors, connection stages and terminations). The
            // logger is held in [engineLog]: LogManager keeps loggers only weakly.
            engineLog.addHandler(object : Handler() {
                override fun publish(r: LogRecord) = reports.event("${r.level} ${r.message}")
                override fun flush() {}
                override fun close() {}
            })

            // Android hands this back with the exit reason, so a crash is filed under the version that crashed.
            if (Build.VERSION.SDK_INT >= 30) runCatching {
                app.getSystemService(ActivityManager::class.java).setProcessStateSummary(BuildConfig.VERSION_NAME.toByteArray())
            }
            if (Build.VERSION.SDK_INT >= 30) scope.launch(Dispatchers.IO) { runCatching { reportExits(app, reports) } }
            return reports
        }

        /** The previous runs' exits the uncaught handler can't see (native crash, ANR, low-memory kill). */
        @androidx.annotation.RequiresApi(30)
        private fun reportExits(context: Context, reports: CrashReports) {
            val prefs = prefs(context)
            val seen = prefs.getLong("exit_seen_ms", 0)
            val exits = context.getSystemService(ActivityManager::class.java)
                .getHistoricalProcessExitReasons(null, 0, 16).filter { it.timestamp > seen }
            val updated = runCatching { context.packageManager.getPackageInfo(context.packageName, 0).lastUpdateTime }.getOrDefault(0L)
            exits.mapNotNull { x -> exitKind(x)?.let { x to it } }.take(5).forEach { (x, kind) ->
                // ANR traces are text; native crash traces are protobuf (Android 12 and newer).
                val trace = when (x.reason) {
                    ApplicationExitInfo.REASON_ANR -> runCatching { x.traceInputStream?.bufferedReader()?.use { it.readText() } }.getOrNull()
                    ApplicationExitInfo.REASON_CRASH_NATIVE -> ProcessDeath.tombstone(x)?.text()
                    else -> null
                }
                reports.record(
                    kind,
                    "${x.description ?: kind} (process ${x.processName}, status ${x.status}, importance ${x.importance})",
                    trace, x.pid, x.timestamp, crashedVersion(x.processStateSummary, x.timestamp, updated, BuildConfig.VERSION_NAME),
                )
            }
            exits.maxOfOrNull { it.timestamp }?.let { prefs.edit().putLong("exit_seen_ms", it).apply() }
        }

        @androidx.annotation.RequiresApi(30)
        private fun exitKind(x: ApplicationExitInfo): String? = when (x.reason) {
            ApplicationExitInfo.REASON_CRASH_NATIVE -> "native_crash"
            ApplicationExitInfo.REASON_ANR -> "anr"
            ApplicationExitInfo.REASON_INITIALIZATION_FAILURE -> "init_failure"
            // Killed for memory while visible or streaming (the keep-alive service is a foreground service).
            ApplicationExitInfo.REASON_LOW_MEMORY ->
                if (x.importance <= ActivityManager.RunningAppProcessInfo.IMPORTANCE_FOREGROUND_SERVICE) "killed" else null
            else -> null // REASON_CRASH is filed by the uncaught handler; the rest are normal exits.
        }

        /** The version a process ran: what it noted itself, else judged by when Nebula was last updated. */
        internal fun crashedVersion(noted: ByteArray?, atMs: Long, updatedMs: Long, current: String): String =
            noted?.decodeToString()?.takeIf { it.isNotEmpty() } ?: if (atMs < updatedMs) "before $current" else current

        /** The app's own log (apps only see their own lines), optionally for an earlier process. */
        fun logcat(pid: Int?): String = runCatching {
            val args = mutableListOf("logcat", "-d", "-v", "threadtime", "-t", "400")
            if (pid != null) args += "--pid=$pid"
            val p = ProcessBuilder(args).redirectErrorStream(true).start()
            p.inputStream.bufferedReader().use { it.readText() }.also { p.waitFor() }
        }.getOrElse { "Couldn't read the log: $it" }
    }
}
