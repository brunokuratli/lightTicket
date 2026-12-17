package com.lightticket.sbb

import com.lightticket.sbb.data.unlessCancelled
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * What one "prepare, then search" flow shows: the Fahrplan tab first resolves the
 * typed stations in the screen's own scope and then searches in the ViewModel's
 * [scope]. Every way out of «Laden …» is in here, so that none is forgotten:
 * a newer tap, a tapped suggestion, an error, and the screen going away while
 * the stations are still being resolved.
 *
 * Android-free (unit-tested). Call it from one thread, the main thread.
 */
class SearchState<T>(private val scope: CoroutineScope) {
    private val _state = MutableStateFlow<Load<T>>(Load.Idle)
    val state: StateFlow<Load<T>> = _state.asStateFlow()

    private var searchJob: Job? = null

    /** Counts every begin, search, abort and error: tells an outdated preparation apart. */
    private var round = 0L

    /**
     * A new tap on the search button: a search an earlier tap already started is
     * cancelled and «Laden …» shown at once, then [step] runs in [owner] (the
     * screen's scope) and ends in [search] or [showError].
     *
     * If [step] is cut off before that and nothing newer has taken over, the state
     * goes back from «Laden …» to idle. That is the screen leaving the composition
     * (another tab) during the station lookup: without it the tab would still show
     * «Laden …» on return, with nothing running.
     */
    fun prepare(owner: CoroutineScope, step: suspend () -> Unit): Job {
        searchJob?.cancel()
        _state.value = Load.Loading
        val mine = ++round
        val job = owner.launch { step() }
        // not try/catch inside the coroutine: a job cancelled before its first run never enters it
        job.invokeOnCompletion { cause -> if (cause != null && round == mine) abort() }
        return job
    }

    /** Starts the search itself; a still running older one is cancelled first. */
    fun search(onError: (Exception) -> String, block: suspend () -> T) {
        searchJob?.cancel()
        round++
        _state.value = Load.Loading
        searchJob = scope.launch {
            _state.value = unlessCancelled<Load<T>>({ Load.Ok(block()) }) { e -> Load.Err(onError(e)) }
        }
    }

    /**
     * Stops a running preparation or search: its input is outdated. «Laden …»
     * becomes idle; a result or an error already on screen stays.
     */
    fun abort() {
        searchJob?.cancel()
        round++
        if (_state.value == Load.Loading) _state.value = Load.Idle
    }

    /** Shows [message]; an older search must not replace it. */
    fun showError(message: String) {
        searchJob?.cancel()
        round++
        _state.value = Load.Err(message)
    }
}
