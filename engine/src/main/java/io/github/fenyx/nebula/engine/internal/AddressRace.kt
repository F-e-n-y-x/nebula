package io.github.fenyx.nebula.engine.internal

import com.limelight.nvstream.http.ComputerDetails
import com.limelight.nvstream.http.ComputerDetails.AddressTuple
import io.github.fenyx.nebula.engine.AddressNetwork
import java.util.concurrent.ExecutorService
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

/**
 * Asks all of a host's addresses at once and picks the best that answers: the home network before
 * Tailscale before the internet, then the fastest. Once one has answered, only addresses that would
 * beat it are waited for, and only briefly, so a dead address can't hold up a working one.
 */
internal object AddressRace {
    /** How long a better kind of address may take after another one has answered. */
    const val BETTER_GRACE_MS = 300L

    /** The address in use wins near ties, so two equal ones don't take turns. */
    const val STAY_MS = 30L

    class Answer(val address: AddressTuple, val tookMs: Long, val details: ComputerDetails)

    private fun network(a: AddressTuple) = AddressNetwork.of(a.address)

    fun pick(answers: List<Answer>, current: AddressTuple?): Answer? =
        answers.minWithOrNull(compareBy({ network(it.address) }, { it.tookMs - if (it.address == current) STAY_MS else 0 }))

    /** Until when (ms since the start) [pending] addresses could still beat [best]; 0 when none can. */
    fun deadlineMs(best: Answer, pending: Collection<AddressTuple>, current: AddressTuple?): Long = pending.maxOfOrNull {
        val order = network(it).compareTo(network(best.address))
        when {
            order < 0 -> best.tookMs + BETTER_GRACE_MS
            order == 0 && it == current -> best.tookMs + STAY_MS
            else -> 0
        }
    } ?: 0

    /** [ask] returns null when the address doesn't answer as the right host; it must not throw. */
    fun run(
        addresses: List<AddressTuple>,
        current: AddressTuple?,
        executor: ExecutorService,
        timeoutMs: Long,
        ask: (AddressTuple) -> ComputerDetails?,
    ): ComputerDetails? {
        val start = System.nanoTime()
        fun now() = (System.nanoTime() - start) / 1_000_000
        val done = LinkedBlockingQueue<Pair<AddressTuple, Answer?>>()
        val asked = addresses.map { a -> executor.submit { done.put(a to ask(a)?.let { Answer(a, now(), it) }) } }
        val pending = addresses.toMutableSet()
        val answers = mutableListOf<Answer>()
        try {
            while (pending.isNotEmpty()) {
                val best = pick(answers, current)
                val until = if (best == null) timeoutMs else minOf(timeoutMs, deadlineMs(best, pending, current))
                val (address, answer) = done.poll((until - now()).coerceAtLeast(0), TimeUnit.MILLISECONDS) ?: break
                pending -= address
                answer?.let(answers::add)
            }
        } catch (e: InterruptedException) {
            Thread.currentThread().interrupt()
        } finally {
            asked.forEach { it.cancel(true) }
        }
        return pick(answers, current)?.details
    }
}
