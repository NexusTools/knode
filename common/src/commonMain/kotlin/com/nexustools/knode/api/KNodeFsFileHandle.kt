package com.nexustools.knode.api

import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.buffer.KNodeBufferEncoding
import com.nexustools.knode.io.KNodeDisposable
import com.nexustools.knode.model.KNodeFsStats
import com.nexustools.knode.promise.KNodePromise

/**
 * Open asynchronous file handle returned by `fs.open`.
 */
interface KNodeFsFileHandle : KNodeDisposable {
    val fd: Int

    fun read(buffer: KNodeBuffer, offset: Int = 0, length: Int = buffer.length - offset, position: Long? = null): KNodePromise<Int>
    fun readFile(): KNodePromise<KNodeBuffer>
    fun write(buffer: KNodeBuffer, offset: Int = 0, length: Int = buffer.length - offset, position: Long? = null): KNodePromise<Int>
    fun writeString(data: String, position: Long? = null, encoding: KNodeBufferEncoding = KNodeBufferEncoding.UTF8): KNodePromise<Int>
    fun stat(): KNodePromise<KNodeFsStats>
    fun truncate(length: Long = 0L): KNodePromise<Unit>
    fun sync(): KNodePromise<Unit>
    fun datasync(): KNodePromise<Unit>
    fun close(): KNodePromise<Unit>
}
