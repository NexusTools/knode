@file:OptIn(ExperimentalWasmJsInterop::class)

package com.nexustools.knode.nodejs

import com.nexustools.knode.api.KNodeDgramModule
import com.nexustools.knode.api.KNodeDgramSocket
import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.io.KNodeDisposable
import com.nexustools.knode.loop.KNodeEventLoop
import com.nexustools.knode.model.KNodeDgramOptions
import com.nexustools.knode.model.KNodeDgramRemoteInfo
import com.nexustools.knode.model.KNodeDgramSocketType
import com.nexustools.knode.model.KNodeSocketAddress
import com.nexustools.knode.promise.KNodePromise
import kotlin.js.ExperimentalWasmJsInterop
import kotlin.js.JsAny

/**
 * 1:1 lazy wrapper over Node.js `node:dgram`.
 */
class NodeJsDgramModule : KNodeDgramModule {
    private val rawModule: JsAny by lazy {
        NodeJsModuleBridge.requireBuiltin("node:dgram")
    }

    override fun createSocket(type: KNodeDgramSocketType, options: KNodeDgramOptions): KNodeDgramSocket {
        val opts = NodeJsModuleBridge.newObject()
        NodeJsModuleBridge.setProp(opts, "type", NodeJsModuleBridge.fromString(type.value))
        NodeJsModuleBridge.setProp(opts, "reuseAddr", NodeJsModuleBridge.fromBoolean(options.reuseAddr))
        NodeJsModuleBridge.setProp(opts, "ipv6Only", NodeJsModuleBridge.fromBoolean(options.ipv6Only))
        options.recvBufferSize?.let { NodeJsModuleBridge.setProp(opts, "recvBufferSize", NodeJsModuleBridge.fromInt(it)) }
        options.sendBufferSize?.let { NodeJsModuleBridge.setProp(opts, "sendBufferSize", NodeJsModuleBridge.fromInt(it)) }
        val (jsSig, sigDisp) = NodeJsHelpers.attachAbortSignal(options.signal) {}
        if (jsSig != null) NodeJsModuleBridge.setProp(opts, "signal", jsSig)
        val raw = NodeJsModuleBridge.call1(rawModule, "createSocket", opts)!!
        return NativeDgramSocket(raw, sigDisp)
    }

    private class NativeDgramSocket(
        private val raw: JsAny,
        private val sigDisp: KNodeDisposable?
    ) : KNodeDgramSocket {
        private var disposedFlag = false

        override val isDisposed: Boolean
            get() = disposedFlag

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
            val cb = NodeJsModuleBridge.fn0 {
                if (!settled) {
                    settled = true
                    dErr?.dispose()
                    resolvers.resolve(address())
                }
            }
            if (address != null) {
                NodeJsModuleBridge.call3(raw, "bind", NodeJsModuleBridge.fromInt(port), NodeJsModuleBridge.fromString(address), cb)
            } else {
                NodeJsModuleBridge.call2(raw, "bind", NodeJsModuleBridge.fromInt(port), cb)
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
            val u8 = NodeJsModuleBridge.toUint8Array(slice)
            return NodeJsModuleBridge.callbackPromise(
                invoke = { cb ->
                    val args = NodeJsModuleBridge.newArray()
                    NodeJsModuleBridge.arrayPush(args, u8)
                    NodeJsModuleBridge.arrayPush(args, NodeJsModuleBridge.fromInt(0))
                    NodeJsModuleBridge.arrayPush(args, NodeJsModuleBridge.fromInt(slice.length))
                    NodeJsModuleBridge.arrayPush(args, NodeJsModuleBridge.fromInt(port))
                    NodeJsModuleBridge.arrayPush(args, NodeJsModuleBridge.fromString(address))
                    NodeJsModuleBridge.arrayPush(args, cb)
                    NodeJsModuleBridge.callApply(raw, "send", args)
                },
                mapper = { NodeJsModuleBridge.asInt(it) ?: slice.length }
            )
        }

        override fun close(): KNodePromise<Unit> {
            disposedFlag = true
            sigDisp?.dispose()
            val resolvers = KNodePromise.withResolvers<Unit>(NodeJsHelpers.activeEventLoop())
            NodeJsModuleBridge.call1(raw, "close", NodeJsModuleBridge.fn0 { resolvers.resolve(Unit) })
            return resolvers.promise
        }

        override fun address(): KNodeSocketAddress =
            NodeJsHelpers.mapSocketAddress(NodeJsModuleBridge.call0(raw, "address"))
                ?: KNodeSocketAddress("", "IPv4", 0)

        override fun setBroadcast(flag: Boolean) {
            NodeJsModuleBridge.call1(raw, "setBroadcast", NodeJsModuleBridge.fromBoolean(flag))
        }

        override fun setTTL(ttl: Int) {
            NodeJsModuleBridge.call1(raw, "setTTL", NodeJsModuleBridge.fromInt(ttl))
        }

        override fun setMulticastTTL(ttl: Int) {
            NodeJsModuleBridge.call1(raw, "setMulticastTTL", NodeJsModuleBridge.fromInt(ttl))
        }

        override fun setMulticastLoopback(flag: Boolean) {
            NodeJsModuleBridge.call1(raw, "setMulticastLoopback", NodeJsModuleBridge.fromBoolean(flag))
        }

        override fun addMembership(multicastAddress: String, multicastInterface: String?) {
            if (multicastInterface != null) {
                NodeJsModuleBridge.call2(
                    raw,
                    "addMembership",
                    NodeJsModuleBridge.fromString(multicastAddress),
                    NodeJsModuleBridge.fromString(multicastInterface)
                )
            } else {
                NodeJsModuleBridge.call1(raw, "addMembership", NodeJsModuleBridge.fromString(multicastAddress))
            }
        }

        override fun dropMembership(multicastAddress: String, multicastInterface: String?) {
            if (multicastInterface != null) {
                NodeJsModuleBridge.call2(
                    raw,
                    "dropMembership",
                    NodeJsModuleBridge.fromString(multicastAddress),
                    NodeJsModuleBridge.fromString(multicastInterface)
                )
            } else {
                NodeJsModuleBridge.call1(raw, "dropMembership", NodeJsModuleBridge.fromString(multicastAddress))
            }
        }

        override fun ref(): KNodeDgramSocket {
            NodeJsModuleBridge.call0(raw, "ref")
            return this
        }

        override fun unref(): KNodeDgramSocket {
            NodeJsModuleBridge.call0(raw, "unref")
            return this
        }

        override fun onMessage(listener: (msg: KNodeBuffer, rinfo: KNodeDgramRemoteInfo) -> Unit): KNodeDisposable =
            NodeJsHelpers.emitterListenerDisposable(
                raw,
                "message",
                NodeJsModuleBridge.fn2 { msg, rinfo ->
                    val info = rinfo!!
                    listener(
                        NodeJsHelpers.toKNodeBufferAny(msg),
                        KNodeDgramRemoteInfo(
                            address = NodeJsModuleBridge.asString(NodeJsModuleBridge.getProp(info, "address")) ?: "",
                            family = NodeJsModuleBridge.asString(NodeJsModuleBridge.getProp(info, "family")) ?: "IPv4",
                            port = NodeJsModuleBridge.asInt(NodeJsModuleBridge.getProp(info, "port")) ?: 0,
                            size = NodeJsModuleBridge.asInt(NodeJsModuleBridge.getProp(info, "size")) ?: 0
                        )
                    )
                }
            )

        override fun onListening(listener: () -> Unit): KNodeDisposable =
            NodeJsHelpers.emitterListenerDisposable(raw, "listening", NodeJsModuleBridge.fn0(listener))

        override fun onError(listener: (Throwable) -> Unit): KNodeDisposable =
            NodeJsHelpers.emitterListenerDisposable(
                raw,
                "error",
                NodeJsModuleBridge.fn1 { err -> listener(NodeJsModuleBridge.mapJsFailure(err)) }
            )

        override fun onClose(listener: () -> Unit): KNodeDisposable =
            NodeJsHelpers.emitterListenerDisposable(raw, "close", NodeJsModuleBridge.fn0(listener))

        override fun dispose() {
            if (!disposedFlag) {
                disposedFlag = true
                sigDisp?.dispose()
                NodeJsModuleBridge.call0(raw, "close")
            }
        }
    }
}
