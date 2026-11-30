package com.nexustools.knode.runtime

import kotlinx.coroutines.CoroutineDispatcher

/**
 * Shared blocking I/O [CoroutineDispatcher] mapped to `Dispatchers.IO` on JVM/Android/Native
 * and `Dispatchers.Default` on JS/Wasm.
 */
expect val knodeBlockingIoDispatcher: CoroutineDispatcher
