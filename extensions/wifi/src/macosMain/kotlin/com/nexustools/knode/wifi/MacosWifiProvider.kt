@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package com.nexustools.knode.wifi

import com.nexustools.knode.system.io.KNodeIoDispatcher
import com.nexustools.knode.wifi.internal.WifiChannelFrequencyHelper
import kotlinx.cinterop.ObjCObjectVar
import kotlinx.cinterop.alloc
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import kotlinx.cinterop.value
import platform.CoreWLAN.CWNetwork
import platform.CoreWLAN.CWWiFiClient
import platform.CoreWLAN.kCWChannelBand5GHz
import platform.CoreWLAN.kCWChannelBand6GHz
import platform.CoreWLAN.kCWSecurityNone
import platform.CoreWLAN.kCWSecurityWEP
import platform.CoreWLAN.kCWSecurityWPA2Enterprise
import platform.CoreWLAN.kCWSecurityWPA2Personal
import platform.CoreWLAN.kCWSecurityWPA3Enterprise
import platform.CoreWLAN.kCWSecurityWPA3Personal
import platform.CoreWLAN.kCWSecurityWPAEnterprise
import platform.CoreWLAN.kCWSecurityWPAPersonal
import platform.Foundation.NSError

/**
 * macOS (`macosArm64` / `macosX64`) [WifiProvider] backed by `CoreWLAN`
 * (`CWWiFiClient.sharedWiFiClient().interface().scanForNetworksWithName(nil, error:)`).
 */
internal class MacosWifiProvider : WifiProvider {
    override val backendId: String = "macos-corewlan"

    override val isSupported: Boolean
        get() = CWWiFiClient.sharedWiFiClient().`interface`() != null

    override suspend fun scanAccessPoints(): List<WifiAccessPointInfo> =
        KNodeIoDispatcher.shared.run { scanAccessPointsSync() }

    override fun scanAccessPointsSync(): List<WifiAccessPointInfo> {
        val cwInterface = CWWiFiClient.sharedWiFiClient().`interface`()
            ?: throw WifiUnsupportedException("No CoreWLAN Wi-Fi interface is available on macOS.")

        return memScoped {
            val errVar = alloc<ObjCObjectVar<NSError?>>()
            errVar.value = null
            val networks = cwInterface.scanForNetworksWithName(null, error = errVar.ptr)
            val err = errVar.value
            if (err != null) {
                val msg = err.localizedDescription ?: "CoreWLAN scan failed (code=${err.code})."
                val code = if (err.code == 1L) WifiException.SECURITY_ERROR else WifiException.NETWORK_ERROR
                throw WifiException(code, msg)
            }
            val out = ArrayList<WifiAccessPointInfo>()
            val seenBssids = HashSet<String>()
            if (networks != null) {
                for (raw in networks) {
                    val net = raw as? CWNetwork ?: continue
                    val bssid = net.bssid()?.uppercase().orEmpty()
                    if (bssid.isNotBlank() && !seenBssids.add(bssid)) continue
                    val ssid = net.ssid().orEmpty()
                    val rssiDbm = net.rssiValue().toInt()
                    val wlanChan = net.wlanChannel()
                    val channel = wlanChan?.channelNumber()?.toInt() ?: 0
                    val band = wlanChan?.channelBand()
                    val freqMhz = when (band) {
                        kCWChannelBand5GHz -> WifiChannelFrequencyHelper.channelToFrequencyMhz(channel, is5GhzOr6GhzHint = false)
                        kCWChannelBand6GHz -> WifiChannelFrequencyHelper.channelToFrequencyMhz(channel, is5GhzOr6GhzHint = true)
                        else -> WifiChannelFrequencyHelper.channelToFrequencyMhz(channel, is5GhzOr6GhzHint = false)
                    }
                    val security = when {
                        net.supportsSecurity(kCWSecurityWPA3Enterprise) -> WifiSecurityType.WPA3_ENTERPRISE
                        net.supportsSecurity(kCWSecurityWPA3Personal) -> WifiSecurityType.WPA3
                        net.supportsSecurity(kCWSecurityWPA2Enterprise) -> WifiSecurityType.WPA2_ENTERPRISE
                        net.supportsSecurity(kCWSecurityWPA2Personal) -> WifiSecurityType.WPA2
                        net.supportsSecurity(kCWSecurityWPAEnterprise) -> WifiSecurityType.WPA2_ENTERPRISE
                        net.supportsSecurity(kCWSecurityWPAPersonal) -> WifiSecurityType.WPA
                        net.supportsSecurity(kCWSecurityWEP) -> WifiSecurityType.WEP
                        net.supportsSecurity(kCWSecurityNone) -> WifiSecurityType.OPEN
                        else -> WifiSecurityType.UNKNOWN
                    }
                    out.add(
                        WifiAccessPointInfo(
                            ssid = ssid,
                            bssid = bssid,
                            rssiDbm = rssiDbm,
                            channel = channel,
                            frequencyMhz = freqMhz,
                            security = security
                        )
                    )
                }
            }
            out
        }
    }
}

internal actual fun createPlatformWifiProvider(): WifiProvider = MacosWifiProvider()
