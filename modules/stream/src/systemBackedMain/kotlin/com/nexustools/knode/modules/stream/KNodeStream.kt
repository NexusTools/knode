package com.nexustools.knode.modules.stream

import com.nexustools.knode.api.KNodeStreamModule

/**
 * Native/JVM `node:stream` implementation backed by [DefaultStreamModule].
 */
actual object KNodeStream : KNodeStreamModule by DefaultStreamModule {
    actual val promises: KNodeStreamPromises
        get() = KNodeStreamPromises
}
