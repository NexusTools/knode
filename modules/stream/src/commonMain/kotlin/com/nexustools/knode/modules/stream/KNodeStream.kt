package com.nexustools.knode.modules.stream

import com.nexustools.knode.api.KNodeStreamModule

/**
 * Built-in `node:stream` module implementation supporting `Readable`, `Writable`,
 * `Duplex`, `Transform`, `PassThrough`, `pipeline`, `finished`, and `stream/promises`.
 */
expect object KNodeStream : KNodeStreamModule {
    val promises: KNodeStreamPromises
}
