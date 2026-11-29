package com.nexustools.knode.modules.childprocess

import kotlinx.coroutines.CoroutineScope

internal expect fun <T> runChildSyncBlocking(block: suspend CoroutineScope.() -> T): T
