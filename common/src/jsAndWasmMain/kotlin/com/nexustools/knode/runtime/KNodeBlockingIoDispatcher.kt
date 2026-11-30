package com.nexustools.knode.runtime

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers

actual val knodeBlockingIoDispatcher: CoroutineDispatcher = Dispatchers.Default
