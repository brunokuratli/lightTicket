package com.lightticket.sbb

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.job
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import java.io.IOException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The ways out of «Laden …» in the Fahrplan tab. The screen's scope ([screen])
 * and the ViewModel's ([model]) are two scopes here as on the device: leaving
 * the tab cancels only the first.
 */
class SearchStateTest {
    private fun flows(test: suspend Flows.() -> Unit) = runBlocking {
        val f = Flows(
            screen = CoroutineScope(coroutineContext + Job(coroutineContext.job)),
            model = CoroutineScope(coroutineContext + Job(coroutineContext.job)),
        )
        try {
            f.test()
        } finally {
            f.screen.cancel()
            f.model.cancel()
        }
    }

    private class Flows(val screen: CoroutineScope, val model: CoroutineScope) {
        val s = SearchState<String>(model)
        val shown get() = s.state.value
        fun search(block: suspend () -> String) = s.search({ e -> "Fehler: ${e.message}" }, block)
        suspend fun settle() = repeat(5) { yield() }
    }

    @Test
    fun startsIdleAndShowsLoadingAtOnce() = flows {
        assertEquals(Load.Idle, shown)
        s.prepare(screen) { awaitCancellation() }
        assertEquals(Load.Loading, shown)
    }

    @Test
    fun leavingTheTabWhileStationsResolveTakesLoadingBack() = flows {
        s.prepare(screen) { awaitCancellation() }
        settle() // the lookup is running
        screen.cancel() // another tab: the screen's scope ends
        settle()
        assertEquals(Load.Idle, shown)
    }

    @Test
    fun leavingBeforeTheLookupEvenStartedTakesLoadingBack() = flows {
        s.prepare(screen) { awaitCancellation() }
        screen.cancel() // same frame: the coroutine never ran
        settle()
        assertEquals(Load.Idle, shown)
    }

    @Test
    fun leavingTheTabKeepsAnOlderResultOutOfTheWay() = flows {
        search { "alt" }
        settle()
        assertEquals(Load.Ok("alt"), shown)
        s.prepare(screen) { awaitCancellation() }
        screen.cancel()
        settle()
        // the old result was replaced by «Laden …» for a new question: not shown again
        assertEquals(Load.Idle, shown)
    }

    @Test
    fun secondTapKeepsLoadingWhenTheFirstLookupEnds() = flows {
        val first = s.prepare(screen) { awaitCancellation() }
        settle()
        first.cancel() // as the button does before it starts again
        s.prepare(screen) { awaitCancellation() }
        first.join()
        settle()
        assertEquals(Load.Loading, shown) // the cancelled first lookup must not reset the second
    }

    @Test
    fun secondTapCancelsTheSearchTheFirstOneStarted() = flows {
        val answer = CompletableDeferred<String>()
        s.prepare(screen) { search { answer.await() } }
        settle()
        s.prepare(screen) { awaitCancellation() }
        answer.complete("alt")
        settle()
        assertEquals(Load.Loading, shown) // no old result flashes up
    }

    @Test
    fun lookupThenSearchShowsTheResult() = flows {
        s.prepare(screen) { search { "Zürich HB → Bern" } }
        settle()
        assertEquals(Load.Ok("Zürich HB → Bern"), shown)
    }

    @Test
    fun leavingTheTabAfterTheSearchStartedLetsItFinish() = flows {
        val answer = CompletableDeferred<String>()
        s.prepare(screen) { search { answer.await() } }
        settle()
        screen.cancel() // the search runs in the ViewModel's scope
        settle()
        assertEquals(Load.Loading, shown)
        answer.complete("da")
        settle()
        assertEquals(Load.Ok("da"), shown)
    }

    @Test
    fun lookupErrorStaysOnScreen() = flows {
        s.prepare(screen) { s.showError("«Xy» nicht gefunden.") }
        settle()
        screen.cancel()
        settle()
        assertEquals(Load.Err("«Xy» nicht gefunden."), shown)
    }

    @Test
    fun abortTurnsLoadingIntoIdle() = flows {
        val lookup = s.prepare(screen) { awaitCancellation() }
        settle()
        lookup.cancel() // a tapped suggestion: the screen cancels and aborts
        s.abort()
        lookup.join()
        assertEquals(Load.Idle, shown)
    }

    @Test
    fun abortLeavesAShownResultAndAShownError() = flows {
        search { "bleibt" }
        settle()
        s.abort()
        assertEquals(Load.Ok("bleibt"), shown)
        s.showError("auch das bleibt")
        s.abort()
        assertEquals(Load.Err("auch das bleibt"), shown)
    }

    @Test
    fun abortCancelsARunningSearchForGood() = flows {
        val answer = CompletableDeferred<String>()
        search { answer.await() }
        settle()
        s.abort()
        assertEquals(Load.Idle, shown)
        answer.complete("zu spät")
        settle()
        assertEquals(Load.Idle, shown)
    }

    @Test
    fun newerSearchWinsOverASlowerOlderOne() = flows {
        val slow = CompletableDeferred<String>()
        search { slow.await() }
        settle()
        search { "neu" }
        slow.complete("alt")
        settle()
        assertEquals(Load.Ok("neu"), shown)
    }

    @Test
    fun failedSearchShowsItsMessage() = flows {
        search { throw IOException("offline") }
        settle()
        assertEquals(Load.Err("Fehler: offline"), shown)
    }

    @Test
    fun errorIsNotReplacedByAnOlderSearch() = flows {
        val answer = CompletableDeferred<String>()
        search { answer.await() }
        settle()
        s.showError("Ort fehlt.")
        answer.complete("alt")
        settle()
        assertEquals(Load.Err("Ort fehlt."), shown)
    }

    @Test
    fun endingTheViewModelLeavesNoWriteBehind() = flows {
        val answer = CompletableDeferred<String>()
        search { answer.await() }
        settle()
        model.coroutineContext.job.cancelAndJoin()
        answer.complete("niemand da")
        settle()
        assertTrue(shown == Load.Loading) // cancelled silently: no error text, no result
    }
}
