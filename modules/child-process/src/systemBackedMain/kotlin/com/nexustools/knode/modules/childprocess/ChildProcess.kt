package com.nexustools.knode.modules.childprocess

import com.nexustools.knode.api.KNodeChildProcess
import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.events.KNodeEventEmitter
import com.nexustools.knode.events.KNodeEventListener
import com.nexustools.knode.exception.KNodeException
import com.nexustools.knode.exception.KNodeSystemException
import com.nexustools.knode.exception.KNodeUnsupportedCapabilityException
import com.nexustools.knode.io.KNodeDisposable
import com.nexustools.knode.io.KNodeReadable
import com.nexustools.knode.io.KNodeWritable
import com.nexustools.knode.loop.KNodeEventLoop
import com.nexustools.knode.loop.KNodeTimerHandle
import com.nexustools.knode.model.KNodeSpawnOptions
import com.nexustools.knode.model.KNodeStreamOptions
import com.nexustools.knode.modules.stream.Readable
import com.nexustools.knode.modules.stream.Writable
import com.nexustools.knode.promise.KNodePromise
import com.nexustools.knode.runtime.KNodePlatformLock
import com.nexustools.knode.runtime.knodeBlockingIoDispatcher
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/**
 * Node.js-compatible [KNodeChildProcess] backed by native OS process pipes and event loop signaling.
 */
open class ChildProcess internal constructor(
    private val command: String,
    private val args: List<String>,
    private val options: KNodeSpawnOptions,
    private val ipcEnabled: Boolean = false
) : KNodeEventEmitter(), KNodeChildProcess {
    private val stateLock = KNodePlatformLock()
    private val ioScope = CoroutineScope(SupervisorJob() + knodeBlockingIoDispatcher)
    private val loop = KNodeEventLoop.current()

    private var handle: ChildProcessBackendHandle? = null
    private var ipcEndpoint: ChildProcessIpcEndpoint? = null
    private var killedFlag = false
    private var exitCodeValue: Int? = null
    private var signalCodeValue: String? = null
    private var connectedFlag = false
    private var disposedFlag = false
    private var reffedFlag = true
    private var activeRefHeld = false
    private var timeoutTimer: KNodeTimerHandle? = null
    private var abortHandle: KNodeDisposable? = null

    private var stdoutEnded = false
    private var stderrEnded = false
    private var ipcEnded = !ipcEnabled
    private var processExited = false
    private var closeEmitted = false
    private var stdoutBackpressureGate: CompletableDeferred<Unit>? = null
    private var stdoutPushSettledGate: CompletableDeferred<Boolean>? = null

    private fun releaseStdoutBackpressureGate() {
        val (settled, gate) = stateLock.withLock {
            val s = stdoutPushSettledGate
            val g = stdoutBackpressureGate
            stdoutPushSettledGate = null
            stdoutBackpressureGate = null
            s to g
        }
        settled?.complete(false)
        gate?.complete(Unit)
    }

    private val stdinStream = object : Writable(KNodeStreamOptions(autoDestroy = false)) {
        override fun writeChunk(chunk: KNodeBuffer): KNodePromise<Unit> {
            val h = stateLock.withLock { handle }
                ?: return KNodePromise.reject(KNodeException("Child process stdin unavailable", code = "ERR_STREAM_DESTROYED"), loop)
            val raw = chunk.toByteArray()
            val res = KNodePromise.withResolvers<Unit>(loop)
            ioScope.launch {
                try {
                    h.writeStdin(raw)
                    loop.enqueuePendingCallback { res.resolve(Unit) }
                } catch (err: Throwable) {
                    loop.enqueuePendingCallback { res.reject(err) }
                }
                loop.hook.wakeUp()
            }
            return res.promise
        }

        override fun finalWrite(): KNodePromise<Unit> {
            val h = stateLock.withLock { handle }
            if (h != null) {
                ioScope.launch {
                    try {
                        h.closeStdin()
                    } catch (err: CancellationException) {
                        throw err
                    } catch (err: KNodeSystemException) {
                        if (!stateLock.withLock { processExited || killedFlag || disposedFlag }) {
                            loop.enqueuePendingCallback { emit("error", err) }
                            loop.hook.wakeUp()
                        }
                    }
                }
            }
            return KNodePromise.resolve(Unit, loop)
        }
    }

    private val stdoutStream = object : Readable(KNodeStreamOptions(autoDestroy = true)) {
        override fun constructRead(size: Int) {
            releaseStdoutBackpressureGate()
        }
    }
    private val stderrStream = object : Readable(KNodeStreamOptions(autoDestroy = true)) {}

    override val pid: Int?
        get() = stateLock.withLock { handle?.pid }

    override val stdin: KNodeWritable?
        get() = stdinStream

    override val stdout: KNodeReadable?
        get() = stdoutStream

    override val stderr: KNodeReadable?
        get() = stderrStream

    override val killed: Boolean
        get() = stateLock.withLock { killedFlag }

    override val exitCode: Int?
        get() = stateLock.withLock { exitCodeValue }

    override val signalCode: String?
        get() = stateLock.withLock { signalCodeValue }

    override val connected: Boolean
        get() = stateLock.withLock { connectedFlag }

    override val isDisposed: Boolean
        get() = stateLock.withLock { disposedFlag }

    internal fun start(): ChildProcess {
        options.signal?.let { sig ->
            if (sig.aborted) {
                val reason = sig.reason ?: KNodeException("Process aborted", code = "ABORT_ERR")
                loop.enqueuePendingCallback {
                    emit("error", reason)
                    emitCloseIfReady()
                }
                return this
            }
        }
        val launched = try {
            if (ipcEnabled) {
                PlatformChildProcess.spawnProcessWithIpc(command, args, options)
            } else {
                PlatformChildProcess.spawnProcess(command, args, options)
            }
        } catch (err: CancellationException) {
            throw err
        } catch (err: KNodeUnsupportedCapabilityException) {
            throw err
        } catch (err: Exception) {
            loop.enqueuePendingCallback {
                emit("error", err)
                emitCloseIfReady()
            }
            return this
        }
        val endpoint = if (ipcEnabled) {
            launched.ipcTransport?.let { transport ->
                ChildProcessIpcEndpoint(transport, loop, manageLoopRef = false) {
                    ipcEnded = true
                    maybeEmitClose()
                }.also { ep ->
                    ep.onMessage { msg -> emit("message", msg) }
                    ep.onDisconnect {
                        stateLock.withLock { connectedFlag = false }
                        emit("disconnect")
                    }
                    ep.onError { err -> emit("error", err) }
                    ep.start()
                }
            }
        } else {
            null
        }
        stateLock.withLock {
            handle = launched
            ipcEndpoint = endpoint
            connectedFlag = endpoint != null
            if (ipcEnabled && endpoint == null) {
                ipcEnded = true
            }
            if (!activeRefHeld && reffedFlag) {
                activeRefHeld = true
                loop.addRef()
            }
        }
        options.timeoutMs?.let { ms ->
            if (ms > 0L) {
                val t = loop.setTimeout(ms) {
                    kill(options.killSignal)
                }
                t.unref()
                stateLock.withLock { timeoutTimer = t }
            }
        }
        options.signal?.let { sig ->
            val disp = sig.addAbortListener {
                kill(options.killSignal)
            }
            stateLock.withLock { abortHandle = disp }
        }
        loop.enqueuePendingCallback {
            emit("spawn")
        }

        ioScope.launch {
            try {
                while (!stateLock.withLock { killedFlag || disposedFlag }) {
                    val chunk = try {
                        launched.readStdoutChunk(65536)
                    } catch (err: CancellationException) {
                        throw err
                    } catch (err: KNodeSystemException) {
                        if (!stateLock.withLock { killedFlag || disposedFlag }) {
                            loop.enqueuePendingCallback { emit("error", err) }
                        }
                        null
                    }
                    if (chunk == null) {
                        break
                    }
                    if (chunk.isNotEmpty()) {
                        val pushSettled = CompletableDeferred<Boolean>()
                        val gate = CompletableDeferred<Unit>()
                        stateLock.withLock {
                            stdoutPushSettledGate = pushSettled
                            stdoutBackpressureGate = gate
                        }
                        loop.enqueuePendingCallback {
                            val keepReading = stdoutStream.push(KNodeBuffer.wrap(chunk))
                            val shouldPause = !keepReading &&
                                !stdoutStream.isDisposed &&
                                !stdoutStream.isEnded &&
                                !stateLock.withLock { killedFlag || disposedFlag }
                            if (!shouldPause) {
                                stateLock.withLock {
                                    if (stdoutBackpressureGate === gate) {
                                        stdoutBackpressureGate = null
                                    }
                                    if (stdoutPushSettledGate === pushSettled) {
                                        stdoutPushSettledGate = null
                                    }
                                }
                                gate.complete(Unit)
                            }
                            stateLock.withLock {
                                if (stdoutPushSettledGate === pushSettled) {
                                    stdoutPushSettledGate = null
                                }
                            }
                            pushSettled.complete(shouldPause)
                        }
                        loop.hook.wakeUp()
                        val shouldPause = pushSettled.await()
                        if (shouldPause && !stateLock.withLock { killedFlag || disposedFlag }) {
                            gate.await()
                        } else {
                            stateLock.withLock {
                                if (stdoutBackpressureGate === gate) {
                                    stdoutBackpressureGate = null
                                }
                            }
                            gate.complete(Unit)
                        }
                    }
                }
            } finally {
                releaseStdoutBackpressureGate()
                loop.enqueuePendingCallback {
                    if (!stdoutEnded) {
                        stdoutStream.push(null)
                        stdoutEnded = true
                        maybeEmitClose()
                    }
                }
                loop.hook.wakeUp()
            }
        }

        ioScope.launch {
            while (true) {
                val chunk = try {
                    launched.readStderrChunk(65536)
                } catch (err: CancellationException) {
                    throw err
                } catch (err: KNodeSystemException) {
                    if (!stateLock.withLock { killedFlag || disposedFlag }) {
                        loop.enqueuePendingCallback { emit("error", err) }
                    }
                    null
                }
                if (chunk == null) {
                    loop.enqueuePendingCallback {
                        stderrStream.push(null)
                        stderrEnded = true
                        maybeEmitClose()
                    }
                    break
                }
                if (chunk.isNotEmpty()) {
                    loop.enqueuePendingCallback {
                        stderrStream.push(KNodeBuffer.wrap(chunk))
                    }
                }
            }
        }

        ioScope.launch {
            val (code, sig) = try {
                launched.waitForExit()
            } catch (err: Throwable) {
                loop.enqueuePendingCallback {
                    emit("error", err)
                }
                null to null
            }
            stateLock.withLock {
                exitCodeValue = code
                signalCodeValue = sig
            }
            loop.enqueuePendingCallback {
                processExited = true
                stateLock.withLock { connectedFlag = false }
                cancelGuards()
                emit("exit", code, sig)
                maybeEmitClose()
            }
        }
        return this
    }

    override fun kill(signal: String): Boolean {
        val h = stateLock.withLock { handle } ?: return false
        val killedNow = h.kill(signal)
        if (killedNow) {
            stateLock.withLock { killedFlag = true }
            releaseStdoutBackpressureGate()
        }
        return killedNow
    }

    override fun send(message: Any?): Boolean {
        val ep = stateLock.withLock {
            if (!ipcEnabled || !connectedFlag || disposedFlag) null else ipcEndpoint
        } ?: throw KNodeException("IPC channel is closed", code = "ERR_IPC_CHANNEL_CLOSED")
        return ep.send(message)
    }

    override fun disconnect() {
        val ep = stateLock.withLock {
            if (!connectedFlag) null else {
                connectedFlag = false
                ipcEndpoint
            }
        }
        ep?.disconnect()
    }

    override fun ref(): KNodeChildProcess {
        stateLock.withLock {
            reffedFlag = true
            val alive = !processExited && handle != null
            if (alive && !activeRefHeld) {
                activeRefHeld = true
                loop.addRef()
            }
        }
        return this
    }

    override fun unref(): KNodeChildProcess {
        stateLock.withLock {
            reffedFlag = false
            if (activeRefHeld) {
                activeRefHeld = false
                loop.removeRef()
            }
        }
        return this
    }

    override fun onSpawn(listener: () -> Unit): KNodeDisposable =
        subscribe("spawn", KNodeEventListener { listener() })

    override fun onExit(listener: (Int?, String?) -> Unit): KNodeDisposable =
        subscribe("exit", KNodeEventListener { args ->
            listener(args.getOrNull(0) as? Int, args.getOrNull(1) as? String)
        })

    override fun onClose(listener: (Int?, String?) -> Unit): KNodeDisposable =
        subscribe("close", KNodeEventListener { args ->
            listener(args.getOrNull(0) as? Int, args.getOrNull(1) as? String)
        })

    override fun onError(listener: (Throwable) -> Unit): KNodeDisposable =
        subscribe("error", KNodeEventListener { args ->
            val err = args.firstOrNull() as? Throwable ?: return@KNodeEventListener
            listener(err)
        })

    override fun onMessage(listener: (Any?) -> Unit): KNodeDisposable =
        subscribe("message", KNodeEventListener { args ->
            listener(args.firstOrNull())
        })

    override fun onDisconnect(listener: () -> Unit): KNodeDisposable =
        subscribe("disconnect", KNodeEventListener { listener() })

    override fun dispose() {
        val (alreadyDisposed, h, ep) = stateLock.withLock {
            if (disposedFlag) {
                Triple(true, null, null)
            } else {
                disposedFlag = true
                connectedFlag = false
                val cur = handle
                val curEp = ipcEndpoint
                handle = null
                ipcEndpoint = null
                Triple(false, cur, curEp)
            }
        }
        if (alreadyDisposed) return
        releaseStdoutBackpressureGate()
        cancelGuards()
        ep?.dispose()
        h?.close()
        releaseLoopRef()
        ioScope.cancel()
    }

    private fun maybeEmitClose() {
        if (processExited && stdoutEnded && stderrEnded && ipcEnded && !closeEmitted) {
            emitCloseIfReady()
        }
    }

    private fun emitCloseIfReady() {
        val (shouldEmit, code, sig) = stateLock.withLock {
            if (closeEmitted) {
                Triple(false, null, null)
            } else {
                closeEmitted = true
                Triple(true, exitCodeValue, signalCodeValue)
            }
        }
        releaseStdoutBackpressureGate()
        if (shouldEmit) {
            emit("close", code, sig)
        }
        releaseLoopRef()
        val (h, ep) = stateLock.withLock {
            val cur = handle
            val curEp = ipcEndpoint
            handle = null
            ipcEndpoint = null
            cur to curEp
        }
        ep?.dispose()
        h?.close()
    }

    private fun cancelGuards() {
        val (t, a) = stateLock.withLock {
            val timer = timeoutTimer
            timeoutTimer = null
            val ab = abortHandle
            abortHandle = null
            timer to ab
        }
        t?.cancel()
        a?.dispose()
    }

    private fun releaseLoopRef() {
        val rel = stateLock.withLock {
            if (activeRefHeld) {
                activeRefHeld = false
                true
            } else {
                false
            }
        }
        if (rel) loop.removeRef()
    }
}
