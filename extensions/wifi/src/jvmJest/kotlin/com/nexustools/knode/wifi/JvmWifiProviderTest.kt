package com.nexustools.knode.wifi

import com.nexustools.knode.exception.KNodeUnsupportedCapabilityException
import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.JestSuiteNode
import com.nexustools.knode.jest.dsl.expect
import com.nexustools.knode.jest.dsl.jestSuite

@JestSuite
val jvmWifiProviderSuite: JestSuiteNode = jestSuite("JvmWifiProviderTest") {
    it("exercises JvmWifiProvider FFM discovery contract and typed error handling") {
        val provider = createPlatformWifiProvider()
        expect(provider.backendId).toBe("jvm-ffm-wifi")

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
            var list: List<WifiAccessPointInfo>? = null
            var wifiErr: WifiException? = null
            try {
                list = provider.scanAccessPointsSync()
            } catch (e: WifiException) {
                wifiErr = e
            }
            expect(list != null || wifiErr != null).toBe(true)
            if (list != null) {
                expect(list.all { it.bssid.isNotBlank() || it.ssid.isNotBlank() }).toBe(true)
            }
        }
        provider.dispose()
    }
}
