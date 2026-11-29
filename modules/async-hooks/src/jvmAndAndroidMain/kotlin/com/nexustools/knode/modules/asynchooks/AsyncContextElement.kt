package com.nexustools.knode.modules.asynchooks

import kotlinx.coroutines.ThreadContextElement
import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext

actual class AsyncContextElement actual constructor(
    actual val snapshot: AsyncExecutionSnapshot
) : AbstractCoroutineContextElement(Key), ThreadContextElement<AsyncExecutionSnapshot> {
    override fun updateThreadContext(context: CoroutineContext): AsyncExecutionSnapshot {
        val prev = AsyncContextStoragePlatform.currentSnapshot()
        AsyncContextStoragePlatform.setSnapshot(snapshot)
        return prev
    }

    override fun restoreThreadContext(context: CoroutineContext, oldState: AsyncExecutionSnapshot) {
        AsyncContextStoragePlatform.setSnapshot(oldState)
    }

    actual companion object Key : CoroutineContext.Key<AsyncContextElement> {
        actual fun capture(): AsyncContextElement =
            AsyncContextElement(AsyncContextStoragePlatform.currentSnapshot())
    }
}
