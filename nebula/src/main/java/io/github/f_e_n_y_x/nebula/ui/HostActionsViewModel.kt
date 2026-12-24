package io.github.f_e_n_y_x.nebula.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import io.github.f_e_n_y_x.nebula.AppContainer
import io.github.f_e_n_y_x.nebula.domain.HostGating
import io.github.f_e_n_y_x.nebula.domain.model.HostStatus
import io.github.f_e_n_y_x.nebula.domain.WakeHost
import io.github.f_e_n_y_x.nebula.domain.WakeState
import io.github.f_e_n_y_x.nebula.domain.model.Host
import io.github.f_e_n_y_x.nebula.domain.model.HostCommand
import io.github.f_e_n_y_x.nebula.domain.model.HostCommands
import io.github.f_e_n_y_x.nebula.domain.model.PcAddressCheck
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * Host-linked actions for one host (and optionally one game): wake-then-play, Sleep PC and host
 * commands. Used by the hosts list, library, details and stream screens; each keys its own instance.
 */
class HostActionsViewModel(private val c: AppContainer, val hostId: String, private val gameId: String?) : ViewModel() {
    val host: StateFlow<Host?> = c.hosts.observeHosts().map { l -> l.firstOrNull { it.id == hostId } }
        .stateIn(viewModelScope, SharingStarted.Eagerly, null)

    private val _wake = MutableStateFlow<WakeState?>(null)
    /** Null when no wake is in progress or shown. */
    val wake = _wake.asStateFlow()

    private val _commands = MutableStateFlow<HostCommands?>(null)
    /** Null until [loadCommands] finished. */
    val commands = _commands.asStateFlow()

    private val _busy = MutableStateFlow<String?>(null)
    /** Id of the command running now, [SLEEP] while sleeping, or null. */
    val busy = _busy.asStateFlow()

    private val _messages = Channel<String>(Channel.BUFFERED)
    /** One-off results for a toast. */
    val messages = _messages.receiveAsFlow()

    private var wakeJob: Job? = null
    private var pendingPlay: (() -> Unit)? = null

    private val _switchFrom = MutableStateFlow<io.github.f_e_n_y_x.nebula.domain.NowPlaying?>(null)
    /** The game Play would quit on the PC, while "Quit it and start?" waits for [confirmSwitch]. */
    val switchFrom = _switchFrom.asStateFlow()
    private var pendingSwitch: (() -> Unit)? = null

    /**
     * Play [gameId]: wakes the PC if needed, and when it runs a different game (starting quits
     * it) asks first through [switchFrom]. [onReady] opens the stream.
     */
    fun play(gameId: String, onReady: () -> Unit) = playWhenAwake {
        viewModelScope.launch {
            // Ask the PC; if it doesn't answer in time, go by the last answer.
            val fresh = host.value?.let { h -> kotlinx.coroutines.withTimeoutOrNull(RUNNING_CHECK_MS) { c.nowPlaying.check(h) } }
            val running = if (fresh?.isSuccess == true) fresh.getOrNull() else c.nowPlaying.stateNow(hostId).live
            val other = io.github.f_e_n_y_x.nebula.domain.gameToQuitBeforePlaying(running, gameId)
            if (other == null) onReady() else {
                pendingSwitch = onReady
                _switchFrom.value = other
            }
        }
    }

    /** The answer to [switchFrom]: [go] quits the running game and starts the new one. */
    fun confirmSwitch(go: Boolean) {
        val p = pendingSwitch
        pendingSwitch = null
        _switchFrom.value = null
        if (go) p?.invoke()
    }

    /**
     * Runs [onReady] now if the host answers, otherwise wakes it first (showing progress through
     * [wake]) and runs it once the host is up.
     */
    fun playWhenAwake(onReady: () -> Unit) {
        if (host.value?.status == HostStatus.UNKNOWN) {
            // Just opened: nobody has asked the PC yet, and it may be asleep.
            viewModelScope.launch { playAfterAsking(onReady) }
            return
        }
        if (HostGating.needsWake(host.value)) wakeThenPlay(onReady) else onReady()
    }

    /**
     * [playWhenAwake] for a stream that stopped: always asks the PC first ([checking] meanwhile),
     * because its last known state is from before the stream and it may have gone to sleep since.
     */
    fun playAgain(onReady: () -> Unit) {
        if (_checking.value || wakeJob?.isActive == true) return
        _checking.value = true
        viewModelScope.launch { try { playAfterAsking(onReady) } finally { _checking.value = false } }
    }

    private suspend fun playAfterAsking(onReady: () -> Unit) {
        if (HostGating.needsWakeNow(host.value) { c.hosts.refresh(hostId) }) wakeThenPlay(onReady) else onReady()
    }

    private fun wakeThenPlay(onReady: () -> Unit) {
        pendingPlay = onReady
        startWake()
    }

    /** Wake without launching anything (hosts list). */
    fun wakeOnly() {
        pendingPlay = null
        startWake()
    }

    private fun startWake() {
        if (wakeJob?.isActive == true) return
        wakeJob = viewModelScope.launch {
            WakeHost(send = { c.hosts.wake(hostId) }, poll = { c.hosts.refresh(hostId)?.status }).run().collect { st ->
                _wake.value = st
                if (st is WakeState.Online) {
                    val go = pendingPlay
                    pendingPlay = null
                    _wake.value = null
                    go?.invoke()
                }
            }
        }
    }

    private val _checking = MutableStateFlow(false)
    /** True while [retry] or [playAgain] asks the host again. */
    val checking = _checking.asStateFlow()

    /** Asks the host again now; its games reload as soon as it answers. */
    fun retry() {
        if (_checking.value) return
        viewModelScope.launch {
            _checking.value = true
            try { c.hosts.refresh(hostId) } finally { _checking.value = false }
        }
    }

    fun retryWake() {
        wakeJob?.cancel()
        _wake.value = null
        startWake()
    }

    fun cancelWake() {
        wakeJob?.cancel()
        wakeJob = null
        pendingPlay = null
        _wake.value = null
    }

    private val _addressChecks = MutableStateFlow<Map<String, PcAddressCheck>>(emptyMap())
    /** Who answers at each address; one that isn't in here yet is still being asked. */
    val addressChecks = _addressChecks.asStateFlow()
    private var checkJob: Job? = null

    /** Asks every address in [texts] at once (while the Addresses dialog is open). */
    fun checkAddresses(texts: List<String>) {
        checkJob?.cancel()
        _addressChecks.value = emptyMap()
        checkJob = viewModelScope.launch {
            texts.forEach { a -> launch { val r = c.hosts.checkAddress(hostId, a); _addressChecks.update { it + (a to r) } } }
        }
    }

    /** Adds, changes or removes an address; [done] gets null, or what is wrong with it. */
    fun editAddress(old: String?, new: String?, done: (String?) -> Unit) {
        viewModelScope.launch { done(c.hosts.editAddress(hostId, old, new).exceptionOrNull()?.let { it.message ?: "Couldn't save it. Try again." }) }
    }

    fun loadCommands(force: Boolean = false) {
        if (_commands.value != null && !force) return
        viewModelScope.launch { _commands.value = runCatching { c.hosts.commands(hostId, gameId) }.getOrDefault(HostCommands.None) }
    }

    fun run(command: HostCommand) {
        if (_busy.value != null) return
        viewModelScope.launch {
            _busy.value = command.id
            c.hosts.runCommand(hostId, command.id)
                .onSuccess { _messages.send("Started “${command.name}” on ${host.value?.name ?: "your PC"}") }
                .onFailure { _messages.send(it.message ?: "The command didn't run.") }
            _busy.value = null
        }
    }

    /** Puts the host to sleep; [onSlept] runs after the host accepted (the stream screen leaves). */
    fun sleep(onSlept: () -> Unit = {}) {
        if (_busy.value != null) return
        viewModelScope.launch {
            _busy.value = SLEEP
            c.hosts.sleep(hostId)
                .onSuccess {
                    _messages.send("${host.value?.name ?: "Your PC"} is going to sleep")
                    onSlept()
                }
                .onFailure { _messages.send(it.message ?: "The PC didn't go to sleep.") }
            _busy.value = null
        }
    }

    companion object {
        const val SLEEP = "\u0000sleep"
        private const val RUNNING_CHECK_MS = 1_500L
    }
}
