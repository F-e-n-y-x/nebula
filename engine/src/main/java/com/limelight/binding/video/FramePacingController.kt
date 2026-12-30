package com.limelight.binding.video

import android.app.Activity
import android.media.MediaCodec
import android.os.Handler
import android.os.HandlerThread
import android.os.Process
import android.view.Choreographer
import io.github.fenyx.nebula.engine.BuildConfig
import com.limelight.LimeLog
import com.limelight.preferences.PreferenceConfiguration
import java.util.concurrent.ArrayBlockingQueue

/**
 * Controls frame output timing for decoded video frames.
 * Supports Choreographer-based modes (balanced/experimental) and Precise Sync, which hands every
 * frame to the screen as soon as it is decoded, stamped with the refresh it should appear on.
 *
 * Extracted from MediaCodecDecoderRenderer for separation of concerns.
 */
class FramePacingController(
    private val callbacks: Callbacks,
    private val prefs: PreferenceConfiguration,
    private val activity: Activity,
) : Choreographer.FrameCallback {

    companion object {
        private const val MAX_FUTURE_FRAMES = 3L
        private const val INVALID_LOG_INTERVAL_NS = 1_000_000_000L
        private const val VSYNC_SAMPLE_MS = 500L

        /**
         * Render-time for "show now, never drop". BufferQueue treats any stamp more than 1 s in the
         * past as garbage (shown at once, never dropped), exactly like the literal 0 we used to pass.
         * But Android 14's VideoRenderQualityTracker keeps desired-render-time deltas as int32: a 0
         * next to real nanoTime stamps gives +/-uptime deltas that wrap, and on ROMs built with
         * UBSan (e.g. LineageOS rpi5) is32pulldown's subtraction aborts the app. Staying near now
         * keeps every delta tiny.
         */
        @JvmStatic
        fun immediateRenderTimeNs(): Long = System.nanoTime() - 2_000_000_000L
    }

    interface Callbacks {
        fun onFrameRendered()
        fun onDecoderException(e: IllegalStateException): Boolean
        fun onCodecRecoveryCheck(flag: Int): Boolean
    }

    private var videoDecoder: MediaCodec? = null
    private var refreshRate = 0

    @Volatile
    private var stopping = false

    // Output buffer queue for buffered pacing modes (BALANCED, EXPERIMENTAL).
    // One extra slot is reserved for the shutdown sentinel.
    val outputBufferQueue = ArrayBlockingQueue<Int>(prefs.outputBufferQueueLimit + 1)

    // ---- Precise Sync: the PC's rhythm, on this screen's refreshes ----
    // The clock removes network jitter from the PC's frame times; the grid picks the refresh. "Extra
    // smoothness" holds frames for about four times the measured jitter instead of half of it.
    // Both are used from the decoder's output thread only; the grid is sampled from [vsyncThread].
    private val hostClock = HostCadenceClock(
        cushionMul = if (prefs.enableHostCadencePreciseSync) 4.0 else 0.5,
        enableDebugStats = BuildConfig.DEBUG,
    )
    private val vsyncGrid = VsyncGrid()
    private var vsyncThread: HandlerThread? = null
    private var lastInvalidLogNs = 0L

    // Choreographer state
    private var lastRenderedFrameTimeNanos = 0L
    private var choreographerHandlerThread: HandlerThread? = null
    private var choreographerHandler: Handler? = null
    private var appVsyncOffsetNs = 0L

    fun start(decoder: MediaCodec, refreshRate: Int) {
        this.videoDecoder = decoder
        this.refreshRate = refreshRate
        this.stopping = false
        JitterMonitor.reset(refreshRate, framePacingLabel())
        startChoreographerThread()
        startVsyncSampling()
    }

    fun updateDecoder(decoder: MediaCodec) {
        this.videoDecoder = decoder
    }

    fun hasActiveTimingThread(): Boolean =
        choreographerHandlerThread != null

    fun prepareForStop() {
        if (stopping) return
        stopping = true
        vsyncThread?.quit()

        val currentChoreographerThread = choreographerHandlerThread
        choreographerHandler?.post {
            Choreographer.getInstance().removeFrameCallback(this)
            currentChoreographerThread?.quit()
        }

        // Signal any pacing loop that happens to observe the queue during shutdown.
        outputBufferQueue.offer(-1)
    }

    fun joinThreads() {
        choreographerHandlerThread?.runCatching { join() }
        vsyncThread?.runCatching { join() }
    }

    fun clearBuffers() {
        outputBufferQueue.clear()
    }

    /**
     * Enqueues a decoded frame for pacing. If the queue is full, the oldest frame
     * is released without rendering to prevent decoder starvation.
     *
     * @param hostPtsUs the PC's time for this frame in microseconds, or -1 when unknown; only Precise
     *                  Sync uses it, and that mode doesn't queue: the frame goes straight to the screen.
     */
    fun offerOutputBuffer(bufferIndex: Int, hostPtsUs: Long = -1L) {
        if (prefs.framePacing == PreferenceConfiguration.FRAME_PACING_PRECISE_SYNC) {
            releaseOnGrid(bufferIndex, hostPtsUs)
            return
        }
        while (outputBufferQueue.size >= prefs.outputBufferQueueLimit) {
            val dropped = outputBufferQueue.poll() ?: break
            try {
                if (dropped >= 0) {
                    videoDecoder?.releaseOutputBuffer(dropped, false)
                }
            } catch (_: IllegalStateException) {
                // Buffer index may be stale after codec recovery
            }
        }
        if (!outputBufferQueue.offer(bufferIndex)) {
            try {
                videoDecoder?.releaseOutputBuffer(bufferIndex, false)
            } catch (_: IllegalStateException) {
                // Buffer index may be stale after codec recovery
            }
        }
    }

    /** Precise Sync needs the PC's frame times next to the decoded frames. */
    fun needsHostPts(): Boolean = prefs.framePacing == PreferenceConfiguration.FRAME_PACING_PRECISE_SYNC

    /** 抖动图表标题用的 pacing 模式短标签。 */
    private fun framePacingLabel(): String = when {
        prefs.framePacing == PreferenceConfiguration.FRAME_PACING_PRECISE_SYNC -> "精确同步"
        prefs.framePacing == PreferenceConfiguration.FRAME_PACING_EXPERIMENTAL_LOW_LATENCY -> "低延迟"
        prefs.framePacing == PreferenceConfiguration.FRAME_PACING_BALANCED -> "均衡"
        else -> "平滑"
    }

    // ==================== Choreographer mode ====================

    override fun doFrame(frameTimeNanos: Long) {
        if (stopping) return

        var adjustedTime = frameTimeNanos - appVsyncOffsetNs

        // Don't render unless a new frame is due. This prevents microstutter when streaming
        // at a frame rate that doesn't match the display (such as 60 FPS on 120 Hz).
        val actualFrameTimeDeltaNs = adjustedTime - lastRenderedFrameTimeNanos
        val expectedFrameTimeDeltaNs = 800_000_000L / refreshRate // within 80% of the next frame

        if (actualFrameTimeDeltaNs >= expectedFrameTimeDeltaNs) {
            val nextOutputBuffer = outputBufferQueue.poll()
            if (nextOutputBuffer != null && nextOutputBuffer >= 0) {
                if (prefs.framePacing == PreferenceConfiguration.FRAME_PACING_EXPERIMENTAL_LOW_LATENCY) {
                    // 实验性低延迟模式：安全的提前量不超过V-Sync周期的1/2
                    adjustedTime -= 500_000_000L / refreshRate
                }
                try {
                    videoDecoder?.releaseOutputBuffer(nextOutputBuffer, adjustedTime)
                    lastRenderedFrameTimeNanos = adjustedTime
                    JitterMonitor.recordPresent(adjustedTime)
                    callbacks.onFrameRendered()
                } catch (_: IllegalStateException) {
                    try {
                        videoDecoder?.releaseOutputBuffer(nextOutputBuffer, false)
                    } catch (e: IllegalStateException) {
                        e.printStackTrace()
                        callbacks.onDecoderException(e)
                    }
                }
            }
        }

        // Attempt codec recovery even if we have nothing to render right now.
        if (stopping) return
        callbacks.onCodecRecoveryCheck(MediaCodecDecoderRenderer.CR_FLAG_CHOREOGRAPHER)

        // Request another callback for next frame
        if (!stopping) Choreographer.getInstance().postFrameCallback(this)
    }

    private fun startChoreographerThread() {
        if (prefs.framePacing != PreferenceConfiguration.FRAME_PACING_BALANCED &&
            prefs.framePacing != PreferenceConfiguration.FRAME_PACING_EXPERIMENTAL_LOW_LATENCY
        ) return

        cacheVsyncOffset()

        val thread = HandlerThread(
            "Video - Choreographer",
            if (prefs.framePacing == PreferenceConfiguration.FRAME_PACING_EXPERIMENTAL_LOW_LATENCY)
                Process.THREAD_PRIORITY_DISPLAY
            else
                Process.THREAD_PRIORITY_DEFAULT + Process.THREAD_PRIORITY_MORE_FAVORABLE
        ).also { it.start() }

        choreographerHandlerThread = thread
        choreographerHandler = Handler(thread.looper).also { handler ->
            handler.post { Choreographer.getInstance().postFrameCallback(this) }
        }
    }

    // ==================== Precise Sync ====================

    private fun releaseOnGrid(bufferIndex: Int, hostPtsUs: Long) {
        val intervalNs = 1_000_000_000L / (if (refreshRate > 0) refreshRate else 60)
        val nowNs = System.nanoTime()
        var targetNs = if (hostPtsUs >= 0) hostClock.presentTimeNs(hostPtsUs, intervalNs, nowNs) else nowNs
        if (targetNs - nowNs > intervalNs * MAX_FUTURE_FRAMES) {
            // The PC's clock jumped: start over from this frame instead of holding it back.
            hostClock.reset()
            targetNs = nowNs
            if (nowNs - lastInvalidLogNs >= INVALID_LOG_INTERVAL_NS) {
                lastInvalidLogNs = nowNs
                LimeLog.warning("Precise Sync: frame time too far ahead, starting over")
            }
        }
        val releaseNs = vsyncGrid.releaseTimeNs(targetNs, nowNs, intervalNs)
        try {
            videoDecoder?.releaseOutputBuffer(
                bufferIndex, if (releaseNs == VsyncGrid.UNKNOWN) immediateRenderTimeNs() else releaseNs
            )
            JitterMonitor.recordPresent(if (releaseNs == VsyncGrid.UNKNOWN) nowNs else releaseNs)
            callbacks.onFrameRendered()
        } catch (e: IllegalStateException) {
            callbacks.onDecoderException(e)
        }
    }

    /** Looks at the screen's real refresh time twice a second (as ExoPlayer does); the grid fills in the rest. */
    private fun startVsyncSampling() {
        if (prefs.framePacing != PreferenceConfiguration.FRAME_PACING_PRECISE_SYNC) return
        hostClock.reset()
        vsyncGrid.reset()
        cacheVsyncOffset()
        val thread = HandlerThread("Video - Vsync", Process.THREAD_PRIORITY_DISPLAY).also { it.start() }
        vsyncThread = thread
        Handler(thread.looper).post {
            val choreographer = Choreographer.getInstance()
            choreographer.postFrameCallback(object : Choreographer.FrameCallback {
                override fun doFrame(frameTimeNanos: Long) {
                    if (stopping) return
                    // Read every time: the refresh rate can change while streaming.
                    val hz = runCatching { display()?.refreshRate }.getOrNull() ?: 0f
                    if (hz > 0f) vsyncGrid.sample(frameTimeNanos - appVsyncOffsetNs, 1e9 / hz)
                    choreographer.postFrameCallbackDelayed(this, VSYNC_SAMPLE_MS)
                }
            })
        }
    }

    @Suppress("DEPRECATION")
    private fun display() = activity.windowManager.defaultDisplay

    /** How long after the real refresh Choreographer reports it. */
    private fun cacheVsyncOffset() {
        appVsyncOffsetNs = runCatching { display()?.appVsyncOffsetNanos }
            .onFailure { LimeLog.warning("No vsync offset: ${it.message}") }.getOrNull() ?: 0L
    }
}
