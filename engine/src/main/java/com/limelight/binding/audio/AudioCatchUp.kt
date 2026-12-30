package com.limelight.binding.audio

import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Brings the sound delay back down after the network made it grow.
 *
 * Sound plays as fast as it arrives, so whatever a stall leaves in the queue stays there for the
 * rest of the stream. The least that was queued over a few seconds was never needed: when that is
 * more than the reserve for the next stall, playback runs 0.4 % faster (one frame less in every
 * 240) until it is gone.
 *
 * Used from the audio decoder thread only. Ported from MoreOrLessSoftware/moonlight-android
 * (AudioCatchUp.java, GPL-3.0).
 */
internal class AudioCatchUp(sampleRate: Int, private val samplesPerFrame: Int) {
    private val framesPerMs = sampleRate / 1000
    private val packetMs = samplesPerFrame.toDouble() / framesPerMs

    private var elapsedMs = 0.0
    private var windowMs = 0.0
    private var windowLowMs = Double.MAX_VALUE
    private var sinceDropoutMs = REPEATED_DROPOUT_MS
    private var sinceReserveChangeMs = 0.0
    private var framesToRemove = 0

    /** Sound kept queued for the next stall; grows when dropouts repeat, shrinks when there are none. */
    var reserveMs = MIN_RESERVE_MS
        private set
    var removedFrames = 0L
        private set
    var dropouts = 0
        private set
    val removedMs get() = removedFrames / framesPerMs

    /**
     * Call for each packet, before it is queued.
     *
     * @param queuedMs sound still waiting to be played
     * @param dropout whether playback ran out of sound since the last packet
     * @return how many frames to leave out of this packet
     */
    fun onPacket(queuedMs: Double, dropout: Boolean): Int {
        elapsedMs += packetMs
        if (elapsedMs <= STARTUP_MS) return 0

        sinceDropoutMs += packetMs
        sinceReserveChangeMs += packetMs
        if (dropout) {
            dropouts++
            // A single one isn't worth a longer delay for the rest of the stream.
            if (sinceDropoutMs < REPEATED_DROPOUT_MS) reserveMs = min(reserveMs + RESERVE_STEP_MS, MAX_RESERVE_MS)
            sinceDropoutMs = 0.0
            sinceReserveChangeMs = 0.0
            framesToRemove = 0
            startWindow()
        } else if (sinceReserveChangeMs >= RESERVE_DECAY_MS) {
            sinceReserveChangeMs = 0.0
            reserveMs = max(reserveMs - RESERVE_STEP_MS, MIN_RESERVE_MS)
        }

        if (framesToRemove > 0) {
            val frames = min(max(samplesPerFrame / FRAMES_PER_REMOVED_FRAME, 1), framesToRemove)
            framesToRemove -= frames
            removedFrames += frames
            return frames
        }

        windowLowMs = min(windowLowMs, queuedMs)
        windowMs += packetMs
        if (windowMs >= WINDOW_MS) {
            val excessMs = windowLowMs - reserveMs
            if (excessMs >= MIN_EXCESS_MS) framesToRemove = (excessMs * framesPerMs).toInt()
            startWindow()
        }
        return 0
    }

    private fun startWindow() {
        windowMs = 0.0
        windowLowMs = Double.MAX_VALUE
    }

    companion object {
        private const val WINDOW_MS = 5_000.0
        private const val STARTUP_MS = 2_000.0
        private const val FRAMES_PER_REMOVED_FRAME = 240
        private const val MIN_RESERVE_MS = 10
        private const val MAX_RESERVE_MS = 30
        private const val RESERVE_STEP_MS = 10
        private const val REPEATED_DROPOUT_MS = 60_000.0
        private const val RESERVE_DECAY_MS = 180_000.0
        private const val MIN_EXCESS_MS = 5.0

        /**
         * Squeezes a packet into fewer frames. It starts exactly on the first frame and ends one step
         * before the next packet's, so there is no seam between packets.
         *
         * @return the number of samples written to [output]
         */
        fun shorten(input: ShortArray, channels: Int, remove: Int, output: ShortArray): Int {
            val frames = input.size / channels
            val outputFrames = frames - remove
            val step = frames.toDouble() / outputFrames
            for (i in 0 until outputFrames) {
                val position = i * step
                val frame = position.toInt()
                val t = (position - frame).toFloat()
                val before = max(frame - 1, 0) * channels
                val from = frame * channels
                val to = min(frame + 1, frames - 1) * channels
                val after = min(frame + 2, frames - 1) * channels
                for (c in 0 until channels) {
                    // Catmull-Rom: straight lines between samples would audibly dull the treble.
                    val p0 = input[before + c].toFloat()
                    val p1 = input[from + c].toFloat()
                    val p2 = input[to + c].toFloat()
                    val p3 = input[after + c].toFloat()
                    val value = p1 + 0.5f * t * (p2 - p0 + t * (2 * p0 - 5 * p1 + 4 * p2 - p3 + t * (3 * (p1 - p2) + p3 - p0)))
                    output[i * channels + c] = value.roundToInt().coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort()
                }
            }
            return outputFrames * channels
        }
    }
}
