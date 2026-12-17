package com.nexustools.knode.modules.fs

import com.nexustools.knode.api.KNodeFsWatcher
import com.nexustools.knode.events.KNodeEventEmitter
import com.nexustools.knode.events.KNodeEventListener
import com.nexustools.knode.io.KNodeDisposable
import com.nexustools.knode.loop.KNodeEventLoop
import com.nexustools.knode.model.KNodeFsWatchEvent
import com.nexustools.knode.model.KNodeFsWatchOptions
import com.nexustools.knode.runtime.KNodePlatformLock

internal class FsWatcher(
    filename: String,
    private val options: KNodeFsWatchOptions,
    initialListener: ((KNodeFsWatchEvent) -> Unit)?
) : KNodeEventEmitter(), KNodeFsWatcher {
    private val lock = KNodePlatformLock()
    private val loop = KNodeEventLoop.current()
    private var closed = false
    private var reffed = options.persistent
    private var refHeld = false
    private var session: FsWatchSession? = null
    private var abortDisposable: KNodeDisposable? = null

    override val isDisposed: Boolean
        get() = lock.withLock { closed }

    init {
        if (initialListener != null) {
            onChange(initialListener)
        }
        if (options.signal?.aborted == true) {
            closed = true
        } else {
            if (reffed) {
                refHeld = true
                loop.addRef()
            }
            try {
                session = PlatformFs.startWatch(
                    filename = filename,
                    options = options,
                    onEvent = { ev ->
                        if (!lock.withLock { closed }) {
                            loop.enqueuePendingCallback {
                                if (!lock.withLock { closed }) {
                                    emit("change", ev)
                                }
                            }
                            loop.hook.wakeUp()
                        }
                    },
                    onError = { err ->
                        if (!lock.withLock { closed }) {
                            loop.enqueuePendingCallback {
                                if (!lock.withLock { closed }) {
                                    emit("error", err)
                                }
                            }
                            loop.hook.wakeUp()
                        }
                    }
                )
            } catch (t: Throwable) {
                val releaseRef = lock.withLock {
                    closed = true
                    val rel = refHeld
                    refHeld = false
                    rel
                }
                if (releaseRef) {
                    loop.removeRef()
                }
                throw t
            }
            val disp = options.signal?.addAbortListener { close() }
            val disposeAbortNow = lock.withLock {
                if (closed) {
                    true
                } else {
                    abortDisposable = disp
                    false
                }
            }
            if (disposeAbortNow) {
                disp?.dispose()
            }
            if (options.signal?.aborted == true) {
                close()
            }
        }
    }

    override fun onChange(listener: (KNodeFsWatchEvent) -> Unit): KNodeDisposable =
        subscribe("change", KNodeEventListener { args ->
            val ev = args.firstOrNull() as? KNodeFsWatchEvent ?: return@KNodeEventListener
            listener(ev)
        })

    override fun onError(listener: (Throwable) -> Unit): KNodeDisposable =
        subscribe("error", KNodeEventListener { args ->
            val err = args.firstOrNull() as? Throwable ?: return@KNodeEventListener
            listener(err)
        })

    override fun onClose(listener: () -> Unit): KNodeDisposable =
        subscribe("close", KNodeEventListener { listener() })

    override fun ref(): KNodeFsWatcher {
        lock.withLock {
            reffed = true
            if (!closed && !refHeld) {
                refHeld = true
                loop.addRef()
            }
        }
        return this
    }

    override fun unref(): KNodeFsWatcher {
        lock.withLock {
            reffed = false
            if (refHeld) {
                refHeld = false
                loop.removeRef()
            }
        }
        return this
    }

    override fun close() {
        val (activeSession, releaseRef, abortDisp) = lock.withLock {
            if (closed) {
                Triple(null, false, null)
            } else {
                closed = true
                val s = session
                session = null
                val rel = refHeld
                refHeld = false
                val disp = abortDisposable
                abortDisposable = null
                Triple(s, rel, disp)
            }
        }
        abortDisp?.dispose()
        if (activeSession != null) {
            activeSession.close()
        }
        if (releaseRef) {
            loop.removeRef()
        }
        if (activeSession != null || releaseRef) {
            loop.enqueuePendingCallback { emit("close") }
            loop.hook.wakeUp()
        }
    }

    override fun dispose() {
        close()
    }
}
