package com.nexustools.knode.modules.inspector

import com.nexustools.knode.api.KNodeInspectorSession
import com.nexustools.knode.exception.KNodeException
import com.nexustools.knode.exception.KNodeUnsupportedCapabilityException
import com.nexustools.knode.io.KNodeDisposable
import com.nexustools.knode.promise.KNodePromise
import com.nexustools.knode.runtime.KNodePlatformLock

/**
 * CDP inspector session implementing [KNodeInspectorSession] via a pluggable [KNodeInspectorBackend]
 * or registered local CDP method handlers.
 */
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
    private var disposedFlag: Boolean = false

    override val isDisposed: Boolean
        get() = lock.withLock { disposedFlag }

    fun registerMethodHandler(
        method: String,
        handler: (paramsJson: String?) -> KNodePromise<String?>
    ) {
        lock.withLock {
            localHandlers[method] = handler
        }
    }

    fun emitNotification(method: String, paramsJson: String? = null) {
        val snapshot = lock.withLock {
            if (!connected || disposedFlag) emptyList() else notificationListeners.toList()
        }
        for (listener in snapshot) {
            listener(method, paramsJson)
        }
    }

    override fun connect() {
        val delegate = backendSessionFactory()
        lock.withLock {
            if (disposedFlag) {
                throw KNodeException("Inspector session has been disposed", code = "ERR_INVALID_STATE")
            }
            if (connected) {
                throw KNodeException("The inspector session is already connected", code = "ERR_INSPECTOR_ALREADY_CONNECTED")
            }
            connected = true
            backendSession = delegate
        }
        if (delegate != null) {
            backendNotifDisp = delegate.onNotification { method, paramsJson ->
                val listeners = lock.withLock { notificationListeners.toList() }
                for (l in listeners) l(method, paramsJson)
            }
            delegate.connect()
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
            Triple(connected, backendSession, localHandlers[method])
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
        lock.withLock {
            notificationListeners.add(listener)
        }
        return object : KNodeDisposable {
            override var isDisposed: Boolean = false
            override fun dispose() {
                lock.withLock {
                    if (!isDisposed) {
                        isDisposed = true
                        notificationListeners.remove(listener)
                    }
                }
            }
        }
    }

    override fun dispose() {
        disconnect()
        lock.withLock {
            disposedFlag = true
            notificationListeners.clear()
            localHandlers.clear()
        }
    }
}
