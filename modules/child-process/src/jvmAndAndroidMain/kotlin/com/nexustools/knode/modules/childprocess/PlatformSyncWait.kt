package com.nexustools.knode.modules.childprocess

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking

internal actual fun <T> runChildSyncBlocking(block: suspend CoroutineScope.() -> T): T =
    runBlocking(Dispatchers.Default, block)
