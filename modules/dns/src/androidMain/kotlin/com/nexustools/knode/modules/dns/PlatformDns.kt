package com.nexustools.knode.modules.dns

import android.content.Context
import android.net.ConnectivityManager
import com.nexustools.knode.mobile.android.KNodeAndroidRuntime
import com.nexustools.knode.model.KNodeDnsLookupAddress
import com.nexustools.knode.model.KNodeDnsLookupOptions
import com.nexustools.knode.model.KNodeDnsServiceInfo
import java.io.File

internal actual object PlatformDns {
    actual fun lookup(hostname: String, options: KNodeDnsLookupOptions): List<KNodeDnsLookupAddress> =
        JvmCommonDnsSupport.lookup(hostname, options)

    actual fun lookupService(address: String, port: Int): KNodeDnsServiceInfo =
        JvmCommonDnsSupport.lookupService(address, port)

    actual fun defaultServers(): List<String> {
        val ctx = KNodeAndroidRuntime.applicationContextOrNull()
        if (ctx != null) {
            val hasNetPerm = try {
                ctx.checkCallingOrSelfPermission(android.Manifest.permission.ACCESS_NETWORK_STATE) ==
                    android.content.pm.PackageManager.PERMISSION_GRANTED
            } catch (_: RuntimeException) {
                return readResolvConfServers()
            }
            if (hasNetPerm) {
                try {
                    val cm = ctx.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
                    val active = cm?.activeNetwork
                    val props = if (active != null) cm.getLinkProperties(active) else null
                    val addrs = props?.dnsServers?.mapNotNull { it.hostAddress }?.filter { it.isNotBlank() }
                    if (!addrs.isNullOrEmpty()) return addrs
                } catch (_: SecurityException) {
                    return readResolvConfServers()
                }
            }
        }
        return readResolvConfServers()
    }

    private fun readResolvConfServers(): List<String> {
        val resolv = File("/etc/resolv.conf")
        if (resolv.canRead()) {
            val parsed = DnsServerParser.parseResolvConfText(resolv.readText())
            if (parsed.isNotEmpty()) return parsed
        }
        return emptyList()
    }

    actual fun queryWire(
        serverHost: String,
        serverPort: Int,
        hostname: String,
        rrtype: String,
        timeoutMs: Int
    ): List<DnsWireAnswer> = JvmCommonDnsSupport.queryWire(serverHost, serverPort, hostname, rrtype, timeoutMs)
}
