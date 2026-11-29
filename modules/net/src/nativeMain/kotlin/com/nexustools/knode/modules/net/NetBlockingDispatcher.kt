package com.nexustools.knode.modules.net

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO

internal actual val netBlockingDispatcher: CoroutineDispatcher = Dispatchers.IO
