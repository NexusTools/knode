package com.nexustools.knode.modules.asynchooks

import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext

/**
 * [CoroutineContext.Element] propagating [AsyncExecutionSnapshot] (and thread-local
 * [AsyncLocalStorage] bindings on JVM/Android via `ThreadContextElement`) across coroutine hops.
 */
expect class AsyncContextElement(
    snapshot: AsyncExecutionSnapshot
) : AbstractCoroutineContextElement {
    val snapshot: AsyncExecutionSnapshot

    companion object Key : CoroutineContext.Key<AsyncContextElement> {
        fun capture(): AsyncContextElement
    }
}
