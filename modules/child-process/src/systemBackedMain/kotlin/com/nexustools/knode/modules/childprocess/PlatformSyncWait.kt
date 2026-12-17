package com.nexustools.knode.modules.childprocess

import com.nexustools.knode.runtime.knodeBlockingIoDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.runBlocking

internal fun <T> runChildSyncBlocking(block: suspend CoroutineScope.() -> T): T =
    runBlocking(knodeBlockingIoDispatcher, block)
