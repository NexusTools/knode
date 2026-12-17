package com.nexustools.knode.modules.cluster

import com.nexustools.knode.events.KNodeEventEmitter
import com.nexustools.knode.events.KNodeEventListener
import com.nexustools.knode.exception.KNodeException
import com.nexustools.knode.io.KNodeDisposable
import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.jestSuite
import com.nexustools.knode.modules.childprocess.KNodeIpcChannel
import com.nexustools.knode.runtime.KNodeModuleId

private class FakeWorkerIpcChannel : KNodeEventEmitter(), KNodeIpcChannel {
    var connectedState = true
    var disposedState = false
    val sent = mutableListOf<Any?>()
    var disconnectCalls = 0
    var disposeCalls = 0

    override val connected: Boolean get() = connectedState
    override val isDisposed: Boolean get() = disposedState

    override fun send(message: Any?): Boolean {
        sent.add(message)
        return connectedState
    }

    override fun disconnect() {
        disconnectCalls++
        connectedState = false
        emit("disconnect")
    }

    override fun onMessage(listener: (Any?) -> Unit): KNodeDisposable =
        subscribe("message", KNodeEventListener { args -> listener(args.firstOrNull()) })

    override fun onDisconnect(listener: () -> Unit): KNodeDisposable =
        subscribe("disconnect", KNodeEventListener { listener() })

    override fun onError(listener: (Throwable) -> Unit): KNodeDisposable =
        subscribe("error", KNodeEventListener { args ->
            val err = args.firstOrNull() as? Throwable ?: return@KNodeEventListener
            listener(err)
        })

    override fun dispose() {
        disposedState = true
        disposeCalls++
    }
}

@JestSuite("ClusterSelfChildEdge")
val clusterSelfChildEdgeSuite = jestSuite("ClusterSelfChildEdge") {
    describe("WorkerSelfChildProcess and KNodeClusterModuleProvider") {
        it("exposes IPC forwarding, lifecycle listeners, and closed-channel guards") {
            expect(KNodeClusterModuleProvider.moduleId).toBe(KNodeModuleId.CLUSTER)
            expect(KNodeClusterModuleProvider.create()).toBe(KNodeCluster)

            val noIpc = WorkerSelfChildProcess(null)
            expect(noIpc.stdin).toBeNull()
            expect(noIpc.stdout).toBeNull()
            expect(noIpc.stderr).toBeNull()
            expect(noIpc.killed).toBe(false)
            expect(noIpc.exitCode).toBeNull()
            expect(noIpc.signalCode).toBeNull()
            expect(noIpc.connected).toBe(false)
            expect(noIpc.ref()).toBe(noIpc)
            expect(noIpc.unref()).toBe(noIpc)
            expect(noIpc.pid).toBeGreaterThanOrEqual(0)
            expect { noIpc.send("x") }.toThrow(KNodeException::class)
            noIpc.disconnect()
            noIpc.dispose()

            val fakeIpc = FakeWorkerIpcChannel()
            val proc = WorkerSelfChildProcess(fakeIpc)
            expect(proc.connected).toBe(true)
            expect(proc.isDisposed).toBe(false)

            var spawned = 0
            var exited: Pair<Int?, String?>? = null
            var closed: Pair<Int?, String?>? = null
            var errSeen: Throwable? = null
            var msgSeen: Any? = null
            var disconnected = 0

            val d1 = proc.onSpawn { spawned++ }
            val d2 = proc.onExit { c, s -> exited = c to s }
            val d3 = proc.onClose { c, s -> closed = c to s }
            val d4 = proc.onError { errSeen = it }
            val d5 = proc.onMessage { msgSeen = it }
            val d6 = proc.onDisconnect { disconnected++ }

            expect(proc.send("hello-parent")).toBe(true)
            expect(fakeIpc.sent).toEqual(listOf("hello-parent"))

            fakeIpc.emit("message", "from-primary")
            fakeIpc.emit("error", IllegalStateException("ipc-err"))
            proc.emit("spawn")
            proc.emit("exit", 0, null)
            proc.emit("close", 0, "SIGTERM")
            proc.disconnect()

            expect(msgSeen).toBe("from-primary")
            expect(errSeen?.message).toBe("ipc-err")
            expect(spawned).toBe(1)
            expect(exited).toEqual(0 to null)
            expect(closed).toEqual(0 to "SIGTERM")
            expect(disconnected).toBe(1)
            expect(fakeIpc.disconnectCalls).toBe(1)

            proc.dispose()
            proc.dispose()
            expect(proc.isDisposed).toBe(true)
            expect(proc.connected).toBe(false)
            expect(fakeIpc.disposeCalls).toBe(1)
            expect { proc.send("after-dispose") }.toThrow(KNodeException::class)

            listOf(d1, d2, d3, d4, d5, d6).forEach { it.dispose() }
        }
    }
}
