package com.nexustools.knode.runtime

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.asCoroutineDispatcher
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger

private val knodeBlockingIoThreadCounter = AtomicInteger(0)

actual val knodeBlockingIoDispatcher: CoroutineDispatcher = Executors.newCachedThreadPool { runnable ->
    Thread(runnable, "knode-blocking-io-${knodeBlockingIoThreadCounter.incrementAndGet()}").apply {
        isDaemon = true
    }
}.asCoroutineDispatcher()
