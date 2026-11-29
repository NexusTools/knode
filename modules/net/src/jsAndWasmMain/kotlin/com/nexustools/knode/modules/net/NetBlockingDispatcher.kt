package com.nexustools.knode.modules.net

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers

internal actual val netBlockingDispatcher: CoroutineDispatcher = Dispatchers.Default
