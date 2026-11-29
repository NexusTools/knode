package com.nexustools.knode.modules.asynchooks

internal actual object AsyncContextStoragePlatform {
    private val threadLocal = object : ThreadLocal<AsyncExecutionSnapshot>() {
        override fun initialValue(): AsyncExecutionSnapshot = AsyncExecutionSnapshot.ROOT
    }

    actual fun currentSnapshot(): AsyncExecutionSnapshot =
        threadLocal.get() ?: AsyncExecutionSnapshot.ROOT

    actual fun setSnapshot(snapshot: AsyncExecutionSnapshot) {
        threadLocal.set(snapshot)
    }
}
