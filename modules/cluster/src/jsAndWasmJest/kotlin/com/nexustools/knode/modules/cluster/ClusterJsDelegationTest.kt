package com.nexustools.knode.modules.cluster

import com.nexustools.knode.api.KNodeChildProcess
import com.nexustools.knode.api.KNodeClusterModule
import com.nexustools.knode.api.KNodeClusterWorker
import com.nexustools.knode.exception.KNodeUnsupportedCapabilityException
import com.nexustools.knode.io.KNodeDisposable
import com.nexustools.knode.io.KNodeReadable
import com.nexustools.knode.io.KNodeWritable
import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.jestSuite
import com.nexustools.knode.model.KNodeClusterSettings
import com.nexustools.knode.runtime.KNodeModuleId
import com.nexustools.knode.runtime.KNodeModuleRegistry

private class FakeClusterChildProcess : KNodeChildProcess {
    override val pid: Int? = 99
    override val stdin: KNodeWritable? = null
    override val stdout: KNodeReadable? = null
    override val stderr: KNodeReadable? = null
    override val killed: Boolean = false
    override val exitCode: Int? = null
    override val signalCode: String? = null
    override val connected: Boolean = true
    override val isDisposed: Boolean = false
    override fun kill(signal: String): Boolean = true
    override fun send(message: Any?): Boolean = true
    override fun disconnect() {}
    override fun ref(): KNodeChildProcess = this
    override fun unref(): KNodeChildProcess = this
    override fun onSpawn(listener: () -> Unit): KNodeDisposable = object : KNodeDisposable { override fun dispose() {} }
    override fun onExit(listener: (Int?, String?) -> Unit): KNodeDisposable = object : KNodeDisposable { override fun dispose() {} }
    override fun onClose(listener: (Int?, String?) -> Unit): KNodeDisposable = object : KNodeDisposable { override fun dispose() {} }
    override fun onError(listener: (Throwable) -> Unit): KNodeDisposable = object : KNodeDisposable { override fun dispose() {} }
    override fun onMessage(listener: (Any?) -> Unit): KNodeDisposable = object : KNodeDisposable { override fun dispose() {} }
    override fun onDisconnect(listener: () -> Unit): KNodeDisposable = object : KNodeDisposable { override fun dispose() {} }
    override fun dispose() {}
}

private class FakeClusterWorker(override val id: Int) : KNodeClusterWorker {
    override val process: KNodeChildProcess = FakeClusterChildProcess()
    override val exitedAfterDisconnect: Boolean = false
    override val isDisposed: Boolean = false
    override fun send(message: Any?): Boolean = true
    override fun kill(signal: String) {}
    override fun disconnect() {}
    override fun isConnected(): Boolean = true
    override fun isDead(): Boolean = false
    override fun onMessage(listener: (Any?) -> Unit): KNodeDisposable = object : KNodeDisposable { override fun dispose() {} }
    override fun onExit(listener: (Int?, String?) -> Unit): KNodeDisposable = object : KNodeDisposable { override fun dispose() {} }
    override fun onDisconnect(listener: () -> Unit): KNodeDisposable = object : KNodeDisposable { override fun dispose() {} }
    override fun onError(listener: (Throwable) -> Unit): KNodeDisposable = object : KNodeDisposable { override fun dispose() {} }
    override fun dispose() {}
}

private class FakeClusterModule : KNodeClusterModule {
    private val fakeWorker = FakeClusterWorker(7)
    var currentSettings = KNodeClusterSettings(exec = "node")
    var disconnectCalled = false
    var forkListenerAttached = false
    var exitListenerAttached = false

    override val isPrimary: Boolean = false
    override val isWorker: Boolean = true
    override val worker: KNodeClusterWorker? = fakeWorker
    override val workers: Map<Int, KNodeClusterWorker> = mapOf(7 to fakeWorker)
    override val settings: KNodeClusterSettings get() = currentSettings

    override fun setupPrimary(settings: KNodeClusterSettings) {
        currentSettings = settings
    }

    override fun fork(env: Map<String, String>): KNodeClusterWorker = fakeWorker

    override fun disconnect(callback: (() -> Unit)?) {
        disconnectCalled = true
        callback?.invoke()
    }

    override fun onFork(listener: (KNodeClusterWorker) -> Unit): KNodeDisposable {
        forkListenerAttached = true
        return object : KNodeDisposable { override fun dispose() {} }
    }

    override fun onExit(listener: (KNodeClusterWorker, Int?, String?) -> Unit): KNodeDisposable {
        exitListenerAttached = true
        return object : KNodeDisposable { override fun dispose() {} }
    }
}

@JestSuite("ClusterJsDelegation")
val clusterJsDelegationSuite = jestSuite("ClusterJsDelegation") {
    afterEach { KNodeModuleRegistry.clear() }

    describe("ClusterJsDelegation") {
        it("rejectsUnregisteredAndSelfAndDelegatesToRegisteredRuntime") {
            expect(KNodeCluster.isNativeBackend()).toBe(false)
            expect { KNodeCluster.isPrimary }.toThrow(KNodeUnsupportedCapabilityException::class)

            KNodeModuleRegistry.registerProvider(KNodeClusterModuleProvider)
            expect { KNodeCluster.isWorker }.toThrow(KNodeUnsupportedCapabilityException::class)

            val fake = FakeClusterModule()
            KNodeModuleRegistry.registerInstance(KNodeModuleId.CLUSTER, fake)
            expect(KNodeCluster.isPrimary).toBe(false)
            expect(KNodeCluster.isWorker).toBe(true)
            expect(KNodeCluster.worker?.id).toBe(7)
            expect(KNodeCluster.workers.keys).toEqual(setOf(7))
            KNodeCluster.setupPrimary(KNodeClusterSettings(exec = "custom"))
            expect(KNodeCluster.settings.exec).toBe("custom")
            expect(KNodeCluster.fork().id).toBe(7)
            var cbRan = false
            KNodeCluster.disconnect { cbRan = true }
            expect(cbRan).toBe(true)
            expect(fake.disconnectCalled).toBe(true)
            KNodeCluster.onFork {}
            KNodeCluster.onExit { _, _, _ -> }
            expect(fake.forkListenerAttached).toBe(true)
            expect(fake.exitListenerAttached).toBe(true)
        }
    }
}
