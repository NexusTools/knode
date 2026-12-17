package com.nexustools.knode.modules.workerthreads

import com.nexustools.knode.api.KNodeWorker
import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.events.KNodeEventEmitter
import com.nexustools.knode.events.KNodeEventListener
import com.nexustools.knode.exception.KNodeException
import com.nexustools.knode.io.KNodeDisposable
import com.nexustools.knode.io.KNodeReadable
import com.nexustools.knode.io.KNodeWritable
import com.nexustools.knode.loop.KNodeEventLoop
import com.nexustools.knode.model.KNodeStreamOptions
import com.nexustools.knode.model.KNodeWorkerOptions
import com.nexustools.knode.modules.stream.Readable
import com.nexustools.knode.modules.stream.Writable
import com.nexustools.knode.promise.KNodePromise
import com.nexustools.knode.promise.KNodePromiseResolvers
import com.nexustools.knode.runtime.KNodePlatformLock

/**
 * Node.js-compatible [KNodeWorker] backed by a dedicated OS worker thread,
 * isolated [KNodeEventLoop], and paired [MessagePort] messaging channel.
 */
open class Worker internal constructor(
    override val threadId: Int,
    private val scriptOrEntry: String,
    private val options: KNodeWorkerOptions
) : KNodeEventEmitter(), KNodeWorker {
    private val stateLock = KNodePlatformLock()
    private val parentLoop = KNodeEventLoop.current()
    private val workerLoop = KNodeEventLoop()
    private val channel = MessageChannel(loop1 = parentLoop, loop2 = workerLoop)
    private val parentPortEnd = channel.port1 as MessagePort
    private val workerPortEnd = channel.port2 as MessagePort

    private val stdoutStream = object : Readable(KNodeStreamOptions(autoDestroy = true)) {}
    private val stderrStream = object : Readable(KNodeStreamOptions(autoDestroy = true)) {}
    private val workerStdoutSink = createWorkerOutputSink(stdoutStream)
    private val workerStderrSink = createWorkerOutputSink(stderrStream)

    private var threadHandle: WorkerThreadHandle? = null
    private var reffed = true
    private var refHeld = false
    private var terminated = false
    private var exited = false
    private var exitCode = 0
    private var disposedFlag = false
    private val terminateWaiters = mutableListOf<KNodePromiseResolvers<Int>>()

    override val stdin: KNodeWritable? = null
    override val stdout: KNodeReadable = stdoutStream
    override val stderr: KNodeReadable = stderrStream

    override val isDisposed: Boolean
        get() = stateLock.withLock { disposedFlag }

    init {
        parentPortEnd.onMessage { msg ->
            emit("message", msg)
        }
        parentPortEnd.unref()
        stateLock.withLock {
            if (reffed) {
                refHeld = true
                parentLoop.addRef()
            }
        }
    }

    internal fun start(): Worker {
        val threadName = options.name ?: "knode-worker-$threadId"
        val handle = WorkerThreadRuntime.startWorkerThread(threadName) {
            runWorkerOnThread()
        }
        stateLock.withLock { threadHandle = handle }
        return this
    }

    override fun postMessage(value: Any?) {
        parentPortEnd.postMessage(value)
    }

    override fun terminate(): KNodePromise<Int> {
        val resolvers = KNodePromise.withResolvers<Int>(parentLoop)
        val (alreadyDone, doneCode) = stateLock.withLock {
            if (exited) {
                true to exitCode
            } else {
                terminated = true
                terminateWaiters.add(resolvers)
                false to 0
            }
        }
        if (alreadyDone) {
            resolvers.resolve(doneCode)
            return resolvers.promise
        }
        workerLoop.enqueuePendingCallback {
            workerPortEnd.close()
            workerLoop.stop(1)
        }
        return resolvers.promise
    }

    override fun ref(): KNodeWorker {
        val addLoop = stateLock.withLock {
            reffed = true
            if (!exited && !refHeld) {
                refHeld = true
                parentLoop
            } else {
                null
            }
        }
        addLoop?.addRef()
        return this
    }

    override fun unref(): KNodeWorker {
        val relLoop = stateLock.withLock {
            reffed = false
            if (refHeld) {
                refHeld = false
                parentLoop
            } else {
                null
            }
        }
        relLoop?.removeRef()
        return this
    }

    override fun onMessage(listener: (Any?) -> Unit): KNodeDisposable =
        subscribe("message", KNodeEventListener { args ->
            listener(args.firstOrNull())
        })

    override fun onError(listener: (Throwable) -> Unit): KNodeDisposable =
        subscribe("error", KNodeEventListener { args ->
            val err = args.firstOrNull() as? Throwable ?: return@KNodeEventListener
            listener(err)
        })

    override fun onExit(listener: (Int) -> Unit): KNodeDisposable =
        subscribe("exit", KNodeEventListener { args ->
            val code = args.firstOrNull() as? Int ?: 0
            listener(code)
        })

    override fun onOnline(listener: () -> Unit): KNodeDisposable =
        subscribe("online", KNodeEventListener { listener() })

    override fun dispose() {
        val already = stateLock.withLock {
            if (disposedFlag) true else {
                disposedFlag = true
                false
            }
        }
        if (!already) {
            terminate()
        }
    }

    private fun runWorkerOnThread() {
        var finalCode = 0
        var workerError: Throwable? = null
        val ctx = WorkerContextState(
            threadId = threadId,
            workerData = options.workerData,
            parentPort = workerPortEnd,
            workerLoop = workerLoop,
            stdout = workerStdoutSink,
            stderr = workerStderrSink
        )
        WorkerThreadRuntime.setCurrentContext(ctx)
        try {
            parentLoop.enqueuePendingCallback { emit("online") }

            val handler = WorkerEntryRegistry.find(scriptOrEntry)
            if (handler == null) {
                workerError = KNodeException(
                    message = "Worker entrypoint '$scriptOrEntry' is not registered",
                    code = "ERR_MODULE_NOT_FOUND"
                )
                finalCode = 1
            } else {
                workerLoop.withCurrent {
                    val code = handler.run(options.workerData, workerPortEnd)
                    finalCode = code
                    if (workerLoop.isAlive) {
                        val loopCode = workerLoop.run()
                        if (stateLock.withLock { terminated }) {
                            finalCode = 1
                        } else if (loopCode != 0) {
                            finalCode = loopCode
                        }
                    }
                }
            }
        } catch (err: Throwable) {
            workerError = err
            finalCode = 1
        } finally {
            workerPortEnd.close()
            WorkerThreadRuntime.setCurrentContext(null)
            stateLock.withLock { threadHandle }?.close()

            val (waiters, relLoop) = stateLock.withLock {
                exited = true
                disposedFlag = true
                exitCode = finalCode
                val copy = terminateWaiters.toList()
                terminateWaiters.clear()
                val rel = if (refHeld) {
                    refHeld = false
                    parentLoop
                } else {
                    null
                }
                copy to rel
            }
            parentLoop.enqueuePendingCallback {
                parentPortEnd.close()
                if (!stdoutStream.isEnded && !stdoutStream.isDisposed) {
                    stdoutStream.push(null)
                }
                if (!stderrStream.isEnded && !stderrStream.isDisposed) {
                    stderrStream.push(null)
                }
                if (workerError != null) {
                    emit("error", workerError)
                }
                emit("exit", finalCode)
                for (w in waiters) {
                    w.resolve(finalCode)
                }
                relLoop?.removeRef()
            }
        }
    }

    private fun createWorkerOutputSink(target: Readable): Writable =
        object : Writable(KNodeStreamOptions(autoDestroy = true)) {
            override fun writeChunk(chunk: KNodeBuffer): KNodePromise<Unit> {
                val copy = KNodeBuffer.from(chunk.toByteArray())
                parentLoop.enqueuePendingCallback {
                    if (!target.isEnded && !target.isDisposed) {
                        target.push(copy)
                    }
                }
                return KNodePromise.resolve(Unit, workerLoop)
            }

            override fun finalWrite(): KNodePromise<Unit> {
                parentLoop.enqueuePendingCallback {
                    if (!target.isEnded && !target.isDisposed) {
                        target.push(null)
                    }
                }
                return KNodePromise.resolve(Unit, workerLoop)
            }
        }
}
