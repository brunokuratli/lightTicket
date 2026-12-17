package com.lightticket.sbb.data

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

class UnlessCancelledTest {
    @Test
    fun otherErrorBecomesFallback() {
        val r = unlessCancelled<List<String>>({ throw java.io.IOException("offline") }) { emptyList() }
        assertEquals(emptyList(), r)
    }

    @Test
    fun cancellationIsRethrownNotTurnedIntoFallback() {
        var fallbackUsed = false
        assertFailsWith<CancellationException> {
            unlessCancelled<List<String>>({ throw CancellationException("neuere Eingabe") }) {
                fallbackUsed = true
                emptyList()
            }
        }
        assertTrue(!fallbackUsed)
    }

    @Test
    fun cancelledLookupWritesNothing() = runBlocking {
        // like a suggestion lookup cancelled by newer typing: the old request must
        // neither deliver an empty list nor an error text
        var written: List<String>? = null
        val job = launch(start = CoroutineStart.UNDISPATCHED) {
            written = unlessCancelled<List<String>>({ awaitCancellation() }) { emptyList() }
        }
        job.cancel()
        job.join()
        assertTrue(job.isCancelled)
        assertNull(written)
    }
}
