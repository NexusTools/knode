package com.nexustools.knode.modules.cluster

import com.nexustools.knode.api.KNodeClusterModule
import com.nexustools.knode.api.KNodeClusterWorker
import com.nexustools.knode.events.KNodeEventEmitter
import com.nexustools.knode.events.KNodeEventListener
import com.nexustools.knode.exception.KNodeException
import com.nexustools.knode.io.KNodeDisposable
import com.nexustools.knode.loop.KNodeEventLoop
import com.nexustools.knode.model.KNodeClusterSettings
import com.nexustools.knode.model.KNodeSpawnOptions
import com.nexustools.knode.modules.childprocess.KNodeChildProcessModuleImpl
import com.nexustools.knode.runtime.KNodePlatformLock
import com.nexustools.knode.runtime.KNodeProcess

/**
 * Built-in `node:cluster` module backed by [KNodeChildProcessModuleImpl] and OS IPC channels.
 */
actual object KNodeCluster : KNodeClusterModule {
    private val emitter = KNodeEventEmitter()
    private val lock = KNodePlatformLock()
    private var nextWorkerId = 1
    private var currentSettings = KNodeClusterSettings()
    private val workerMap = LinkedHashMap<Int, ClusterWorker>()
    private var currentWorkerSelf: ClusterWorker? = null

    internal actual fun isNativeBackend(): Boolean = true

    override val isPrimary: Boolean
        get() = !isWorker

    override val isWorker: Boolean
        get() = KNodeProcess.env["KNODE_CLUSTER_WORKER"] == "1" ||
            KNodeProcess.env.containsKey("NODE_UNIQUE_ID")

    override val worker: KNodeClusterWorker?
        get() {
            if (!isWorker) return null
            return lock.withLock {
                currentWorkerSelf ?: run {
                    val workerId = (
                        KNodeProcess.env["NODE_UNIQUE_ID"]
                            ?: KNodeProcess.env["KNODE_CLUSTER_WORKER_ID"]
                        )?.toIntOrNull() ?: 1
                    val channel = KNodeChildProcessModuleImpl.openProcessIpcChannel()
                    ClusterWorker(workerId, WorkerSelfChildProcess(channel)).also {
                        currentWorkerSelf = it
                    }
                }
            }
        }

    override val workers: Map<Int, KNodeClusterWorker>
        get() = lock.withLock { workerMap.toMap() }

    override val settings: KNodeClusterSettings
        get() = lock.withLock { currentSettings }

    override fun setupPrimary(settings: KNodeClusterSettings) {
        lock.withLock {
            currentSettings = settings
        }
        emitter.emit("setup", settings)
    }

    override fun fork(env: Map<String, String>): KNodeClusterWorker {
        if (!isPrimary) {
            throw KNodeException("cluster.fork() may only be called from the primary process", code = "ERR_CLUSTER_WORKER_FORK")
        }
        val activeSettings = lock.withLock { currentSettings }
        val command = activeSettings.exec ?: KNodeProcess.execPath.ifEmpty {
            throw KNodeException("cluster.fork() requires cluster.setupPrimary(exec=...) or non-empty process.execPath", code = "ERR_CLUSTER_NO_EXEC")
        }
        val workerId = lock.withLock { nextWorkerId++ }
        val fullEnv = LinkedHashMap<String, String>(KNodeProcess.env.size + env.size + 4)
        fullEnv.putAll(KNodeProcess.env)
        fullEnv.putAll(env)
        fullEnv["NODE_UNIQUE_ID"] = workerId.toString()
        fullEnv["KNODE_CLUSTER_WORKER"] = "1"
        fullEnv["KNODE_CLUSTER_WORKER_ID"] = workerId.toString()

        val cmdArgs = ArrayList<String>(activeSettings.execArgv.size + activeSettings.args.size)
        if (activeSettings.exec == null) {
            cmdArgs.addAll(activeSettings.execArgv)
        }
        cmdArgs.addAll(activeSettings.args)

        val child = KNodeChildProcessModuleImpl.spawnWithIpc(
            command = command,
            args = cmdArgs,
            options = KNodeSpawnOptions(
                cwd = activeSettings.cwd,
                env = fullEnv,
                windowsHide = true
            )
        )
        val created = ClusterWorker(workerId, child)
        lock.withLock {
            workerMap[workerId] = created
        }
        created.onExit { code, signal ->
            lock.withLock { workerMap.remove(workerId) }
            emitter.emit("exit", created, code, signal)
        }
        emitter.emit("fork", created)
        return created
    }

    override fun disconnect(callback: (() -> Unit)?) {
        val snapshot = lock.withLock { workerMap.values.toList() }
        if (snapshot.isEmpty()) {
            if (callback != null) {
                KNodeEventLoop.current().nextTick(callback)
            }
            return
        }
        var remaining = snapshot.size
        val countLock = KNodePlatformLock()
        for (w in snapshot) {
            w.onExit { _, _ ->
                val done = countLock.withLock {
                    remaining--
                    remaining == 0
                }
                if (done && callback != null) {
                    callback()
                }
            }
            w.disconnect()
        }
    }

    override fun onFork(listener: (KNodeClusterWorker) -> Unit): KNodeDisposable =
        subscribe("fork", KNodeEventListener { args ->
            val w = args.firstOrNull() as? KNodeClusterWorker ?: return@KNodeEventListener
            listener(w)
        })

    override fun onExit(listener: (KNodeClusterWorker, code: Int?, signal: String?) -> Unit): KNodeDisposable =
        subscribe("exit", KNodeEventListener { args ->
            val w = args.getOrNull(0) as? KNodeClusterWorker ?: return@KNodeEventListener
            listener(w, args.getOrNull(1) as? Int, args.getOrNull(2) as? String)
        })

    private fun subscribe(event: String, listener: KNodeEventListener): KNodeDisposable {
        emitter.addListener(event, listener)
        return object : KNodeDisposable {
            private var disposed = false
            override val isDisposed: Boolean get() = disposed
            override fun dispose() {
                if (!disposed) {
                    disposed = true
                    emitter.removeListener(event, listener)
                }
            }
        }
    }
}
