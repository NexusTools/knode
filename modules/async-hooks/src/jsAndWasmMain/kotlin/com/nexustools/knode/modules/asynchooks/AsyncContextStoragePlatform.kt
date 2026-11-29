package com.nexustools.knode.modules.asynchooks

internal actual object AsyncContextStoragePlatform {
    private var current: AsyncExecutionSnapshot = AsyncExecutionSnapshot.ROOT

    actual fun currentSnapshot(): AsyncExecutionSnapshot = current

    actual fun setSnapshot(snapshot: AsyncExecutionSnapshot) {
        current = snapshot
    }
}
