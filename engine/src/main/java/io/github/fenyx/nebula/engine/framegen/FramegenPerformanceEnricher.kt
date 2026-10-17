// Ported from V+ (app/src/main/java/com/limelight/framegen/FramegenPerformanceEnricher.kt) so the engine owns it.
package io.github.fenyx.nebula.engine.framegen

import android.os.SystemClock
import com.limelight.binding.video.PerformanceInfo
import com.limelight.framegen.FramegenInterceptor
import com.limelight.framegen.FramegenStats

object FramegenPerformanceEnricher {
    private const val MIN_SAMPLE_MS = 250L

    private var lastStats: FramegenStats? = null
    private var lastStatsMs: Long = 0L

    fun update(performanceInfo: PerformanceInfo, framegenActive: Boolean) {
        if (!framegenActive) {
            lastStats = null
            lastStatsMs = 0L
            performanceInfo.framegenFps = 0f
            performanceInfo.framegenInterpolatedFps = 0f
            performanceInfo.framegenBypassFps = 0f
            performanceInfo.framegenQueueDepth = 0
            performanceInfo.framegenPresenterDrops = 0
            performanceInfo.framegenMode = FramegenStats.MODE_NORMAL
            performanceInfo.framegenInputFps = 0f
            performanceInfo.framegenLsfgWaitMs = 0
            performanceInfo.framegenBlitMs = 0
            return
        }

        // Only the native counters say frames were generated. V+ estimated 2x the decoded rate
        // when they were missing, which showed "Running 2x" without a single generated frame.
        val stats = FramegenInterceptor.getStats()
        if (stats != null) updateFromStats(performanceInfo, stats) else performanceInfo.framegenFps = 0f
    }

    private fun updateFromStats(performanceInfo: PerformanceInfo, stats: FramegenStats) {
        val nowMs = SystemClock.elapsedRealtime()
        val previous = lastStats
        val previousMs = lastStatsMs

        performanceInfo.framegenQueueDepth = stats.queueDepth
        performanceInfo.framegenPresenterDrops = stats.presenterDrops
        performanceInfo.framegenMode = stats.mode
        performanceInfo.framegenInputFps = stats.inputFps
        performanceInfo.framegenLsfgWaitMs = stats.lastLsfgWaitMs
        performanceInfo.framegenBlitMs = stats.lastBlitMs

        if (previous != null && nowMs > previousMs) {
            val elapsedMs = nowMs - previousMs
            if (elapsedMs >= MIN_SAMPLE_MS) {
                val elapsedSec = elapsedMs.toFloat() / 1000f
                val presentedDelta = (stats.presentedFrames - previous.presentedFrames).coerceAtLeast(0L)
                val interpDelta = (stats.interpolatedFrames - previous.interpolatedFrames).coerceAtLeast(0L)
                val bypassDelta = (stats.bypassFrames - previous.bypassFrames).coerceAtLeast(0L)
                val fallbackDelta = (stats.fallbackFrames - previous.fallbackFrames).coerceAtLeast(0L)

                performanceInfo.framegenInterpolatedFps = interpDelta.toFloat() / elapsedSec
                performanceInfo.framegenBypassFps = bypassDelta.toFloat() / elapsedSec
                performanceInfo.framegenFps =
                    if (interpDelta > 0L || fallbackDelta > 0L) {
                        presentedDelta.toFloat() / elapsedSec
                    } else {
                        0f
                    }
            }
        }

        lastStats = stats
        lastStatsMs = nowMs
    }
}
