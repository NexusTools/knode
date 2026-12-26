package com.nexustools.knode.serial

import com.nexustools.knode.exception.KNodeUnsupportedCapabilityException
import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.JestSuiteNode
import com.nexustools.knode.jest.dsl.expect
import com.nexustools.knode.jest.dsl.jestSuite

@JestSuite
val jvmSerialPortProviderSuite: JestSuiteNode = jestSuite("JvmSerialPortProviderTest") {
    it("exercises JvmSerialPortProvider FFM port listing and missing-port error contract") {
        val provider = createPlatformSerialPortProvider()
        expect(provider.backendId).toBe("jvm-ffm-serial")

        if (!provider.isSupported) {
            var err: Throwable? = null
            try {
                provider.listPorts()
            } catch (e: Throwable) {
                err = e
            }
            expect(err is SerialUnsupportedException).toBe(true)
            expect(err is KNodeUnsupportedCapabilityException).toBe(true)
        } else {
            val ports = provider.listPorts()
            expect(ports.all { it.path.isNotBlank() }).toBe(true)
            var openErr: SerialException? = null
            try {
                provider.open("KNODE_NON_EXISTENT_SERIAL_PORT_9999", SerialConfig())
            } catch (e: SerialException) {
                openErr = e
            }
            expect(openErr != null).toBe(true)
            expect(
                openErr?.errorName == SerialException.NOT_FOUND_ERROR ||
                    openErr?.errorName == SerialException.NETWORK_ERROR ||
                    openErr?.errorName == SerialException.SECURITY_ERROR
            ).toBe(true)
        }
        provider.dispose()
    }
}
