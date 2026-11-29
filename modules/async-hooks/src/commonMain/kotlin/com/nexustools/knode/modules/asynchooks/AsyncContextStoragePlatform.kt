package com.nexustools.knode.modules.asynchooks

internal expect object AsyncContextStoragePlatform {
    fun currentSnapshot(): AsyncExecutionSnapshot
    fun setSnapshot(snapshot: AsyncExecutionSnapshot)
}
