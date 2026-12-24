package io.github.fenyx.nebula.engine.diagnostics

import android.app.ActivityManager
import android.app.ApplicationExitInfo
import android.content.Context
import android.os.Build
import android.os.SystemClock
import androidx.annotation.RequiresApi

/** Why one of the app's processes ended. [summary] fits a sentence; [details] is for a report. */
data class ProcessDeath(val summary: String, val details: String, val crashed: Boolean = true) {
    companion object {
        /**
         * Android's record of process [pid], with its last log lines. The record is written shortly
         * after the process is gone, so this waits up to [waitMs]: call it off the main thread.
         */
        fun of(context: Context, pid: Int, waitMs: Long = 4_000): ProcessDeath? {
            if (pid <= 0) return null
            val exit = if (Build.VERSION.SDK_INT >= 30) runCatching { exitInfo(context, pid, waitMs) }.getOrNull() else null
            val log = logTail(pid)
            if (exit == null && log.isEmpty()) return null
            return ProcessDeath(
                exit?.summary ?: "no record from Android",
                listOfNotNull(exit?.details, log.takeIf { it.isNotEmpty() }?.let { "last log lines:\n$it" }).joinToString("\n"),
                exit?.crashed ?: true,
            )
        }

        @RequiresApi(30)
        private fun exitInfo(context: Context, pid: Int, waitMs: Long): ProcessDeath? {
            val am = context.getSystemService(ActivityManager::class.java)
            val until = SystemClock.uptimeMillis() + waitMs
            var best: ProcessDeath? = null
            while (true) {
                val x = am.getHistoricalProcessExitReasons(null, pid, 1).firstOrNull()
                if (x != null) {
                    val stone = tombstone(x)
                    best = describe(x, stone)
                    // A native crash first shows up as a plain signal; the crash trace follows.
                    if (stone != null || (x.reason != ApplicationExitInfo.REASON_CRASH_NATIVE && x.reason != ApplicationExitInfo.REASON_SIGNALED)) return best
                }
                if (SystemClock.uptimeMillis() >= until) return best
                Thread.sleep(250)
            }
        }

        /** The crash trace of a native crash (Android 12 and newer), or null. */
        @RequiresApi(30)
        fun tombstone(x: ApplicationExitInfo): Tombstone? {
            if (x.reason != ApplicationExitInfo.REASON_CRASH_NATIVE) return null
            return runCatching { x.traceInputStream?.use { it.readBytes() }?.let(Tombstone::parse) }.getOrNull()
        }

        @RequiresApi(30)
        private fun describe(x: ApplicationExitInfo, stone: Tombstone?): ProcessDeath {
            val what = when (x.reason) {
                ApplicationExitInfo.REASON_CRASH_NATIVE -> stone?.summary ?: "native crash, signal ${x.status}"
                ApplicationExitInfo.REASON_CRASH -> "app crash"
                ApplicationExitInfo.REASON_LOW_MEMORY -> "Android ran out of memory"
                ApplicationExitInfo.REASON_SIGNALED -> "killed by signal ${x.status}"
                ApplicationExitInfo.REASON_ANR -> "not responding"
                else -> "ended by Android, reason ${x.reason}"
            }
            val crashed = x.reason == ApplicationExitInfo.REASON_CRASH_NATIVE || x.reason == ApplicationExitInfo.REASON_CRASH
            val head = "$what (reason ${x.reason}, status ${x.status}, memory ${x.rss / 1024} MB)" + (x.description?.let { ": $it" } ?: "")
            return ProcessDeath(what, listOfNotNull(head, stone?.text()).joinToString("\n"), crashed)
        }

        /** The last lines the process wrote; an app may read its own. */
        private fun logTail(pid: Int): String = runCatching {
            val p = ProcessBuilder("logcat", "-d", "-v", "tag", "-t", "60", "--pid=$pid").redirectErrorStream(true).start()
            p.inputStream.bufferedReader().use { it.readText() }.also { p.waitFor() }
                .lines().filter { it.isNotBlank() && !it.startsWith("---------") && "avc:" !in it }.takeLast(30).joinToString("\n") { it.take(240) }
        }.getOrDefault("")
    }
}
