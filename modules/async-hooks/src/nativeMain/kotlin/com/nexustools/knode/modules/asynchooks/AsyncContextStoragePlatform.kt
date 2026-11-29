package com.nexustools.knode.modules.asynchooks

import kotlin.native.concurrent.ThreadLocal

@ThreadLocal
private var nativeCurrentSnapshot: AsyncExecutionSnapshot = AsyncExecutionSnapshot.ROOT

internal actual object AsyncContextStoragePlatform {
    actual fun currentSnapshot(): AsyncExecutionSnapshot = nativeCurrentSnapshot

    actual fun setSnapshot(snapshot: AsyncExecutionSnapshot) {
        nativeCurrentSnapshot = snapshot
    }
}
