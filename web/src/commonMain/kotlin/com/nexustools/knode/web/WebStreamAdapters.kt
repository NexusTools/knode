@file:OptIn(ExperimentalWasmJsInterop::class)

package com.nexustools.knode.web

import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.buffer.KNodeByteOrder
import com.nexustools.knode.exception.KNodeException
import com.nexustools.knode.io.KNodeDisposable
import com.nexustools.knode.io.KNodeDuplex
import com.nexustools.knode.io.KNodeReadable
import com.nexustools.knode.io.KNodeWritable
import com.nexustools.knode.loop.KNodeEventLoop
import com.nexustools.knode.promise.KNodePromise
import kotlin.js.ExperimentalWasmJsInterop
import kotlin.js.JsAny

internal class WebReadableStreamAdapter(
    private val rawStream: JsAny
) : KNodeReadable {
    private var reader: JsAny? = null
    private var pausedFlag: Boolean = true
    private var endedFlag: Boolean = false
    private var disposedFlag: Boolean = false
    private var pumping: Boolean = false
    private var totalRead: Long = 0L
    private val pendingQueue = ArrayDeque<KNodeBuffer>()
    private val dataListeners = mutableListOf<(KNodeBuffer) -> Unit>()
    private val endListeners = mutableListOf<() -> Unit>()
    private val errorListeners = mutableListOf<(Throwable) -> Unit>()
    private val closeListeners = mutableListOf<() -> Unit>()

    override val isReadable: Boolean
        get() = !endedFlag && !disposedFlag

    override val isPaused: Boolean
        get() = pausedFlag

    override val isEnded: Boolean
        get() = endedFlag

    override val bytesRead: Long
        get() = totalRead

    override var byteOrder: KNodeByteOrder = KNodeByteOrder.LITTLE_ENDIAN

    override val isDisposed: Boolean
        get() = disposedFlag

    private fun ensureReader(): JsAny {
        val current = reader
        if (current != null) return current
        val r = WebPlatformBridge.call0(rawStream, "getReader")!!
        reader = r
        return r
    }

    override fun read(maxBytes: Int): KNodePromise<KNodeBuffer?> {
        if (pendingQueue.isNotEmpty()) {
            val head = pendingQueue.removeFirst()
            if (head.length <= maxBytes) {
                return KNodePromise.resolve(head)
            }
            val slice = head.subarray(0, maxBytes)
            pendingQueue.addFirst(head.subarray(maxBytes, head.length))
            return KNodePromise.resolve(slice)
        }
        if (endedFlag || disposedFlag) return KNodePromise.resolve(null)
        val r = ensureReader()
        val p = WebPlatformBridge.call0(r, "read")!!
        return WebPlatformBridge.promiseToKNode(p, syscall = "read") { res ->
            val done = WebPlatformBridge.asBoolean(WebPlatformBridge.getProp(res!!, "done")) ?: false
            if (done) {
                markEnded()
                null
            } else {
                val rawChunk = WebPlatformBridge.getProp(res, "value")
                val buf = WebHelpers.toKNodeBufferAny(rawChunk)
                totalRead += buf.length
                if (buf.length > maxBytes) {
                    pendingQueue.addFirst(buf.subarray(maxBytes, buf.length))
                    buf.subarray(0, maxBytes)
                } else {
                    buf
                }
            }
        }
    }

    override fun readAll(): KNodePromise<KNodeBuffer> {
        if (endedFlag && pendingQueue.isEmpty()) return KNodePromise.resolve(KNodeBuffer.EMPTY)
        val resolvers = KNodePromise.withResolvers<KNodeBuffer>(WebHelpers.activeEventLoop())
        val collected = mutableListOf<KNodeBuffer>()
        while (pendingQueue.isNotEmpty()) {
            collected.add(pendingQueue.removeFirst())
        }
        val r = ensureReader()
        fun pump() {
            val p = WebPlatformBridge.call0(r, "read")!!
            WebPlatformBridge.promiseToKNode(p, syscall = "read") { it!! }.then(
                onFulfilled = { res ->
                    val done = WebPlatformBridge.asBoolean(WebPlatformBridge.getProp(res, "done")) ?: false
                    if (done) {
                        markEnded()
                        resolvers.resolve(KNodeBuffer.concat(collected))
                    } else {
                        val v = WebPlatformBridge.getProp(res, "value")
                        if (v != null && !WebPlatformBridge.isNullOrUndefined(v)) {
                            val buf = WebHelpers.toKNodeBufferAny(v)
                            totalRead += buf.length
                            collected.add(buf)
                        }
                        pump()
                    }
                },
                onRejected = { err ->
                    notifyError(err)
                    resolvers.reject(err)
                }
            )
        }
        pump()
        return resolvers.promise
    }

    override fun pause(): KNodeReadable {
        pausedFlag = true
        return this
    }

    override fun resume(): KNodeReadable {
        pausedFlag = false
        startPumpLoop()
        return this
    }

    override fun unshift(buffer: KNodeBuffer) {
        if (buffer.length > 0) {
            pendingQueue.addFirst(buffer)
        }
    }

    override fun pipe(destination: KNodeWritable, endDestination: Boolean): KNodePromise<Long> {
        val resolvers = KNodePromise.withResolvers<Long>(WebHelpers.activeEventLoop())
        var transferred = 0L
        var settled = false
        var dData: KNodeDisposable? = null
        var dEnd: KNodeDisposable? = null
        var dErrSrc: KNodeDisposable? = null
        var dErrDst: KNodeDisposable? = null

        fun cleanup() {
            dData?.dispose(); dEnd?.dispose(); dErrSrc?.dispose(); dErrDst?.dispose()
        }

        dData = onData { chunk ->
            transferred += chunk.length
            val ok = destination.write(chunk)
            if (!ok) {
                pause()
                destination.flush().then { resume() }
            }
        }
        dEnd = onEnd {
            if (endDestination) {
                destination.end().then(
                    onFulfilled = {
                        if (!settled) {
                            settled = true
                            cleanup()
                            resolvers.resolve(transferred)
                        }
                    },
                    onRejected = { err ->
                        if (!settled) {
                            settled = true
                            cleanup()
                            resolvers.reject(err)
                        }
                    }
                )
            } else if (!settled) {
                settled = true
                cleanup()
                resolvers.resolve(transferred)
            }
        }
        dErrSrc = onError { err ->
            if (!settled) {
                settled = true
                cleanup()
                resolvers.reject(err)
            }
        }
        dErrDst = destination.onError { err ->
            if (!settled) {
                settled = true
                cleanup()
                resolvers.reject(err)
            }
        }
        resume()
        return resolvers.promise
    }

    override fun onData(listener: (KNodeBuffer) -> Unit): KNodeDisposable {
        dataListeners.add(listener)
        if (pausedFlag) {
            pausedFlag = false
            startPumpLoop()
        }
        return listenerDisp(dataListeners, listener)
    }

    override fun onEnd(listener: () -> Unit): KNodeDisposable {
        if (endedFlag) {
            listener()
            return noopDisp()
        }
        endListeners.add(listener)
        return listenerDisp(endListeners, listener)
    }

    override fun onError(listener: (Throwable) -> Unit): KNodeDisposable {
        errorListeners.add(listener)
        return listenerDisp(errorListeners, listener)
    }

    override fun onClose(listener: () -> Unit): KNodeDisposable {
        if (disposedFlag) {
            listener()
            return noopDisp()
        }
        closeListeners.add(listener)
        return listenerDisp(closeListeners, listener)
    }

    override fun close(): KNodePromise<Unit> {
        if (disposedFlag) return KNodePromise.resolve(Unit)
        disposedFlag = true
        val target = reader ?: rawStream
        val p = WebPlatformBridge.call0(target, "cancel")
        notifyClose()
        return if (p != null) {
            WebPlatformBridge.promiseToKNode(p, syscall = "close") { Unit }
        } else {
            KNodePromise.resolve(Unit)
        }
    }

    override fun dispose() {
        if (!disposedFlag) {
            disposedFlag = true
            val target = reader ?: rawStream
            WebPlatformBridge.call0(target, "cancel")
            notifyClose()
        }
    }

    private fun startPumpLoop() {
        if (pumping || pausedFlag || endedFlag || disposedFlag) return
        pumping = true
        while (pendingQueue.isNotEmpty() && !pausedFlag && !disposedFlag) {
            val chunk = pendingQueue.removeFirst()
            for (l in dataListeners.toList()) l(chunk)
        }
        if (pausedFlag || endedFlag || disposedFlag) {
            pumping = false
            return
        }
        val r = ensureReader()
        fun step() {
            if (pausedFlag || endedFlag || disposedFlag) {
                pumping = false
                return
            }
            val p = WebPlatformBridge.call0(r, "read")!!
            WebPlatformBridge.promiseToKNode(p, syscall = "read") { it!! }.then(
                onFulfilled = { res ->
                    if (disposedFlag || endedFlag) {
                        pumping = false
                        if (disposedFlag) {
                            WebPlatformBridge.call0(r, "cancel")
                        }
                        return@then
                    }
                    val done = WebPlatformBridge.asBoolean(WebPlatformBridge.getProp(res, "done")) ?: false
                    if (done) {
                        pumping = false
                        markEnded()
                    } else {
                        val v = WebPlatformBridge.getProp(res, "value")
                        if (v != null && !WebPlatformBridge.isNullOrUndefined(v)) {
                            val buf = WebHelpers.toKNodeBufferAny(v)
                            totalRead += buf.length
                            if (pausedFlag) {
                                pendingQueue.addLast(buf)
                                pumping = false
                                return@then
                            }
                            for (l in dataListeners.toList()) l(buf)
                        }
                        if (pausedFlag || endedFlag || disposedFlag) {
                            pumping = false
                            if (disposedFlag) {
                                WebPlatformBridge.call0(r, "cancel")
                            }
                            return@then
                        }
                        step()
                    }
                },
                onRejected = { err ->
                    pumping = false
                    notifyError(err)
                }
            )
        }
        step()
    }

    private fun markEnded() {
        if (!endedFlag) {
            endedFlag = true
            for (l in endListeners.toList()) l()
        }
    }

    private fun notifyError(err: Throwable) {
        for (l in errorListeners.toList()) l(err)
    }

    private fun notifyClose() {
        for (l in closeListeners.toList()) l()
    }

    private fun <T> listenerDisp(list: MutableList<T>, listener: T): KNodeDisposable = object : KNodeDisposable {
        override var isDisposed: Boolean = false
        override fun dispose() {
            if (!isDisposed) {
                isDisposed = true
                list.remove(listener)
            }
        }
    }

    private fun noopDisp(): KNodeDisposable = object : KNodeDisposable {
        override val isDisposed: Boolean = true
        override fun dispose() {}
    }
}

internal class WebMemoryReadable(
    initialData: KNodeBuffer
) : KNodeReadable {
    private val queue = ArrayDeque<KNodeBuffer>()
    private var endedFlag = false
    private var pausedFlag = true
    private var disposedFlag = false
    private var totalRead = 0L
    private val dataListeners = mutableListOf<(KNodeBuffer) -> Unit>()
    private val endListeners = mutableListOf<() -> Unit>()
    private val errorListeners = mutableListOf<(Throwable) -> Unit>()
    private val closeListeners = mutableListOf<() -> Unit>()

    init {
        if (initialData.length > 0) {
            queue.addLast(initialData)
        } else {
            endedFlag = true
        }
    }

    override val isReadable: Boolean get() = !endedFlag && !disposedFlag
    override val isPaused: Boolean get() = pausedFlag
    override val isEnded: Boolean get() = endedFlag
    override val bytesRead: Long get() = totalRead
    override var byteOrder: KNodeByteOrder = KNodeByteOrder.LITTLE_ENDIAN
    override val isDisposed: Boolean get() = disposedFlag

    override fun read(maxBytes: Int): KNodePromise<KNodeBuffer?> {
        if (queue.isEmpty()) {
            markEnded()
            return KNodePromise.resolve(null)
        }
        val first = queue.removeFirst()
        val out = if (first.length > maxBytes) {
            queue.addFirst(first.subarray(maxBytes, first.length))
            first.subarray(0, maxBytes)
        } else {
            first
        }
        totalRead += out.length
        if (queue.isEmpty()) markEnded()
        return KNodePromise.resolve(out)
    }

    override fun readAll(): KNodePromise<KNodeBuffer> {
        val list = mutableListOf<KNodeBuffer>()
        while (queue.isNotEmpty()) {
            val c = queue.removeFirst()
            totalRead += c.length
            list.add(c)
        }
        markEnded()
        return KNodePromise.resolve(KNodeBuffer.concat(list))
    }

    override fun pause(): KNodeReadable {
        pausedFlag = true
        return this
    }

    override fun resume(): KNodeReadable {
        pausedFlag = false
        drain()
        return this
    }

    override fun unshift(buffer: KNodeBuffer) {
        if (buffer.length > 0) {
            queue.addFirst(buffer)
            endedFlag = false
        }
    }

    override fun pipe(destination: KNodeWritable, endDestination: Boolean): KNodePromise<Long> {
        var transferred = 0L
        while (queue.isNotEmpty()) {
            val chunk = queue.removeFirst()
            transferred += chunk.length
            totalRead += chunk.length
            destination.write(chunk)
        }
        markEnded()
        return if (endDestination) {
            destination.end().then { transferred }
        } else {
            KNodePromise.resolve(transferred)
        }
    }

    override fun onData(listener: (KNodeBuffer) -> Unit): KNodeDisposable {
        dataListeners.add(listener)
        if (pausedFlag) {
            pausedFlag = false
            drain()
        }
        return disp(dataListeners, listener)
    }

    override fun onEnd(listener: () -> Unit): KNodeDisposable {
        if (endedFlag) {
            listener()
            return object : KNodeDisposable { override val isDisposed: Boolean = true; override fun dispose() {} }
        }
        endListeners.add(listener)
        return disp(endListeners, listener)
    }

    override fun onError(listener: (Throwable) -> Unit): KNodeDisposable {
        errorListeners.add(listener)
        return disp(errorListeners, listener)
    }

    override fun onClose(listener: () -> Unit): KNodeDisposable {
        closeListeners.add(listener)
        return disp(closeListeners, listener)
    }

    override fun close(): KNodePromise<Unit> {
        dispose()
        return KNodePromise.resolve(Unit)
    }

    override fun dispose() {
        if (!disposedFlag) {
            disposedFlag = true
            queue.clear()
            for (l in closeListeners.toList()) l()
        }
    }

    private fun drain() {
        while (!pausedFlag && queue.isNotEmpty()) {
            val chunk = queue.removeFirst()
            totalRead += chunk.length
            for (l in dataListeners.toList()) l(chunk)
        }
        if (queue.isEmpty()) markEnded()
    }

    private fun markEnded() {
        if (!endedFlag) {
            endedFlag = true
            for (l in endListeners.toList()) l()
        }
    }

    private fun <T> disp(list: MutableList<T>, item: T): KNodeDisposable = object : KNodeDisposable {
        override var isDisposed: Boolean = false
        override fun dispose() {
            if (!isDisposed) {
                isDisposed = true
                list.remove(item)
            }
        }
    }
}

internal open class WebMemoryWritable(
    override var highWaterMark: Int = 16384,
    private val onCommit: ((KNodeBuffer) -> KNodePromise<Unit>)? = null
) : KNodeWritable {
    private val collected = mutableListOf<KNodeBuffer>()
    private var endingFlag = false
    private var finishedFlag = false
    private var disposedFlag = false
    private var totalWritten = 0L
    private var commitPromise: KNodePromise<Unit>? = null
    private val drainListeners = mutableListOf<() -> Unit>()
    private val finishListeners = mutableListOf<() -> Unit>()
    private val errorListeners = mutableListOf<(Throwable) -> Unit>()
    private val closeListeners = mutableListOf<() -> Unit>()

    override val isWritable: Boolean get() = !endingFlag && !finishedFlag && !disposedFlag
    override val isFinished: Boolean get() = finishedFlag
    override val bytesWritten: Long get() = totalWritten
    override var byteOrder: KNodeByteOrder = KNodeByteOrder.LITTLE_ENDIAN
    override val isDisposed: Boolean get() = disposedFlag

    override fun write(buffer: KNodeBuffer): Boolean {
        if (!isWritable) throw KNodeException("Cannot write after end/close", code = "ERR_STREAM_WRITE_AFTER_END")
        totalWritten += buffer.length
        if (buffer.length > 0) {
            collected.add(buffer)
        }
        return buffer.length < highWaterMark
    }

    override fun flush(): KNodePromise<Unit> {
        for (l in drainListeners.toList()) l()
        return commitPromise ?: KNodePromise.resolve(Unit)
    }

    override fun end(finalBuffer: KNodeBuffer?): KNodePromise<Unit> {
        if (finishedFlag) {
            return KNodePromise.resolve(Unit)
        }
        commitPromise?.let { return it }
        if (finalBuffer != null && finalBuffer.length > 0) {
            write(finalBuffer)
        }
        endingFlag = true
        val combined = if (collected.isEmpty()) KNodeBuffer.EMPTY else KNodeBuffer.concat(collected)
        collected.clear()
        val rawCommit = try {
            onCommit?.invoke(combined) ?: KNodePromise.resolve(Unit)
        } catch (err: Throwable) {
            for (l in errorListeners.toList()) l(err)
            return KNodePromise.reject(err)
        }
        val finalized = rawCommit.then {
            if (!finishedFlag) {
                finishedFlag = true
                for (l in finishListeners.toList()) l()
            }
        }.catchError { err ->
            for (l in errorListeners.toList()) l(err)
            throw err
        }
        commitPromise = finalized
        return finalized
    }

    override fun onDrain(listener: () -> Unit): KNodeDisposable {
        drainListeners.add(listener)
        return disp(drainListeners, listener)
    }

    override fun onFinish(listener: () -> Unit): KNodeDisposable {
        if (finishedFlag) {
            listener()
            return object : KNodeDisposable { override val isDisposed: Boolean = true; override fun dispose() {} }
        }
        finishListeners.add(listener)
        return disp(finishListeners, listener)
    }

    override fun onError(listener: (Throwable) -> Unit): KNodeDisposable {
        errorListeners.add(listener)
        return disp(errorListeners, listener)
    }

    override fun onClose(listener: () -> Unit): KNodeDisposable {
        closeListeners.add(listener)
        return disp(closeListeners, listener)
    }

    override fun close(): KNodePromise<Unit> {
        dispose()
        return KNodePromise.resolve(Unit)
    }

    override fun dispose() {
        if (!disposedFlag) {
            disposedFlag = true
            for (l in closeListeners.toList()) l()
        }
    }

    private fun <T> disp(list: MutableList<T>, item: T): KNodeDisposable = object : KNodeDisposable {
        override var isDisposed: Boolean = false
        override fun dispose() {
            if (!isDisposed) {
                isDisposed = true
                list.remove(item)
            }
        }
    }
}

internal class WebPassThroughDuplex(
    override var highWaterMark: Int = 16384
) : KNodeDuplex {
    private val queue = ArrayDeque<KNodeBuffer>()
    private var endedFlag = false
    private var finishedFlag = false
    private var pausedFlag = true
    private var disposedFlag = false
    private var totalRead = 0L
    private var totalWritten = 0L
    private val dataListeners = mutableListOf<(KNodeBuffer) -> Unit>()
    private val endListeners = mutableListOf<() -> Unit>()
    private val drainListeners = mutableListOf<() -> Unit>()
    private val finishListeners = mutableListOf<() -> Unit>()
    private val errorListeners = mutableListOf<(Throwable) -> Unit>()
    private val closeListeners = mutableListOf<() -> Unit>()

    override var byteOrder: KNodeByteOrder = KNodeByteOrder.LITTLE_ENDIAN
    override val isReadable: Boolean get() = !endedFlag && !disposedFlag
    override val isPaused: Boolean get() = pausedFlag
    override val isEnded: Boolean get() = endedFlag
    override val bytesRead: Long get() = totalRead
    override val isWritable: Boolean get() = !finishedFlag && !disposedFlag
    override val isFinished: Boolean get() = finishedFlag
    override val bytesWritten: Long get() = totalWritten
    override val isDisposed: Boolean get() = disposedFlag

    override fun write(buffer: KNodeBuffer): Boolean {
        if (!isWritable) throw KNodeException("Stream already ended", code = "ERR_STREAM_WRITE_AFTER_END")
        totalWritten += buffer.length
        if (!pausedFlag && dataListeners.isNotEmpty()) {
            totalRead += buffer.length
            for (l in dataListeners.toList()) l(buffer)
        } else {
            queue.addLast(buffer)
        }
        return queue.sumOf { it.length } < highWaterMark
    }

    override fun flush(): KNodePromise<Unit> {
        for (l in drainListeners.toList()) l()
        return KNodePromise.resolve(Unit)
    }

    override fun end(finalBuffer: KNodeBuffer?): KNodePromise<Unit> {
        if (finalBuffer != null && finalBuffer.length > 0) write(finalBuffer)
        if (!finishedFlag) {
            finishedFlag = true
            for (l in finishListeners.toList()) l()
        }
        if (queue.isEmpty() && !endedFlag) {
            endedFlag = true
            for (l in endListeners.toList()) l()
        }
        return KNodePromise.resolve(Unit)
    }

    override fun read(maxBytes: Int): KNodePromise<KNodeBuffer?> {
        if (queue.isEmpty()) {
            if (finishedFlag && !endedFlag) {
                endedFlag = true
                for (l in endListeners.toList()) l()
            }
            return KNodePromise.resolve(null)
        }
        val first = queue.removeFirst()
        val out = if (first.length > maxBytes) {
            queue.addFirst(first.subarray(maxBytes, first.length))
            first.subarray(0, maxBytes)
        } else {
            first
        }
        totalRead += out.length
        if (queue.isEmpty() && finishedFlag && !endedFlag) {
            endedFlag = true
            for (l in endListeners.toList()) l()
        }
        return KNodePromise.resolve(out)
    }

    override fun readAll(): KNodePromise<KNodeBuffer> {
        val list = mutableListOf<KNodeBuffer>()
        while (queue.isNotEmpty()) {
            val c = queue.removeFirst()
            totalRead += c.length
            list.add(c)
        }
        if (finishedFlag && !endedFlag) {
            endedFlag = true
            for (l in endListeners.toList()) l()
        }
        return KNodePromise.resolve(KNodeBuffer.concat(list))
    }

    override fun pause(): KNodeReadable {
        pausedFlag = true
        return this
    }

    override fun resume(): KNodeReadable {
        pausedFlag = false
        while (queue.isNotEmpty() && !pausedFlag) {
            val c = queue.removeFirst()
            totalRead += c.length
            for (l in dataListeners.toList()) l(c)
        }
        if (queue.isEmpty() && finishedFlag && !endedFlag) {
            endedFlag = true
            for (l in endListeners.toList()) l()
        }
        return this
    }

    override fun unshift(buffer: KNodeBuffer) {
        if (buffer.length > 0) queue.addFirst(buffer)
    }

    override fun pipe(destination: KNodeWritable, endDestination: Boolean): KNodePromise<Long> {
        var transferred = 0L
        while (queue.isNotEmpty()) {
            val c = queue.removeFirst()
            transferred += c.length
            totalRead += c.length
            destination.write(c)
        }
        if (endDestination && finishedFlag) {
            return destination.end().then { transferred }
        }
        return KNodePromise.resolve(transferred)
    }

    override fun onData(listener: (KNodeBuffer) -> Unit): KNodeDisposable {
        dataListeners.add(listener)
        if (pausedFlag) resume()
        return disp(dataListeners, listener)
    }

    override fun onEnd(listener: () -> Unit): KNodeDisposable {
        endListeners.add(listener)
        return disp(endListeners, listener)
    }

    override fun onDrain(listener: () -> Unit): KNodeDisposable {
        drainListeners.add(listener)
        return disp(drainListeners, listener)
    }

    override fun onFinish(listener: () -> Unit): KNodeDisposable {
        finishListeners.add(listener)
        return disp(finishListeners, listener)
    }

    override fun onError(listener: (Throwable) -> Unit): KNodeDisposable {
        errorListeners.add(listener)
        return disp(errorListeners, listener)
    }

    override fun onClose(listener: () -> Unit): KNodeDisposable {
        closeListeners.add(listener)
        return disp(closeListeners, listener)
    }

    override fun close(): KNodePromise<Unit> {
        dispose()
        return KNodePromise.resolve(Unit)
    }

    override fun dispose() {
        if (!disposedFlag) {
            disposedFlag = true
            for (l in closeListeners.toList()) l()
        }
    }

    private fun <T> disp(list: MutableList<T>, item: T): KNodeDisposable = object : KNodeDisposable {
        override var isDisposed: Boolean = false
        override fun dispose() {
            if (!isDisposed) {
                isDisposed = true
                list.remove(item)
            }
        }
    }
}
