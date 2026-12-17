@file:OptIn(ExperimentalWasmJsInterop::class)

package com.nexustools.knode.nodejs

import com.nexustools.knode.api.KNodeDgramModule
import com.nexustools.knode.api.KNodeDgramSocket
import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.exception.KNodeException
import com.nexustools.knode.io.KNodeDisposable
import com.nexustools.knode.model.KNodeDgramOptions
import com.nexustools.knode.model.KNodeDgramRemoteInfo
import com.nexustools.knode.model.KNodeDgramSocketType
import com.nexustools.knode.model.KNodeSocketAddress
import com.nexustools.knode.promise.KNodePromise
import kotlin.js.ExperimentalWasmJsInterop

/**
 * 1:1 lazy wrapper over Node.js `node:dgram`.
 */
class NodeJsDgramModule : KNodeDgramModule {
    private var cached: NodeDgramExternal? = null

    private inline fun raw(): NodeDgramExternal =
        cached ?: loadNodeBuiltin<NodeDgramExternal>("node:dgram").also { cached = it }

    override fun createSocket(type: KNodeDgramSocketType, options: KNodeDgramOptions): KNodeDgramSocket {
        val opts = newJsObjectAs<NodeDgramOptionsExternal>()
        opts.type = type.value
        opts.reuseAddr = options.reuseAddr
        opts.ipv6Only = options.ipv6Only
        options.recvBufferSize?.let { opts.recvBufferSize = it }
        options.sendBufferSize?.let { opts.sendBufferSize = it }
        val (jsSig, sigDisp) = NodeJsHelpers.attachAbortSignal(options.signal) {}
        if (jsSig != null) opts.signal = jsSig
        return NativeDgramSocket(mapNodeError { raw().createSocket(opts) }, sigDisp)
    }

    private class NativeDgramSocket(
        private val raw: NodeDgramSocketExternal,
        private val sigDisp: KNodeDisposable?
    ) : KNodeDgramSocket {
        private var disposedFlag = false
        private var socketBound = false
        private val pendingOptions = mutableListOf<() -> Unit>()
        private var listeningFlushDisp: KNodeDisposable? = null

        override val isDisposed: Boolean
            get() = disposedFlag

        private fun flushPendingOptions() {
            socketBound = true
            listeningFlushDisp?.dispose()
            listeningFlushDisp = null
            if (pendingOptions.isEmpty()) return
            val queued = pendingOptions.toList()
            pendingOptions.clear()
            for (op in queued) {
                mapNodeError(op)
            }
        }

        private fun applyOrDeferOption(op: () -> Unit) {
            try {
                mapNodeError(op)
            } catch (e: KNodeException) {
                if (!disposedFlag && !socketBound && e.code == "EBADF") {
                    pendingOptions.add(op)
                    if (listeningFlushDisp == null) {
                        var disp: KNodeDisposable? = null
                        val listener = jsFn0 {
                            disp?.dispose()
                            flushPendingOptions()
                        }
                        disp = NodeJsHelpers.emitterListenerDisposable(raw, "listening", listener)
                        listeningFlushDisp = disp
                    }
                    return
                }
                throw e
            }
        }

        override fun bind(port: Int, address: String?): KNodePromise<KNodeSocketAddress> {
            val resolvers = KNodePromise.withResolvers<KNodeSocketAddress>(NodeJsHelpers.activeEventLoop())
            var settled = false
            var dErr: KNodeDisposable? = null
            dErr = onError { err ->
                if (!settled) {
                    settled = true
                    dErr?.dispose()
                    resolvers.reject(err)
                }
            }
            val cb = jsFn0 {
                flushPendingOptions()
                if (!settled) {
                    settled = true
                    dErr?.dispose()
                    resolvers.resolve(address())
                }
            }
            mapNodeError {
                if (address != null) {
                    raw.bind(port, address, cb)
                } else {
                    raw.bind(port, cb)
                }
            }
            return resolvers.promise
        }

        override fun send(
            message: KNodeBuffer,
            offset: Int,
            length: Int,
            port: Int,
            address: String
        ): KNodePromise<Int> {
            val slice = message.subarray(offset, offset + length)
            val u8 = kBufferToJsView(slice)
            return jsCallbackPromise(
                invoke = { cb -> raw.send(u8, 0, slice.length, port, address, cb) },
                mapper = { jsAsInt(it) ?: slice.length }
            )
        }

        override fun close(): KNodePromise<Unit> {
            disposedFlag = true
            listeningFlushDisp?.dispose()
            listeningFlushDisp = null
            pendingOptions.clear()
            sigDisp?.dispose()
            val resolvers = KNodePromise.withResolvers<Unit>(NodeJsHelpers.activeEventLoop())
            raw.close(jsFn0 { resolvers.resolve(Unit) })
            return resolvers.promise
        }

        override fun address(): KNodeSocketAddress =
            NodeJsHelpers.mapSocketAddress(raw.address())
                ?: KNodeSocketAddress("", "IPv4", 0)

        override fun setBroadcast(flag: Boolean) {
            applyOrDeferOption { raw.setBroadcast(flag) }
        }

        override fun setTTL(ttl: Int) {
            applyOrDeferOption { raw.setTTL(ttl) }
        }

        override fun setMulticastTTL(ttl: Int) {
            applyOrDeferOption { raw.setMulticastTTL(ttl) }
        }

        override fun setMulticastLoopback(flag: Boolean) {
            applyOrDeferOption { raw.setMulticastLoopback(flag) }
        }

        override fun addMembership(multicastAddress: String, multicastInterface: String?) {
            applyOrDeferOption {
                if (multicastInterface != null) {
                    raw.addMembership(multicastAddress, multicastInterface)
                } else {
                    raw.addMembership(multicastAddress)
                }
            }
        }

        override fun dropMembership(multicastAddress: String, multicastInterface: String?) {
            mapNodeError {
                if (multicastInterface != null) {
                    raw.dropMembership(multicastAddress, multicastInterface)
                } else {
                    raw.dropMembership(multicastAddress)
                }
            }
        }

        override fun ref(): KNodeDgramSocket {
            raw.ref()
            return this
        }

        override fun unref(): KNodeDgramSocket {
            raw.unref()
            return this
        }

        override fun onMessage(listener: (msg: KNodeBuffer, rinfo: KNodeDgramRemoteInfo) -> Unit): KNodeDisposable =
            NodeJsHelpers.emitterListenerDisposable(
                raw,
                "message",
                jsFn2 { msg, rinfo ->
                    val info = castJsAny<NodeDgramRemoteInfoExternal>(rinfo!!)
                    listener(
                        NodeJsHelpers.toKNodeBufferAny(msg),
                        KNodeDgramRemoteInfo(
                            address = info.address ?: "",
                            family = info.family ?: "IPv4",
                            port = jsAsInt(info.port) ?: 0,
                            size = jsAsInt(info.size) ?: 0
                        )
                    )
                }
            )

        override fun onListening(listener: () -> Unit): KNodeDisposable =
            NodeJsHelpers.emitterListenerDisposable(raw, "listening", jsFn0(listener))

        override fun onError(listener: (Throwable) -> Unit): KNodeDisposable =
            NodeJsHelpers.emitterListenerDisposable(
                raw,
                "error",
                jsFn1 { err -> listener(mapJsFailure(err)) }
            )

        override fun onClose(listener: () -> Unit): KNodeDisposable =
            NodeJsHelpers.emitterListenerDisposable(raw, "close", jsFn0(listener))

        override fun dispose() {
            if (!disposedFlag) {
                disposedFlag = true
                sigDisp?.dispose()
                raw.close()
            }
        }
    }
}
