package com.nexustools.knode.modules.cluster

import com.nexustools.knode.api.KNodeChildProcess
import com.nexustools.knode.events.KNodeEventEmitter
import com.nexustools.knode.events.KNodeEventListener
import com.nexustools.knode.exception.KNodeException
import com.nexustools.knode.exception.KNodeUnsupportedCapabilityException
import com.nexustools.knode.io.KNodeDisposable
import com.nexustools.knode.io.KNodeReadable
import com.nexustools.knode.io.KNodeWritable
import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.jestSuite
import com.nexustools.knode.loop.KNodeEventLoop
import com.nexustools.knode.model.KNodeClusterSettings
import com.nexustools.knode.modules.os.KNodeOs

private class FakeChildProcess : KNodeEventEmitter(), KNodeChildProcess {
    override val pid: Int = 4242
    override val stdin: KNodeWritable? = null
    override val stdout: KNodeReadable? = null
    override val stderr: KNodeReadable? = null
    override var killed: Boolean = false
    override var exitCode: Int? = null
    override var signalCode: String? = null
    override var connected: Boolean = true
    override var isDisposed: Boolean = false

    var lastSignal: String? = null

    override fun kill(signal: String): Boolean {
        killed = true
        lastSignal = signal
        signalCode = signal
        emit("exit", null, signal)
        return true
    }

    override fun send(message: Any?): Boolean {
        if (!connected) return false
        KNodeEventLoop.current().nextTick { emit("message", message) }
        return true
    }

    override fun disconnect() {
        if (connected) {
            connected = false
            emit("disconnect")
            exitCode = 0
            emit("exit", 0, null)
        }
    }

    override fun ref(): KNodeChildProcess = this
    override fun unref(): KNodeChildProcess = this
    override fun onSpawn(listener: () -> Unit): KNodeDisposable = subscribe("spawn", KNodeEventListener { listener() })
    override fun onExit(listener: (Int?, String?) -> Unit): KNodeDisposable =
        subscribe("exit", KNodeEventListener { args -> listener(args.getOrNull(0) as? Int, args.getOrNull(1) as? String) })
    override fun onClose(listener: (Int?, String?) -> Unit): KNodeDisposable =
        subscribe("close", KNodeEventListener { args -> listener(args.getOrNull(0) as? Int, args.getOrNull(1) as? String) })
    override fun onError(listener: (Throwable) -> Unit): KNodeDisposable =
        subscribe("error", KNodeEventListener { args -> (args.firstOrNull() as? Throwable)?.let(listener) })
    override fun onMessage(listener: (Any?) -> Unit): KNodeDisposable =
        subscribe("message", KNodeEventListener { args -> listener(args.firstOrNull()) })
    override fun onDisconnect(listener: () -> Unit): KNodeDisposable =
        subscribe("disconnect", KNodeEventListener { listener() })

    override fun dispose() {
        isDisposed = true
        connected = false
    }
}

@JestSuite("ClusterExtended")
val clusterExtendedSuite = jestSuite("ClusterExtended") {
    describe("ClusterExtended") {
        it("clusterWorkerIpcDisconnectKillAndDisposeWork") {
            val fakeProc = FakeChildProcess()
            val worker = ClusterWorker(7, fakeProc)
            expect(worker.id).toBe(7)
            expect(worker.isConnected()).toBe(true)
            expect(worker.isDead()).toBe(false)
            expect(worker.exitedAfterDisconnect).toBe(false)

            val msgs = mutableListOf<Any?>()
            var disconnected = false
            var exitCode: Int? = -1
            var seenErr: Throwable? = null
            worker.onMessage { msgs.add(it) }
            worker.onDisconnect { disconnected = true }
            worker.onExit { code, _ -> exitCode = code }
            worker.onError { seenErr = it }

            val loop = KNodeEventLoop()
            val prevLoop = KNodeEventLoop.setCurrent(loop)
            try {
                loop.withCurrent {
                    expect(worker.send("msg-1")).toBe(true)
                    fakeProc.emit("error", IllegalStateException("ipc warn"))
                    worker.disconnect()
                    var closedErr: KNodeException? = null
                    try {
                        worker.send("after-disconnect")
                    } catch (err: KNodeException) {
                        closedErr = err
                    }
                    expect(closedErr?.code).toBe("ERR_IPC_CHANNEL_CLOSED")
                }
                loop.run()
            } finally {
                KNodeEventLoop.setCurrent(prevLoop)
            }

            expect(msgs).toEqual(listOf<Any?>("msg-1"))
            expect(seenErr?.message).toBe("ipc warn")
            expect(disconnected).toBe(true)
            expect(worker.exitedAfterDisconnect).toBe(true)
            expect(worker.isDead()).toBe(true)
            expect(worker.isConnected()).toBe(false)
            expect(exitCode).toBe(0)

            // Kill & dispose on fresh worker
            val fakeProc2 = FakeChildProcess()
            val worker2 = ClusterWorker(8, fakeProc2)
            var killedSig: String? = null
            worker2.onExit { _, sig -> killedSig = sig }
            worker2.kill("SIGKILL")
            expect(killedSig).toBe("SIGKILL")
            expect(fakeProc2.lastSignal).toBe("SIGKILL")
            expect(worker2.isDead()).toBe(true)
            worker2.dispose()
            expect(worker2.isDisposed).toBe(true)
            worker2.dispose() // idempotent
        }

        it("clusterModuleSetupPrimaryEmptyAndActiveDisconnectWork") {
            if (!KNodeCluster.isNativeBackend()) {
                return@it
            }
            expect(KNodeCluster.worker).toBeNull()
            val loop = KNodeEventLoop()
            val prevLoop = KNodeEventLoop.setCurrent(loop)
            try {
                // Empty disconnect invokes callback on nextTick
                var emptyDisconnectDone = false
                loop.withCurrent {
                    KNodeCluster.disconnect { emptyDisconnectDone = true }
                }
                loop.run()
                expect(emptyDisconnectDone).toBe(true)

                val isWin = KNodeOs.platform() == "win32" || KNodeOs.tmpdir().contains('\\') || KNodeOs.homedir().contains('\\')
                val settings = if (isWin) {
                    KNodeClusterSettings(exec = "cmd.exe", args = listOf("/d", "/s", "/c", "ping -n 4 127.0.0.1 >nul"))
                } else {
                    KNodeClusterSettings(exec = "/bin/sh", args = listOf("-c", "sleep 3"))
                }
                KNodeCluster.setupPrimary(settings)
                expect(KNodeCluster.settings.exec).toBe(settings.exec)

                var disconnectAllDone = false
                var forkedWorkerId = -1
                loop.withCurrent {
                    val w = try {
                        KNodeCluster.fork()
                    } catch (_: KNodeUnsupportedCapabilityException) {
                        return@withCurrent
                    }
                    forkedWorkerId = w.id
                    expect(KNodeCluster.workers.size).toBe(1)
                    loop.setTimeout(80L) {
                        // Force-kill so sleep exits immediately after disconnect marks exitedAfterDisconnect
                        KNodeCluster.disconnect { disconnectAllDone = true }
                        w.kill("SIGKILL")
                    }
                }
                loop.run()
                if (forkedWorkerId > 0) {
                    expect(disconnectAllDone).toBe(true)
                    expect(KNodeCluster.workers.isEmpty()).toBe(true)
                }
            } finally {
                KNodeEventLoop.setCurrent(prevLoop)
            }
        }
    }
}
