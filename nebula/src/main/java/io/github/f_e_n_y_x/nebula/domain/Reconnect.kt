package io.github.f_e_n_y_x.nebula.domain

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Brings a stream back after the network dropped it: a few tries with growing pauses, then it gives up
 * and the usual "Stream stopped" card shows. It only ever resumes what already runs on the PC.
 */
object Reconnect {
    /** Pause before each try. A Wi-Fi roam takes a second or two; a router restart is left to the user. */
    val PAUSES_MS = listOf(500L, 2_000L, 4_000L, 8_000L, 8_000L)
    const val ATTEMPT_TIMEOUT_MS = 15_000L

    /** A connection that dies sooner than this isn't retried, or a broken one would come and go forever. */
    const val MIN_LIVE_MS = 5_000L

    /**
     * Whether a connection that ended with moonlight-common-c's [errorCode] after [liveMs] is worth another
     * try. 0 and -100..-104 are the PC's own decisions and problems (closed, no video, protected content).
     */
    fun worthIt(errorCode: Int, liveMs: Long): Boolean = liveMs >= MIN_LIVE_MS && errorCode != 0 && errorCode !in -104..-100

    /** Runs [attempt] until it works; false when every try failed. [onTry] gets the number of the try, from 1. */
    suspend fun run(onTry: (Int) -> Unit, attempt: suspend () -> Result<Unit>): Boolean {
        PAUSES_MS.forEachIndexed { i, pause ->
            onTry(i + 1)
            delay(pause)
            val ok = try {
                withTimeoutOrNull(ATTEMPT_TIMEOUT_MS) { attempt().isSuccess } ?: false
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                false
            }
            if (ok) return true
        }
        return false
    }
}
