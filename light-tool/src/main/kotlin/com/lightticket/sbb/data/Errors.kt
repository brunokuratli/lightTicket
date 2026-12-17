package com.lightticket.sbb.data

import kotlinx.coroutines.CancellationException

/**
 * Runs [block]; any error becomes [onError]'s value, except a cancellation:
 * that is rethrown. A cancelled (outdated) request must end silently and never
 * write an error text or an empty list over a newer result.
 */
inline fun <T> unlessCancelled(block: () -> T, onError: (Exception) -> T): T =
    try {
        block()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        onError(e)
    }
