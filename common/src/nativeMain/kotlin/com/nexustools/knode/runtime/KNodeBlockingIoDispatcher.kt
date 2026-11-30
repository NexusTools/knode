package com.nexustools.knode.runtime

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO

actual val knodeBlockingIoDispatcher: CoroutineDispatcher = Dispatchers.IO
