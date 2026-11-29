package com.nexustools.knode.conformance

import com.nexustools.knode.loop.KNodeEventLoop
import com.nexustools.knode.promise.KNodePromise
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout

/**
 * Shared coroutine/event-loop helper allowing async `KNodePromise` and callback-driven
 * specs to execute uniformly across JVM, Android, Native, JS, and WasmJs targets.
 */
internal object ConformanceLoopHelper {
    suspend fun <T> awaitPromise(
        timeoutMs: Long = 15_000L,
        block: (KNodeEventLoop) -> KNodePromise<T>
    ): T = withTimeout(timeoutMs) {
        val loop = KNodeEventLoop.current()
        if (loop !== KNodeEventLoop.default || loop.isRunning) {
            loop.withCurrent { block(loop) }.await()
        } else {
            val deferred = CompletableDeferred<T>()
            coroutineScope {
                val pumpJob = launch { loop.runAsync() }
                try {
                    loop.withCurrent {
                        block(loop)
                            .then { value -> deferred.complete(value) }
                            .catchError { err -> deferred.completeExceptionally(err) }
                    }
                    deferred.await()
                } finally {
                    loop.stop()
                    pumpJob.cancel()
                }
            }
        }
    }

    suspend fun runCallbacks(
        timeoutMs: Long = 15_000L,
        setup: (loop: KNodeEventLoop, finish: (Throwable?) -> Unit) -> Unit
    ) = withTimeout(timeoutMs) {
        val loop = KNodeEventLoop.current()
        val done = CompletableDeferred<Unit>()
        if (loop !== KNodeEventLoop.default || loop.isRunning) {
            loop.withCurrent {
                setup(loop) { err ->
                    if (!done.isCompleted) {
                        if (err != null) done.completeExceptionally(err) else done.complete(Unit)
                    }
                }
            }
            done.await()
        } else {
            coroutineScope {
                val pumpJob = launch { loop.runAsync() }
                try {
                    loop.withCurrent {
                        setup(loop) { err ->
                            if (!done.isCompleted) {
                                if (err != null) done.completeExceptionally(err) else done.complete(Unit)
                            }
                        }
                    }
                    done.await()
                } finally {
                    loop.stop()
                    pumpJob.cancel()
                }
            }
        }
    }
}
