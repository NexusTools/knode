@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package com.nexustools.knode.mobile.ios

import com.nexustools.knode.io.KNodeDisposable
import com.nexustools.knode.runtime.KNodePlatformLock
import platform.Network.nw_interface_type_cellular
import platform.Network.nw_interface_type_loopback
import platform.Network.nw_interface_type_wifi
import platform.Network.nw_interface_type_wired
import platform.Network.nw_path_get_status
import platform.Network.nw_path_monitor_cancel
import platform.Network.nw_path_monitor_create
import platform.Network.nw_path_monitor_set_queue
import platform.Network.nw_path_monitor_set_update_handler
import platform.Network.nw_path_monitor_start
import platform.Network.nw_path_monitor_t
import platform.Network.nw_path_status_satisfied
import platform.Network.nw_path_uses_interface_type
import platform.darwin.DISPATCH_TIME_NOW
import platform.darwin.NSEC_PER_MSEC
import platform.darwin.dispatch_queue_create
import platform.darwin.dispatch_semaphore_create
import platform.darwin.dispatch_semaphore_signal
import platform.darwin.dispatch_semaphore_wait
import platform.darwin.dispatch_time

/**
 * Apple `Network.framework` `NWPathMonitor` helper for observing iOS network reachability
 * and active transport interfaces (`Wi-Fi`, `Cellular`, `Wired`, `Loopback`).
 */
class KNodeIosNetworkPathMonitor : KNodeDisposable {
    private val lock = KNodePlatformLock()
    private val queue = dispatch_queue_create("com.nexustools.knode.ios.nwpath", null)
    private val initialSem = dispatch_semaphore_create(0)

    private var monitor: nw_path_monitor_t = null
    private var startedFlag: Boolean = false
    private var disposedFlag: Boolean = false
    private var initialReceived: Boolean = false
    private var latestStatus = KNodeIosNetworkStatus(
        isSatisfied = false,
        usesWifi = false,
        usesCellular = false,
        usesWiredEthernet = false,
        usesLoopback = false
    )
    private val listeners = mutableListOf<(KNodeIosNetworkStatus) -> Unit>()

    override val isDisposed: Boolean
        get() = lock.withLock { disposedFlag }

    fun start() {
        var alreadyStarted = false
        val created = lock.withLock {
            if (disposedFlag || startedFlag) {
                alreadyStarted = true
                null
            } else {
                startedFlag = true
                val m = nw_path_monitor_create()
                monitor = m
                m
            }
        }
        if (alreadyStarted) return
        if (created == null) {
            lock.withLock { initialReceived = true }
            initialSem?.let { dispatch_semaphore_signal(it) }
            return
        }
        nw_path_monitor_set_queue(created, queue)
        nw_path_monitor_set_update_handler(created) { path ->
            val snapshot = if (path == null) {
                KNodeIosNetworkStatus(
                    isSatisfied = false,
                    usesWifi = false,
                    usesCellular = false,
                    usesWiredEthernet = false,
                    usesLoopback = false
                )
            } else {
                KNodeIosNetworkStatus(
                    isSatisfied = nw_path_get_status(path) == nw_path_status_satisfied,
                    usesWifi = nw_path_uses_interface_type(path, nw_interface_type_wifi),
                    usesCellular = nw_path_uses_interface_type(path, nw_interface_type_cellular),
                    usesWiredEthernet = nw_path_uses_interface_type(path, nw_interface_type_wired),
                    usesLoopback = nw_path_uses_interface_type(path, nw_interface_type_loopback)
                )
            }
            val toNotify = lock.withLock {
                if (disposedFlag) return@withLock emptyList()
                latestStatus = snapshot
                initialReceived = true
                listeners.toList()
            }
            initialSem?.let { dispatch_semaphore_signal(it) }
            for (listener in toNotify) {
                listener(snapshot)
            }
        }
        nw_path_monitor_start(created)
    }

    fun currentStatus(waitTimeoutMs: Long = 100L): KNodeIosNetworkStatus {
        start()
        val ready = lock.withLock { initialReceived }
        if (!ready && waitTimeoutMs > 0L && initialSem != null) {
            dispatch_semaphore_wait(
                initialSem,
                dispatch_time(DISPATCH_TIME_NOW, waitTimeoutMs * NSEC_PER_MSEC.toLong())
            )
        }
        return lock.withLock { latestStatus }
    }

    fun isOnline(waitTimeoutMs: Long = 100L): Boolean =
        currentStatus(waitTimeoutMs).isSatisfied

    fun addListener(listener: (KNodeIosNetworkStatus) -> Unit): KNodeDisposable {
        start()
        return lock.withLock {
            listeners.add(listener)
            object : KNodeDisposable {
                override var isDisposed: Boolean = false
                override fun dispose() {
                    lock.withLock {
                        if (!isDisposed) {
                            isDisposed = true
                            listeners.remove(listener)
                        }
                    }
                }
            }
        }
    }

    override fun dispose() {
        var alreadyDisposed = false
        val toCancel = lock.withLock {
            if (disposedFlag) {
                alreadyDisposed = true
                null
            } else {
                disposedFlag = true
                listeners.clear()
                val m = monitor
                monitor = null
                m
            }
        }
        if (alreadyDisposed) return
        initialSem?.let { dispatch_semaphore_signal(it) }
        if (toCancel != null) {
            nw_path_monitor_cancel(toCancel)
        }
    }
}
