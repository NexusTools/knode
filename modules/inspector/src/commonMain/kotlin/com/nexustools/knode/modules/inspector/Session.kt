package com.nexustools.knode.modules.inspector

import com.nexustools.knode.api.KNodeInspectorSession
import com.nexustools.knode.exception.KNodeException
import com.nexustools.knode.exception.KNodeUnsupportedCapabilityException
import com.nexustools.knode.io.KNodeDisposable
import com.nexustools.knode.promise.KNodePromise
import com.nexustools.knode.runtime.KNodePlatformLock
import kotlin.concurrent.atomics.AtomicBoolean
import kotlin.concurrent.atomics.ExperimentalAtomicApi

/**
 * CDP inspector session implementing [KNodeInspectorSession] via a pluggable [KNodeInspectorBackend]
 * or registered local CDP method handlers.
 */
@OptIn(ExperimentalAtomicApi::class)
class Session(
    private val backendSessionFactory: () -> KNodeInspectorSession? = {
        KNodeInspector.currentBackend()?.createSession()
    }
) : KNodeInspectorSession {
    private val lock = KNodePlatformLock()
    private val notificationListeners = mutableListOf<(String, String?) -> Unit>()
    private val localHandlers = linkedMapOf<String, (String?) -> KNodePromise<String?>>()
    private var backendSession: KNodeInspectorSession? = null
    private var backendNotifDisp: KNodeDisposable? = null
    private var connected: Boolean = false
    private var connecting: Boolean = false
    private val disposedFlag = AtomicBoolean(false)

    override val isDisposed: Boolean
        get() = disposedFlag.load()

    fun registerMethodHandler(
        method: String,
        handler: (paramsJson: String?) -> KNodePromise<String?>
    ) {
        lock.withLock {
            if (!disposedFlag.load()) {
                localHandlers[method] = handler
            }
        }
    }

    fun emitNotification(method: String, paramsJson: String? = null) {
        val snapshot = lock.withLock {
            if (!connected || disposedFlag.load()) emptyList() else notificationListeners.toList()
        }
        for (listener in snapshot) {
            listener(method, paramsJson)
        }
    }

    override fun connect() {
        lock.withLock {
            if (disposedFlag.load()) {
                throw KNodeException("Inspector session has been disposed", code = "ERR_INVALID_STATE")
            }
            if (connected || connecting) {
                throw KNodeException("The inspector session is already connected", code = "ERR_INSPECTOR_ALREADY_CONNECTED")
            }
            connecting = true
        }
        val delegate = try {
            backendSessionFactory()
        } catch (t: Throwable) {
            lock.withLock { connecting = false }
            throw t
        }
        val notifDisp = if (delegate != null) {
            try {
                delegate.onNotification { method, paramsJson ->
                    val listeners = lock.withLock {
                        if (!connected || disposedFlag.load()) emptyList() else notificationListeners.toList()
                    }
                    for (l in listeners) l(method, paramsJson)
                }
            } catch (t: Throwable) {
                lock.withLock { connecting = false }
                delegate.dispose()
                throw t
            }
        } else {
            null
        }
        val abortedDueToDispose = lock.withLock {
            connecting = false
            if (disposedFlag.load()) {
                true
            } else {
                connected = true
                backendSession = delegate
                backendNotifDisp = notifDisp
                false
            }
        }
        if (abortedDueToDispose) {
            notifDisp?.dispose()
            delegate?.dispose()
            throw KNodeException("Inspector session has been disposed", code = "ERR_INVALID_STATE")
        }
        if (delegate != null) {
            try {
                delegate.connect()
            } catch (t: Throwable) {
                val (d, nd) = lock.withLock {
                    if (backendSession === delegate) {
                        connected = false
                        backendSession = null
                        backendNotifDisp = null
                        delegate to notifDisp
                    } else {
                        null to null
                    }
                }
                nd?.dispose()
                d?.dispose()
                throw t
            }
        }
    }

    override fun disconnect() {
        val pair = lock.withLock {
            if (!connected) {
                null
            } else {
                connected = false
                val d = backendSession
                val nd = backendNotifDisp
                backendSession = null
                backendNotifDisp = null
                d to nd
            }
        } ?: return
        val (delegate, disp) = pair
        disp?.dispose()
        delegate?.disconnect()
    }

    override fun post(method: String, paramsJson: String?): KNodePromise<String?> {
        val (isConnected, delegate, localHandler) = lock.withLock {
            Triple(connected && !disposedFlag.load(), backendSession, localHandlers[method])
        }
        if (!isConnected) {
            return KNodePromise.reject(
                KNodeException("Session is not connected", code = "ERR_INSPECTOR_NOT_CONNECTED")
            )
        }
        if (localHandler != null) {
            return try {
                localHandler(paramsJson)
            } catch (t: Throwable) {
                KNodePromise.reject(t)
            }
        }
        if (delegate != null) {
            return delegate.post(method, paramsJson)
        }
        return KNodePromise.reject(
            KNodeUnsupportedCapabilityException(
                capability = "inspector.Session.post($method)",
                message = "inspector.Session.post('$method') requires a registered KNodeInspectorBackend or local CDP handler"
            )
        )
    }

    override fun onNotification(listener: (method: String, paramsJson: String?) -> Unit): KNodeDisposable {
        val disposed = AtomicBoolean(false)
        lock.withLock {
            if (!disposedFlag.load()) {
                notificationListeners.add(listener)
            } else {
                disposed.store(true)
            }
        }
        return object : KNodeDisposable {
            override val isDisposed: Boolean
                get() = disposed.load()

            override fun dispose() {
                if (disposed.compareAndSet(expectedValue = false, newValue = true)) {
                    lock.withLock {
                        notificationListeners.remove(listener)
                    }
                }
            }
        }
    }

    override fun dispose() {
        if (!disposedFlag.compareAndSet(expectedValue = false, newValue = true)) return
        val pair = lock.withLock {
            connected = false
            val d = backendSession
            val nd = backendNotifDisp
            backendSession = null
            backendNotifDisp = null
            notificationListeners.clear()
            localHandlers.clear()
            d to nd
        }
        val (delegate, disp) = pair
        disp?.dispose()
        delegate?.disconnect()
        delegate?.dispose()
    }
}
