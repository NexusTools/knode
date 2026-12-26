package com.nexustools.knode.wifi

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.net.wifi.WifiManager
import android.os.Build
import com.nexustools.knode.mobile.android.KNodeAndroidRuntime
import com.nexustools.knode.system.io.KNodeIoDispatcher
import com.nexustools.knode.wifi.internal.WifiChannelFrequencyHelper

/**
 * Android (`androidMain`) [WifiProvider] backed by `android.net.wifi.WifiManager` with explicit
 * runtime permission checks (`ACCESS_WIFI_STATE` + `ACCESS_FINE_LOCATION` / `ACCESS_COARSE_LOCATION` /
 * `NEARBY_WIFI_DEVICES`).
 */
internal class AndroidWifiProvider(
    private val contextProvider: () -> Context? = {
        KNodeAndroidRuntime.applicationContextOrNull()
    }
) : WifiProvider {
    override val backendId: String = "android-wifimanager"

    private fun resolveContext(): Context? =
        contextProvider()?.let { it.applicationContext ?: it }

    private fun resolveWifiManager(ctx: Context): WifiManager? =
        ctx.getSystemService(Context.WIFI_SERVICE) as? WifiManager

    override val isSupported: Boolean
        get() {
            val ctx = resolveContext() ?: return false
            val pm = ctx.packageManager ?: return false
            return pm.hasSystemFeature(PackageManager.FEATURE_WIFI) && resolveWifiManager(ctx) != null
        }

    override suspend fun scanAccessPoints(): List<WifiAccessPointInfo> =
        KNodeIoDispatcher.shared.run { scanAccessPointsSync() }

    @SuppressLint("MissingPermission")
    @Suppress("DEPRECATION")
    override fun scanAccessPointsSync(): List<WifiAccessPointInfo> {
        val ctx = resolveContext()
            ?: throw WifiUnsupportedException("Android Context is unavailable for Wi-Fi scanning.")
        val pm = ctx.packageManager
        if (pm == null || !pm.hasSystemFeature(PackageManager.FEATURE_WIFI)) {
            throw WifiUnsupportedException("Device does not advertise android.hardware.wifi feature.")
        }
        val wifiMgr = resolveWifiManager(ctx)
            ?: throw WifiUnsupportedException("Android WifiManager service is unavailable.")

        val hasWifiState = ctx.checkSelfPermission(Manifest.permission.ACCESS_WIFI_STATE) == PackageManager.PERMISSION_GRANTED
        if (!hasWifiState) {
            throw WifiException(WifiException.SECURITY_ERROR, "ACCESS_WIFI_STATE permission is required for Wi-Fi scanning.")
        }

        val hasFine = ctx.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
        val hasCoarse = ctx.checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
        val hasNearbyWifi = if (Build.VERSION.SDK_INT >= 33) {
            ctx.checkSelfPermission("android.permission.NEARBY_WIFI_DEVICES") == PackageManager.PERMISSION_GRANTED
        } else {
            false
        }
        if (!hasFine && !hasCoarse && !hasNearbyWifi) {
            throw WifiException(
                WifiException.SECURITY_ERROR,
                "Location or NEARBY_WIFI_DEVICES permission is required for Android Wi-Fi scanning."
            )
        }

        try {
            wifiMgr.startScan()
        } catch (se: SecurityException) {
            throw WifiException(WifiException.SECURITY_ERROR, "Android Wi-Fi scan denied by security policy.", se)
        }

        val rawResults = try {
            wifiMgr.scanResults.orEmpty()
        } catch (se: SecurityException) {
            throw WifiException(WifiException.SECURITY_ERROR, "Android Wi-Fi scanResults denied by security policy.", se)
        }

        val seenBssids = HashSet<String>()
        val out = ArrayList<WifiAccessPointInfo>(rawResults.size)
        for (sr in rawResults) {
            val bssid = sr.BSSID?.uppercase().orEmpty()
            if (bssid.isNotBlank() && !seenBssids.add(bssid)) continue
            val ssid = if (Build.VERSION.SDK_INT >= 33) {
                sr.wifiSsid?.toString()?.trim('"') ?: sr.SSID.orEmpty()
            } else {
                sr.SSID.orEmpty()
            }
            val freqMhz = sr.frequency
            val channel = WifiChannelFrequencyHelper.frequencyMhzToChannel(freqMhz)
            val security = WifiChannelFrequencyHelper.parseAndroidCapabilities(sr.capabilities)
            out.add(
                WifiAccessPointInfo(
                    ssid = ssid,
                    bssid = bssid,
                    rssiDbm = sr.level,
                    channel = channel,
                    frequencyMhz = freqMhz,
                    security = security
                )
            )
        }
        return out
    }
}

internal actual fun createPlatformWifiProvider(): WifiProvider = AndroidWifiProvider()
