package com.nexustools.knode.modules.asynchooks

import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext

actual class AsyncContextElement actual constructor(
    actual val snapshot: AsyncExecutionSnapshot
) : AbstractCoroutineContextElement(Key) {
    actual companion object Key : CoroutineContext.Key<AsyncContextElement> {
        actual fun capture(): AsyncContextElement =
            AsyncContextElement(AsyncContextStoragePlatform.currentSnapshot())
    }
}
