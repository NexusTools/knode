package com.nexustools.knode.modules.stream

import com.nexustools.knode.io.KNodeDisposable
import com.nexustools.knode.io.KNodeReadable
import com.nexustools.knode.io.KNodeTransform
import com.nexustools.knode.io.KNodeWritable
import com.nexustools.knode.promise.KNodePromise

/**
 * Promise-based `node:stream/promises` helpers for `pipeline` and `finished`.
 */
object KNodeStreamPromises {
    fun pipeline(
        source: KNodeReadable,
        vararg transforms: KNodeTransform,
        destination: KNodeWritable
    ): KNodePromise<Unit> = KNodeStream.pipeline(source, *transforms, destination = destination)

    fun finished(stream: KNodeDisposable): KNodePromise<Unit> = KNodeStream.finished(stream)
}
