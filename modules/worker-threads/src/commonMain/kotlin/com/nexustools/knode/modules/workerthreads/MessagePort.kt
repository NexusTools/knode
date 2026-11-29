package com.nexustools.knode.modules.workerthreads

import com.nexustools.knode.api.KNodeMessagePort
import com.nexustools.knode.events.KNodeEventEmitter
import com.nexustools.knode.events.KNodeEventListener
import com.nexustools.knode.io.KNodeDisposable
import com.nexustools.knode.loop.KNodeEventLoop
import com.nexustools.knode.runtime.KNodePlatformLock

/**
 * Bidirectional messaging endpoint implementing [KNodeMessagePort] over cross-thread [KNodeEventLoop] dispatch.
 */
open class MessagePort internal constructor(
    private var targetLoop: KNodeEventLoop = KNodeEventLoop.current()
) : KNodeEventEmitter(), KNodeMessagePort {
    private val lock = KNodePlatformLock()
    private val queue = ArrayDeque<Any?>()
    private var peer: MessagePort? = null
    private var started = false
    private var closed = false
    private var reffed = true
    private var refHeld = false

    override val isDisposed: Boolean
        get() = lock.withLock { closed }

    internal fun bindPeer(other: MessagePort) {
        lock.withLock { peer = other }
    }

    internal fun rebindLoop(loop: KNodeEventLoop) {
        val (releaseOldRef, addNewRef) = lock.withLock {
            val prev = targetLoop
            targetLoop = loop
            if (refHeld && prev !== loop) {
                prev to loop
            } else {
                null to null
            }
        }
        releaseOldRef?.removeRef()
        addNewRef?.addRef()
    }

    override fun postMessage(value: Any?) {
        val target = lock.withLock {
            if (closed) null else peer
        } ?: return
        target.enqueueIncoming(value)
    }

    override fun start() {
        val (loopToDispatch, shouldHoldRef, shouldFlush) = lock.withLock {
            if (closed) {
                Triple(targetLoop, false, false)
            } else {
                started = true
                val hold = reffed && !refHeld
                if (hold) refHeld = true
                Triple(targetLoop, hold, queue.isNotEmpty())
            }
        }
        if (shouldHoldRef) {
            loopToDispatch.addRef()
        }
        if (shouldFlush) {
            scheduleDrain(loopToDispatch)
        }
    }

    override fun close() {
        val (other, loopRef, shouldEmitClose) = lock.withLock {
            if (closed) {
                Triple(null, null, false)
            } else {
                closed = true
                queue.clear()
                val p = peer
                peer = null
                val rel = if (refHeld) {
                    refHeld = false
                    targetLoop
                } else {
                    null
                }
                Triple(p, rel, true)
            }
        }
        loopRef?.removeRef()
        if (shouldEmitClose) {
            targetLoop.enqueuePendingCallback { emit("close") }
        }
        other?.onPeerClosed()
    }

    override fun ref(): KNodeMessagePort {
        val addLoop = lock.withLock {
            reffed = true
            if (!closed && started && !refHeld) {
                refHeld = true
                targetLoop
            } else {
                null
            }
        }
        addLoop?.addRef()
        return this
    }

    override fun unref(): KNodeMessagePort {
        val relLoop = lock.withLock {
            reffed = false
            if (refHeld) {
                refHeld = false
                targetLoop
            } else {
                null
            }
        }
        relLoop?.removeRef()
        return this
    }

    override fun onMessage(listener: (Any?) -> Unit): KNodeDisposable {
        val disp = subscribe("message", KNodeEventListener { args ->
            listener(args.firstOrNull())
        })
        start()
        return disp
    }

    override fun onClose(listener: () -> Unit): KNodeDisposable =
        subscribe("close", KNodeEventListener { listener() })

    override fun dispose() {
        close()
    }

    private fun enqueueIncoming(value: Any?) {
        val (dispatchLoop, shouldSchedule) = lock.withLock {
            if (closed) {
                targetLoop to false
            } else {
                queue.addLast(value)
                targetLoop to started
            }
        }
        if (shouldSchedule) {
            scheduleDrain(dispatchLoop)
        }
    }

    private fun scheduleDrain(loop: KNodeEventLoop) {
        loop.enqueuePendingCallback {
            while (true) {
                val (canDeliver, msg) = lock.withLock {
                    if (closed || !started || queue.isEmpty()) {
                        false to null
                    } else {
                        true to queue.removeFirst()
                    }
                }
                if (!canDeliver) break
                emit("message", msg)
            }
        }
    }

    private fun onPeerClosed() {
        val (loopRef, shouldClose) = lock.withLock {
            peer = null
            if (closed) {
                null to false
            } else {
                val rel = if (refHeld) {
                    refHeld = false
                    targetLoop
                } else {
                    null
                }
                rel to false
            }
        }
        loopRef?.removeRef()
        if (shouldClose) {
            close()
        }
    }
}
