@file:OptIn(ExperimentalWasmJsInterop::class)

package com.nexustools.knode.nodejs

import com.nexustools.knode.api.KNodeDnsModule
import com.nexustools.knode.model.KNodeDnsLookupAddress
import com.nexustools.knode.model.KNodeDnsLookupOptions
import com.nexustools.knode.model.KNodeDnsMxRecord
import com.nexustools.knode.model.KNodeDnsRecordWithTtl
import com.nexustools.knode.model.KNodeDnsServiceInfo
import com.nexustools.knode.model.KNodeDnsSoaRecord
import com.nexustools.knode.model.KNodeDnsSrvRecord
import com.nexustools.knode.promise.KNodePromise
import kotlin.js.ExperimentalWasmJsInterop
import kotlin.js.JsAny

/**
 * 1:1 lazy wrapper over Node.js `node:dns` and `node:dns.promises`.
 */
class NodeJsDnsModule : KNodeDnsModule {
    private val rawModule: JsAny by lazy {
        NodeJsModuleBridge.requireBuiltin("node:dns")
    }

    private val rawPromises: JsAny by lazy {
        NodeJsModuleBridge.getProp(rawModule, "promises")
            ?: NodeJsModuleBridge.requireBuiltin("node:dns/promises")
    }

    override fun lookup(hostname: String, options: KNodeDnsLookupOptions): KNodePromise<List<KNodeDnsLookupAddress>> {
        val opts = NodeJsModuleBridge.newObject()
        NodeJsModuleBridge.setProp(opts, "family", NodeJsModuleBridge.fromInt(options.family))
        NodeJsModuleBridge.setProp(opts, "hints", NodeJsModuleBridge.fromInt(options.hints))
        NodeJsModuleBridge.setProp(opts, "all", NodeJsModuleBridge.fromBoolean(options.all))
        NodeJsModuleBridge.setProp(opts, "verbatim", NodeJsModuleBridge.fromBoolean(options.verbatim))
        val p = NodeJsModuleBridge.call2(rawPromises, "lookup", NodeJsModuleBridge.fromString(hostname), opts)!!
        return NodeJsModuleBridge.promiseToKNode(p) { raw ->
            if (raw == null || NodeJsModuleBridge.isNullOrUndefined(raw)) {
                emptyList()
            } else if (NodeJsModuleBridge.isArray(raw)) {
                val len = NodeJsModuleBridge.arrayLength(raw)
                List(len) { i -> mapLookupAddr(NodeJsModuleBridge.arrayGet(raw, i)!!) }
            } else {
                listOf(mapLookupAddr(raw))
            }
        }
    }

    override fun lookupService(address: String, port: Int): KNodePromise<KNodeDnsServiceInfo> {
        val p = NodeJsModuleBridge.call2(
            rawPromises,
            "lookupService",
            NodeJsModuleBridge.fromString(address),
            NodeJsModuleBridge.fromInt(port)
        )!!
        return NodeJsModuleBridge.promiseToKNode(p) { raw ->
            val obj = raw!!
            KNodeDnsServiceInfo(
                hostname = NodeJsModuleBridge.asString(NodeJsModuleBridge.getProp(obj, "hostname")) ?: "",
                service = NodeJsModuleBridge.asString(NodeJsModuleBridge.getProp(obj, "service")) ?: ""
            )
        }
    }

    override fun resolve(hostname: String, rrtype: String): KNodePromise<List<Any>> {
        val p = NodeJsModuleBridge.call2(
            rawPromises,
            "resolve",
            NodeJsModuleBridge.fromString(hostname),
            NodeJsModuleBridge.fromString(rrtype)
        )!!
        return NodeJsModuleBridge.promiseToKNode(p) { raw ->
            if (raw == null || NodeJsModuleBridge.isNullOrUndefined(raw)) {
                emptyList()
            } else if (NodeJsModuleBridge.isArray(raw)) {
                val len = NodeJsModuleBridge.arrayLength(raw)
                List<Any>(len) { i ->
                    val item = NodeJsModuleBridge.arrayGet(raw, i)
                    if (item != null && NodeJsModuleBridge.typeOf(item) == "string") {
                        NodeJsModuleBridge.asString(item) ?: ""
                    } else {
                        item ?: ""
                    }
                }
            } else {
                listOf(raw)
            }
        }
    }

    override fun resolve4(hostname: String, ttl: Boolean): KNodePromise<List<KNodeDnsRecordWithTtl>> =
        resolveAddressWithTtl("resolve4", hostname, ttl)

    override fun resolve6(hostname: String, ttl: Boolean): KNodePromise<List<KNodeDnsRecordWithTtl>> =
        resolveAddressWithTtl("resolve6", hostname, ttl)

    override fun resolveMx(hostname: String): KNodePromise<List<KNodeDnsMxRecord>> {
        val p = NodeJsModuleBridge.call1(rawPromises, "resolveMx", NodeJsModuleBridge.fromString(hostname))!!
        return NodeJsModuleBridge.promiseToKNode(p) { raw ->
            val arr = raw ?: return@promiseToKNode emptyList()
            val len = NodeJsModuleBridge.arrayLength(arr)
            List(len) { i ->
                val item = NodeJsModuleBridge.arrayGet(arr, i)!!
                KNodeDnsMxRecord(
                    exchange = NodeJsModuleBridge.asString(NodeJsModuleBridge.getProp(item, "exchange")) ?: "",
                    priority = NodeJsModuleBridge.asInt(NodeJsModuleBridge.getProp(item, "priority")) ?: 0
                )
            }
        }
    }

    override fun resolveTxt(hostname: String): KNodePromise<List<List<String>>> {
        val p = NodeJsModuleBridge.call1(rawPromises, "resolveTxt", NodeJsModuleBridge.fromString(hostname))!!
        return NodeJsModuleBridge.promiseToKNode(p) { raw ->
            val arr = raw ?: return@promiseToKNode emptyList()
            val len = NodeJsModuleBridge.arrayLength(arr)
            List(len) { i ->
                NodeJsHelpers.toKotlinStringList(NodeJsModuleBridge.arrayGet(arr, i))
            }
        }
    }

    override fun resolveSrv(hostname: String): KNodePromise<List<KNodeDnsSrvRecord>> {
        val p = NodeJsModuleBridge.call1(rawPromises, "resolveSrv", NodeJsModuleBridge.fromString(hostname))!!
        return NodeJsModuleBridge.promiseToKNode(p) { raw ->
            val arr = raw ?: return@promiseToKNode emptyList()
            val len = NodeJsModuleBridge.arrayLength(arr)
            List(len) { i ->
                val item = NodeJsModuleBridge.arrayGet(arr, i)!!
                KNodeDnsSrvRecord(
                    name = NodeJsModuleBridge.asString(NodeJsModuleBridge.getProp(item, "name")) ?: "",
                    port = NodeJsModuleBridge.asInt(NodeJsModuleBridge.getProp(item, "port")) ?: 0,
                    priority = NodeJsModuleBridge.asInt(NodeJsModuleBridge.getProp(item, "priority")) ?: 0,
                    weight = NodeJsModuleBridge.asInt(NodeJsModuleBridge.getProp(item, "weight")) ?: 0
                )
            }
        }
    }

    override fun resolveCname(hostname: String): KNodePromise<List<String>> {
        val p = NodeJsModuleBridge.call1(rawPromises, "resolveCname", NodeJsModuleBridge.fromString(hostname))!!
        return NodeJsModuleBridge.promiseToKNode(p) { NodeJsHelpers.toKotlinStringList(it) }
    }

    override fun resolveNs(hostname: String): KNodePromise<List<String>> {
        val p = NodeJsModuleBridge.call1(rawPromises, "resolveNs", NodeJsModuleBridge.fromString(hostname))!!
        return NodeJsModuleBridge.promiseToKNode(p) { NodeJsHelpers.toKotlinStringList(it) }
    }

    override fun resolvePtr(hostname: String): KNodePromise<List<String>> {
        val p = NodeJsModuleBridge.call1(rawPromises, "resolvePtr", NodeJsModuleBridge.fromString(hostname))!!
        return NodeJsModuleBridge.promiseToKNode(p) { NodeJsHelpers.toKotlinStringList(it) }
    }

    override fun resolveSoa(hostname: String): KNodePromise<KNodeDnsSoaRecord> {
        val p = NodeJsModuleBridge.call1(rawPromises, "resolveSoa", NodeJsModuleBridge.fromString(hostname))!!
        return NodeJsModuleBridge.promiseToKNode(p) { raw ->
            val obj = raw!!
            KNodeDnsSoaRecord(
                nsname = NodeJsModuleBridge.asString(NodeJsModuleBridge.getProp(obj, "nsname")) ?: "",
                hostmaster = NodeJsModuleBridge.asString(NodeJsModuleBridge.getProp(obj, "hostmaster")) ?: "",
                serial = NodeJsModuleBridge.asDouble(NodeJsModuleBridge.getProp(obj, "serial"))?.toLong() ?: 0L,
                refresh = NodeJsModuleBridge.asInt(NodeJsModuleBridge.getProp(obj, "refresh")) ?: 0,
                retry = NodeJsModuleBridge.asInt(NodeJsModuleBridge.getProp(obj, "retry")) ?: 0,
                expire = NodeJsModuleBridge.asInt(NodeJsModuleBridge.getProp(obj, "expire")) ?: 0,
                minttl = NodeJsModuleBridge.asInt(NodeJsModuleBridge.getProp(obj, "minttl")) ?: 0
            )
        }
    }

    override fun reverse(ip: String): KNodePromise<List<String>> {
        val p = NodeJsModuleBridge.call1(rawPromises, "reverse", NodeJsModuleBridge.fromString(ip))!!
        return NodeJsModuleBridge.promiseToKNode(p) { NodeJsHelpers.toKotlinStringList(it) }
    }

    override fun getServers(): List<String> =
        NodeJsHelpers.toKotlinStringList(NodeJsModuleBridge.call0(rawModule, "getServers"))

    override fun setServers(servers: List<String>) {
        NodeJsModuleBridge.call1(rawModule, "setServers", NodeJsHelpers.toJsStringArray(servers))
    }

    private fun resolveAddressWithTtl(
        method: String,
        hostname: String,
        ttl: Boolean
    ): KNodePromise<List<KNodeDnsRecordWithTtl>> {
        val opts = NodeJsModuleBridge.newObject()
        NodeJsModuleBridge.setProp(opts, "ttl", NodeJsModuleBridge.fromBoolean(ttl))
        val p = NodeJsModuleBridge.call2(rawPromises, method, NodeJsModuleBridge.fromString(hostname), opts)!!
        return NodeJsModuleBridge.promiseToKNode(p) { raw ->
            val arr = raw ?: return@promiseToKNode emptyList()
            val len = NodeJsModuleBridge.arrayLength(arr)
            List(len) { i ->
                val item = NodeJsModuleBridge.arrayGet(arr, i)!!
                if (NodeJsModuleBridge.typeOf(item) == "string") {
                    KNodeDnsRecordWithTtl(address = NodeJsModuleBridge.asString(item) ?: "", ttl = null)
                } else {
                    KNodeDnsRecordWithTtl(
                        address = NodeJsModuleBridge.asString(NodeJsModuleBridge.getProp(item, "address")) ?: "",
                        ttl = NodeJsModuleBridge.asInt(NodeJsModuleBridge.getProp(item, "ttl"))
                    )
                }
            }
        }
    }

    private fun mapLookupAddr(obj: JsAny): KNodeDnsLookupAddress = KNodeDnsLookupAddress(
        address = NodeJsModuleBridge.asString(NodeJsModuleBridge.getProp(obj, "address")) ?: "",
        family = NodeJsModuleBridge.asInt(NodeJsModuleBridge.getProp(obj, "family")) ?: 4
    )
}
