package com.files.manager.util

import android.os.CancellationSignal
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume

// @see androidx.room.CoroutinesRoom.execute

/**
 * Scope for the blocking work below. It is canceled per call, so a single app-wide scope is safe
 * and avoids the discouraged GlobalScope.
 */
private val cancellationSignalScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

suspend fun <T> runWithCancellationSignal(block: (CancellationSignal) -> T): T {
    val signal = CancellationSignal()
    return suspendCancellableCoroutine { continuation ->
        val job = cancellationSignalScope.launch {
            continuation.resume(block(signal))
        }
        continuation.invokeOnCancellation {
            signal.cancel()
            job.cancel()
        }
    }
}
