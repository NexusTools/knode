package com.nexustools.knode.wifi

import com.nexustools.knode.exception.KNodeUnsupportedCapabilityException
import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.JestSuiteNode
import com.nexustools.knode.jest.dsl.expect
import com.nexustools.knode.jest.dsl.jestSuite
import com.nexustools.knode.loop.KNodeEventLoop
import com.nexustools.knode.wifi.internal.WifiChannelFrequencyHelper

private class TestWifiProvider(
    override val isSupported: Boolean = true,
    var accessPoints: List<WifiAccessPointInfo> = emptyList(),
    var failureToThrow: Throwable? = null
) : WifiProvider {
    override val backendId: String = "test-wifi"

    override suspend fun scanAccessPoints(): List<WifiAccessPointInfo> {
        failureToThrow?.let { throw it }
        return accessPoints
    }

    override fun scanAccessPointsSync(): List<WifiAccessPointInfo> {
        failureToThrow?.let { throw it }
        return accessPoints
    }
}

@JestSuite
val wifiExtensionSuite: JestSuiteNode = jestSuite("WifiExtensionTest") {

    beforeEach {
        KNodeWifiExtension.resetForTesting()
    }

    afterEach {
        KNodeWifiExtension.resetForTesting()
    }

    it("scans access points via KNodePromise and synchronously using WifiScanner and KNodeWifiExtension", timeoutMs = 15_000L) {
        val sampleAps = listOf(
            WifiAccessPointInfo(
                ssid = "NexusLab-5G",
                bssid = "AA:BB:CC:DD:EE:01",
                rssiDbm = -48,
                channel = 36,
                frequencyMhz = 5180,
                security = WifiSecurityType.WPA3
            ),
            WifiAccessPointInfo(
                ssid = "GuestOpen",
                bssid = "AA:BB:CC:DD:EE:02",
                rssiDbm = -72,
                channel = 6,
                frequencyMhz = 2437,
                security = WifiSecurityType.OPEN
            )
        )
        val provider = TestWifiProvider(isSupported = true, accessPoints = sampleAps)
        val scanner = KNodeWifiExtension.install()
        scanner.setProviderOverride(provider)

        expect(KNodeWifiExtension.scanner() === scanner).toBe(true)
        expect(scanner.isSupported).toBe(true)

        val syncResults = KNodeWifiExtension.scanAccessPointsSync()
        expect(syncResults).toEqual(sampleAps)

        val asyncResults = KNodeWifiExtension.scanAccessPoints().await()
        expect(asyncResults).toEqual(sampleAps)
    }

    it("rejects with WifiUnsupportedException when provider is unsupported", timeoutMs = 15_000L) {
        val scanner = WifiScanner(TestWifiProvider(isSupported = false))
        expect(scanner.isSupported).toBe(false)

        var syncErr: Throwable? = null
        try {
            scanner.scanAccessPointsSync()
        } catch (e: Throwable) {
            syncErr = e
        }
        expect(syncErr is WifiUnsupportedException).toBe(true)
        expect(syncErr is KNodeUnsupportedCapabilityException).toBe(true)
        expect((syncErr as WifiUnsupportedException).code).toBe(WifiException.NOT_SUPPORTED_ERROR)

        var asyncErr: Throwable? = null
        try {
            scanner.scanAccessPoints().await()
        } catch (e: Throwable) {
            asyncErr = e
        }
        expect(asyncErr is WifiUnsupportedException).toBe(true)
        expect(asyncErr is KNodeUnsupportedCapabilityException).toBe(true)
    }

    it("propagates security and network WifiException errors cleanly", timeoutMs = 15_000L) {
        val scanner = WifiScanner(
            TestWifiProvider(
                isSupported = true,
                failureToThrow = WifiException(WifiException.SECURITY_ERROR, "Permission denied")
            )
        )
        var syncErr: WifiException? = null
        try {
            scanner.scanAccessPointsSync()
        } catch (e: WifiException) {
            syncErr = e
        }
        expect(syncErr?.errorName).toBe(WifiException.SECURITY_ERROR)

        var asyncErr: WifiException? = null
        try {
            scanner.scanAccessPoints().await()
        } catch (e: WifiException) {
            asyncErr = e
        }
        expect(asyncErr?.errorName).toBe(WifiException.SECURITY_ERROR)
    }

    it("covers WifiChannelFrequencyHelper conversions and security capability parsing") {
        expect(WifiChannelFrequencyHelper.frequencyMhzToChannel(2412)).toBe(1)
        expect(WifiChannelFrequencyHelper.frequencyMhzToChannel(2437)).toBe(6)
        expect(WifiChannelFrequencyHelper.frequencyMhzToChannel(2484)).toBe(14)
        expect(WifiChannelFrequencyHelper.frequencyMhzToChannel(5180)).toBe(36)
        expect(WifiChannelFrequencyHelper.frequencyMhzToChannel(5955)).toBe(1)
        expect(WifiChannelFrequencyHelper.frequencyMhzToChannel(900)).toBe(0)

        expect(WifiChannelFrequencyHelper.channelToFrequencyMhz(1)).toBe(2412)
        expect(WifiChannelFrequencyHelper.channelToFrequencyMhz(14)).toBe(2484)
        expect(WifiChannelFrequencyHelper.channelToFrequencyMhz(36)).toBe(5180)
        expect(WifiChannelFrequencyHelper.channelToFrequencyMhz(1, is5GhzOr6GhzHint = true)).toBe(5955)
        expect(WifiChannelFrequencyHelper.channelToFrequencyMhz(999)).toBe(0)

        expect(WifiChannelFrequencyHelper.parseAndroidCapabilities("[WPA2-PSK-CCMP][ESS]")).toBe(WifiSecurityType.WPA2)
        expect(WifiChannelFrequencyHelper.parseAndroidCapabilities("[WPA3-SAE-CCMP][ESS]")).toBe(WifiSecurityType.WPA3)
        expect(WifiChannelFrequencyHelper.parseAndroidCapabilities("[WPA2-EAP-CCMP]")).toBe(WifiSecurityType.WPA2_ENTERPRISE)
        expect(WifiChannelFrequencyHelper.parseAndroidCapabilities("[WPA3-EAP-GCMP]")).toBe(WifiSecurityType.WPA3_ENTERPRISE)
        expect(WifiChannelFrequencyHelper.parseAndroidCapabilities("[WPA-PSK-TKIP]")).toBe(WifiSecurityType.WPA)
        expect(WifiChannelFrequencyHelper.parseAndroidCapabilities("[WEP]")).toBe(WifiSecurityType.WEP)
        expect(WifiChannelFrequencyHelper.parseAndroidCapabilities("[ESS]")).toBe(WifiSecurityType.OPEN)
        expect(WifiChannelFrequencyHelper.parseAndroidCapabilities("")).toBe(WifiSecurityType.OPEN)

        expect(WifiChannelFrequencyHelper.parseWindowsAuthAlgorithm(false, 7)).toBe(WifiSecurityType.OPEN)
        expect(WifiChannelFrequencyHelper.parseWindowsAuthAlgorithm(true, 2)).toBe(WifiSecurityType.WEP)
        expect(WifiChannelFrequencyHelper.parseWindowsAuthAlgorithm(true, 4)).toBe(WifiSecurityType.WPA)
        expect(WifiChannelFrequencyHelper.parseWindowsAuthAlgorithm(true, 7)).toBe(WifiSecurityType.WPA2)
        expect(WifiChannelFrequencyHelper.parseWindowsAuthAlgorithm(true, 6)).toBe(WifiSecurityType.WPA2_ENTERPRISE)
        expect(WifiChannelFrequencyHelper.parseWindowsAuthAlgorithm(true, 9)).toBe(WifiSecurityType.WPA3)
        expect(WifiChannelFrequencyHelper.parseWindowsAuthAlgorithm(true, 8)).toBe(WifiSecurityType.WPA3_ENTERPRISE)

        expect(WifiChannelFrequencyHelper.parseNetworkManagerSecurity(0u, 0u, 0u)).toBe(WifiSecurityType.OPEN)
        expect(WifiChannelFrequencyHelper.parseNetworkManagerSecurity(1u, 0u, 0u)).toBe(WifiSecurityType.WEP)
        expect(WifiChannelFrequencyHelper.parseNetworkManagerSecurity(1u, 0x100u, 0u)).toBe(WifiSecurityType.WPA)
        expect(WifiChannelFrequencyHelper.parseNetworkManagerSecurity(1u, 0u, 0x100u)).toBe(WifiSecurityType.WPA2)
        expect(WifiChannelFrequencyHelper.parseNetworkManagerSecurity(1u, 0u, 0x200u)).toBe(WifiSecurityType.WPA2_ENTERPRISE)
        expect(WifiChannelFrequencyHelper.parseNetworkManagerSecurity(1u, 0u, 0x400u)).toBe(WifiSecurityType.WPA3)
        expect(WifiChannelFrequencyHelper.parseNetworkManagerSecurity(1u, 0u, 0x800u)).toBe(WifiSecurityType.WPA3_ENTERPRISE)
    }

    it("exercises active platform WifiProvider capability contract without CLI shell-outs", timeoutMs = 15_000L) {
        val provider = createPlatformWifiProvider()
        expect(provider.backendId.isNotBlank()).toBe(true)
        if (!provider.isSupported) {
            var err: Throwable? = null
            try {
                provider.scanAccessPointsSync()
            } catch (e: Throwable) {
                err = e
            }
            expect(err is WifiUnsupportedException).toBe(true)
            expect(err is KNodeUnsupportedCapabilityException).toBe(true)
        } else {
            // Live hardware scan may succeed (list) or throw WifiException (e.g. SECURITY_ERROR / NETWORK_ERROR when radio/location is off).
            var list: List<WifiAccessPointInfo>? = null
            var wifiErr: WifiException? = null
            try {
                list = provider.scanAccessPointsSync()
            } catch (e: WifiException) {
                wifiErr = e
            }
            expect(list != null || wifiErr != null).toBe(true)
        }
        provider.dispose()
    }
}
