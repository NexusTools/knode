package com.nexustools.knode.system.io

import kotlinx.coroutines.CoroutineDispatcher

internal expect object KNodeIoPlatformSupport {
    fun createBoundedIoDispatcher(maxWorkers: Int): CoroutineDispatcher
    fun currentTimeMillis(): Long
    fun monotonicNanos(): Long
}
