package com.nexustools.knode.modules.cluster

import com.nexustools.knode.api.KNodeChildProcess
import com.nexustools.knode.events.KNodeEventEmitter
import com.nexustools.knode.events.KNodeEventListener
import com.nexustools.knode.io.KNodeDisposable
import com.nexustools.knode.io.KNodeReadable
import com.nexustools.knode.io.KNodeWritable
import com.nexustools.knode.loop.KNodeEventLoop
import com.nexustools.knode.model.KNodeClusterSettings
import com.nexustools.knode.modules.os.KNodeOs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ClusterExtendedTest {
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

    @Test
    fun clusterWorkerIpcDisconnectKillAndDisposeWork() {
        val fakeProc = FakeChildProcess()
        val worker = ClusterWorker(7, fakeProc)
        assertEquals(7, worker.id)
        assertTrue(worker.isConnected())
        assertFalse(worker.isDead())
        assertFalse(worker.exitedAfterDisconnect)

        val msgs = mutableListOf<Any?>()
        var disconnected = false
        var exitCode: Int? = -1
        var seenErr: Throwable? = null
        worker.onMessage { msgs.add(it) }
        worker.onDisconnect { disconnected = true }
        worker.onExit { code, _ -> exitCode = code }
        worker.onError { seenErr = it }

        val loop = KNodeEventLoop.current()
        loop.withCurrent {
            assertTrue(worker.send("msg-1"))
            fakeProc.emit("error", IllegalStateException("ipc warn"))
            worker.disconnect()
            assertFalse(worker.send("after-disconnect"))
        }
        loop.run()

        assertEquals(listOf<Any?>("msg-1"), msgs)
        assertEquals("ipc warn", seenErr?.message)
        assertTrue(disconnected)
        assertTrue(worker.exitedAfterDisconnect)
        assertTrue(worker.isDead())
        assertFalse(worker.isConnected())
        assertEquals(0, exitCode)

        // Kill & dispose on fresh worker
        val fakeProc2 = FakeChildProcess()
        val worker2 = ClusterWorker(8, fakeProc2)
        var killedSig: String? = null
        worker2.onExit { _, sig -> killedSig = sig }
        worker2.kill("SIGKILL")
        assertEquals("SIGKILL", killedSig)
        assertEquals("SIGKILL", fakeProc2.lastSignal)
        assertTrue(worker2.isDead())
        worker2.dispose()
        assertTrue(worker2.isDisposed)
        worker2.dispose() // idempotent
    }

    @Test
    fun clusterModuleSetupPrimaryEmptyAndActiveDisconnectWork() {
        if (!KNodeCluster.isNativeBackend()) {
            return
        }
        assertNull(KNodeCluster.worker)
        val loop = KNodeEventLoop.current()

        // Empty disconnect invokes callback on nextTick
        var emptyDisconnectDone = false
        loop.withCurrent {
            KNodeCluster.disconnect { emptyDisconnectDone = true }
        }
        loop.run()
        assertTrue(emptyDisconnectDone)

        val isWin = KNodeOs.platform() == "win32" || KNodeOs.tmpdir().contains('\\') || KNodeOs.homedir().contains('\\')
        val settings = if (isWin) {
            KNodeClusterSettings(exec = "cmd.exe", args = listOf("/d", "/s", "/c", "ping -n 4 127.0.0.1 >nul"))
        } else {
            KNodeClusterSettings(exec = "/bin/sh", args = listOf("-c", "sleep 3"))
        }
        KNodeCluster.setupPrimary(settings)
        assertEquals(settings.exec, KNodeCluster.settings.exec)

        var disconnectAllDone = false
        var forkedWorkerId = -1
        loop.withCurrent {
            val w = KNodeCluster.fork()
            forkedWorkerId = w.id
            assertEquals(1, KNodeCluster.workers.size)
            loop.setTimeout(80L) {
                // Force-kill so sleep exits immediately after disconnect marks exitedAfterDisconnect
                KNodeCluster.disconnect { disconnectAllDone = true }
                w.kill("SIGKILL")
            }
        }
        loop.run()
        assertTrue(forkedWorkerId > 0)
        assertTrue(disconnectAllDone)
        assertTrue(KNodeCluster.workers.isEmpty())
    }
}
