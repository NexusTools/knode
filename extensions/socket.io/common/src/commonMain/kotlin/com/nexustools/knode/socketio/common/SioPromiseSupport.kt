package com.nexustools.knode.socketio.common

import com.nexustools.knode.promise.KNodePromise
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred

/**
 * Shared coroutine wakeup helper for awaiting [KNodePromise] instances across Socket.IO client and server.
 */
object SioPromiseSupport {
    suspend fun <T> await(promise: KNodePromise<T>): T {
        val deferred = CompletableDeferred<T>()
        promise.then(
            onFulfilled = { value -> deferred.complete(value) },
            onRejected = { err -> deferred.completeExceptionally(err) }
        )
        return try {
            deferred.await()
        } catch (err: CancellationException) {
            deferred.cancel(err)
            throw err
        }
    }
}
