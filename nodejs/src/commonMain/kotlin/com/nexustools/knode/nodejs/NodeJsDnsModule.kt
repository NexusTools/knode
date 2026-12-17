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
    private var cached: NodeDnsExternal? = null
    private var cachedPromises: NodeDnsPromisesExternal? = null

    private inline fun raw(): NodeDnsExternal =
        cached ?: loadNodeBuiltin<NodeDnsExternal>("node:dns").also { cached = it }

    private inline fun promises(): NodeDnsPromisesExternal =
        cachedPromises ?: (raw().promises ?: loadNodeBuiltin<NodeDnsPromisesExternal>("node:dns/promises"))
            .also { cachedPromises = it }

    override fun lookup(hostname: String, options: KNodeDnsLookupOptions): KNodePromise<List<KNodeDnsLookupAddress>> {
        val opts = newJsObjectAs<NodeDnsLookupOptionsExternal>().apply {
            family = options.family
            hints = options.hints
            all = options.all
            verbatim = options.verbatim
        }
        return jsPromiseToKNode(promises().lookup(hostname, opts)) { rawRes ->
            if (rawRes == null || jsIsNullOrUndefined(rawRes)) {
                emptyList()
            } else if (jsIsArray(rawRes)) {
                val len = jsArrayLength(rawRes)
                List(len) { i -> mapLookupAddr(castJsAny(jsArrayGet(rawRes, i)!!)) }
            } else {
                listOf(mapLookupAddr(castJsAny(rawRes)))
            }
        }
    }

    override fun lookupService(address: String, port: Int): KNodePromise<KNodeDnsServiceInfo> =
        jsPromiseToKNode(promises().lookupService(address, port)) { rawRes ->
            val obj = castJsAny<NodeDnsServiceInfoExternal>(rawRes!!)
            KNodeDnsServiceInfo(
                hostname = obj.hostname ?: "",
                service = obj.service ?: ""
            )
        }

    override fun resolve(hostname: String, rrtype: String): KNodePromise<List<Any>> =
        jsPromiseToKNode(promises().resolve(hostname, rrtype)) { rawRes ->
            if (rawRes == null || jsIsNullOrUndefined(rawRes)) {
                emptyList()
            } else if (jsIsArray(rawRes)) {
                val len = jsArrayLength(rawRes)
                List<Any>(len) { i ->
                    val item = jsArrayGet(rawRes, i)
                    if (item != null && jsTypeOf(item) == "string") {
                        jsAsString(item) ?: ""
                    } else {
                        item ?: ""
                    }
                }
            } else {
                listOf(rawRes)
            }
        }

    override fun resolve4(hostname: String, ttl: Boolean): KNodePromise<List<KNodeDnsRecordWithTtl>> {
        val opts = newJsObjectAs<NodeDnsTtlOptionsExternal>().apply { this.ttl = ttl }
        return mapAddressWithTtl(promises().resolve4(hostname, opts))
    }

    override fun resolve6(hostname: String, ttl: Boolean): KNodePromise<List<KNodeDnsRecordWithTtl>> {
        val opts = newJsObjectAs<NodeDnsTtlOptionsExternal>().apply { this.ttl = ttl }
        return mapAddressWithTtl(promises().resolve6(hostname, opts))
    }

    override fun resolveMx(hostname: String): KNodePromise<List<KNodeDnsMxRecord>> =
        jsPromiseToKNode(promises().resolveMx(hostname)) { rawRes ->
            val arr = rawRes ?: return@jsPromiseToKNode emptyList()
            val len = jsArrayLength(arr)
            List(len) { i ->
                val item = castJsAny<NodeDnsMxRecordExternal>(jsArrayGet(arr, i)!!)
                KNodeDnsMxRecord(
                    exchange = item.exchange ?: "",
                    priority = jsAsInt(item.priority) ?: 0
                )
            }
        }

    override fun resolveTxt(hostname: String): KNodePromise<List<List<String>>> =
        jsPromiseToKNode(promises().resolveTxt(hostname)) { rawRes ->
            val arr = rawRes ?: return@jsPromiseToKNode emptyList()
            val len = jsArrayLength(arr)
            List(len) { i -> NodeJsHelpers.toKotlinStringList(jsArrayGet(arr, i)) }
        }

    override fun resolveSrv(hostname: String): KNodePromise<List<KNodeDnsSrvRecord>> =
        jsPromiseToKNode(promises().resolveSrv(hostname)) { rawRes ->
            val arr = rawRes ?: return@jsPromiseToKNode emptyList()
            val len = jsArrayLength(arr)
            List(len) { i ->
                val item = castJsAny<NodeDnsSrvRecordExternal>(jsArrayGet(arr, i)!!)
                KNodeDnsSrvRecord(
                    name = item.name ?: "",
                    port = jsAsInt(item.port) ?: 0,
                    priority = jsAsInt(item.priority) ?: 0,
                    weight = jsAsInt(item.weight) ?: 0
                )
            }
        }

    override fun resolveCname(hostname: String): KNodePromise<List<String>> =
        jsPromiseToKNode(promises().resolveCname(hostname)) { NodeJsHelpers.toKotlinStringList(it) }

    override fun resolveNs(hostname: String): KNodePromise<List<String>> =
        jsPromiseToKNode(promises().resolveNs(hostname)) { NodeJsHelpers.toKotlinStringList(it) }

    override fun resolvePtr(hostname: String): KNodePromise<List<String>> =
        jsPromiseToKNode(promises().resolvePtr(hostname)) { NodeJsHelpers.toKotlinStringList(it) }

    override fun resolveSoa(hostname: String): KNodePromise<KNodeDnsSoaRecord> =
        jsPromiseToKNode(promises().resolveSoa(hostname)) { rawRes ->
            val obj = castJsAny<NodeDnsSoaRecordExternal>(rawRes!!)
            KNodeDnsSoaRecord(
                nsname = obj.nsname ?: "",
                hostmaster = obj.hostmaster ?: "",
                serial = jsAsDouble(obj.serial)?.toLong() ?: 0L,
                refresh = jsAsInt(obj.refresh) ?: 0,
                retry = jsAsInt(obj.retry) ?: 0,
                expire = jsAsInt(obj.expire) ?: 0,
                minttl = jsAsInt(obj.minttl) ?: 0
            )
        }

    override fun reverse(ip: String): KNodePromise<List<String>> =
        jsPromiseToKNode(promises().reverse(ip)) { NodeJsHelpers.toKotlinStringList(it) }

    override fun getServers(): List<String> =
        NodeJsHelpers.toKotlinStringList(raw().getServers())

    override fun setServers(servers: List<String>) {
        mapNodeError { raw().setServers(NodeJsHelpers.toJsStringArray(servers)) }
    }

    private fun mapAddressWithTtl(rawPromise: JsAny): KNodePromise<List<KNodeDnsRecordWithTtl>> =
        jsPromiseToKNode(rawPromise) { rawRes ->
            val arr = rawRes ?: return@jsPromiseToKNode emptyList()
            val len = jsArrayLength(arr)
            List(len) { i ->
                val item = jsArrayGet(arr, i)!!
                if (jsTypeOf(item) == "string") {
                    KNodeDnsRecordWithTtl(address = jsAsString(item) ?: "", ttl = null)
                } else {
                    val rec = castJsAny<NodeDnsRecordWithTtlExternal>(item)
                    KNodeDnsRecordWithTtl(
                        address = rec.address ?: "",
                        ttl = jsAsInt(rec.ttl)
                    )
                }
            }
        }

    private fun mapLookupAddr(obj: NodeDnsLookupAddressExternal): KNodeDnsLookupAddress = KNodeDnsLookupAddress(
        address = obj.address ?: "",
        family = jsAsInt(obj.family) ?: 4
    )
}
