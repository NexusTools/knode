package com.nexustools.knode.serial

import com.nexustools.knode.exception.KNodeUnsupportedCapabilityException
import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.JestSuiteNode
import com.nexustools.knode.jest.dsl.expect
import com.nexustools.knode.jest.dsl.jestSuite
import com.nexustools.knode.loop.KNodeEventLoop
import com.nexustools.knode.promise.KNodePromise

private class TestSerialPortHandle(
    override val portId: String,
    override val config: SerialConfig
) : SerialPortHandle {
    private var openState: Boolean = true
    var dtrState: Boolean = false
    var rtsState: Boolean = false
    val writtenChunks = ArrayList<ByteArray>()
    val readQueue = ArrayDeque<ByteArray>()

    override val isOpen: Boolean
        get() = openState

    override fun read(maxBytes: Int): KNodePromise<ByteArray> {
        val loop = KNodeEventLoop.currentOrNull()
        if (!openState) {
            return KNodePromise.reject(SerialException(SerialException.INVALID_STATE_ERROR, "Port closed"), loop)
        }
        val chunk = if (readQueue.isNotEmpty()) readQueue.removeFirst() else ByteArray(0)
        return KNodePromise.resolve(chunk.copyOf(minOf(maxBytes, chunk.size)), loop)
    }

    override fun write(data: ByteArray): KNodePromise<Int> {
        val loop = KNodeEventLoop.currentOrNull()
        if (!openState) {
            return KNodePromise.reject(SerialException(SerialException.INVALID_STATE_ERROR, "Port closed"), loop)
        }
        writtenChunks.add(data.copyOf())
        readQueue.addLast(data.copyOf())
        return KNodePromise.resolve(data.size, loop)
    }

    override fun setDtr(enabled: Boolean): KNodePromise<Unit> {
        dtrState = enabled
        return KNodePromise.resolve(Unit, KNodeEventLoop.currentOrNull())
    }

    override fun setRts(enabled: Boolean): KNodePromise<Unit> {
        rtsState = enabled
        return KNodePromise.resolve(Unit, KNodeEventLoop.currentOrNull())
    }

    override fun close(): KNodePromise<Unit> {
        openState = false
        return KNodePromise.resolve(Unit, KNodeEventLoop.currentOrNull())
    }
}

private class TestSerialPortProvider(
    override val isSupported: Boolean = true
) : SerialPortProvider {
    override val backendId: String = "test-serial"
    val ports = ArrayList<SerialPortInfo>()
    val handlesByPath = LinkedHashMap<String, TestSerialPortHandle>()

    override suspend fun listPorts(): List<SerialPortInfo> = ports.toList()

    override suspend fun open(pathOrId: String, config: SerialConfig): SerialPortHandle {
        val info = ports.firstOrNull { it.path == pathOrId || it.id == pathOrId }
            ?: throw SerialException(SerialException.NOT_FOUND_ERROR, "Serial port '$pathOrId' not found.")
        return TestSerialPortHandle(info.path, config).also {
            handlesByPath[info.path] = it
        }
    }
}

@JestSuite
val serialExtensionSuite: JestSuiteNode = jestSuite("SerialExtensionTest") {

    beforeEach {
        KNodeSerialExtension.resetForTesting()
    }

    afterEach {
        KNodeSerialExtension.resetForTesting()
    }

    it("validates SerialConfig and rejects blank port paths with TypeError", timeoutMs = 15_000L) {
        expect { SerialConfig(baudRate = 0).validate() }.toThrow(SerialException::class)
        expect { SerialConfig(dataBits = 9).validate() }.toThrow(SerialException::class)
        expect { SerialConfig(stopBits = 3).validate() }.toThrow(SerialException::class)
        SerialConfig(115200, 8, SerialParity.EVEN, 2).validate()

        val manager = KNodeSerialExtension.install()
        manager.setProviderOverride(TestSerialPortProvider())
        expect(KNodeSerialExtension.manager() === manager).toBe(true)

        var blankErr: SerialException? = null
        try {
            KNodeSerialExtension.open("   ").await()
        } catch (e: SerialException) {
            blankErr = e
        }
        expect(blankErr?.errorName).toBe(SerialException.TYPE_ERROR)

        var badCfgErr: SerialException? = null
        try {
            KNodeSerialExtension.open("COM1", SerialConfig(baudRate = -1)).await()
        } catch (e: SerialException) {
            badCfgErr = e
        }
        expect(badCfgErr?.errorName).toBe(SerialException.TYPE_ERROR)
    }

    it("lists ports, opens handle, reads, writes, toggles DTR/RTS, and closes via KNodePromise", timeoutMs = 15_000L) {
        val provider = TestSerialPortProvider()
        provider.ports.add(
            SerialPortInfo(
                path = "/dev/ttyUSB0",
                id = "ttyUSB0",
                displayName = "FT232R UART",
                manufacturer = "FTDI",
                serialNumber = "A1001",
                vendorId = 0x0403,
                productId = 0x6001
            )
        )
        val manager = KNodeSerialExtension.install()
        manager.setProviderOverride(provider)

        val listed = KNodeSerialExtension.listPorts().await()
        expect(listed.size).toBe(1)
        expect(listed[0].vendorId).toBe(0x0403)

        val handle = KNodeSerialExtension.open(
            "/dev/ttyUSB0",
            SerialConfig(baudRate = 9600, dataBits = 8, parity = SerialParity.NONE, stopBits = 1)
        ).await()
        expect(handle.isOpen).toBe(true)
        expect(handle.config.baudRate).toBe(9600)

        val payload = byteArrayOf(0x41, 0x54, 0x0D, 0x0A)
        val written = handle.write(payload).await()
        expect(written).toBe(4)

        val readBack = handle.read(16).await()
        expect(readBack.toList()).toEqual(payload.toList())

        handle.setDtr(true).await()
        handle.setRts(true).await()
        val mockHandle = provider.handlesByPath["/dev/ttyUSB0"]!!
        expect(mockHandle.dtrState).toBe(true)
        expect(mockHandle.rtsState).toBe(true)

        handle.close().await()
        expect(handle.isOpen).toBe(false)

        var closedReadErr: SerialException? = null
        try {
            handle.read(8).await()
        } catch (e: SerialException) {
            closedReadErr = e
        }
        expect(closedReadErr?.errorName).toBe(SerialException.INVALID_STATE_ERROR)
    }

    it("rejects with SerialUnsupportedException when provider is unsupported", timeoutMs = 15_000L) {
        val manager = SerialPortManager(TestSerialPortProvider(isSupported = false))
        expect(manager.isSupported).toBe(false)

        var listErr: Throwable? = null
        try {
            manager.listPorts().await()
        } catch (e: Throwable) {
            listErr = e
        }
        expect(listErr is SerialUnsupportedException).toBe(true)
        expect(listErr is KNodeUnsupportedCapabilityException).toBe(true)

        var openErr: Throwable? = null
        try {
            manager.open("COM1").await()
        } catch (e: Throwable) {
            openErr = e
        }
        expect(openErr is SerialUnsupportedException).toBe(true)
    }

    it("exercises active platform SerialPortProvider capability and missing-port error contracts", timeoutMs = 15_000L) {
        val provider = createPlatformSerialPortProvider()
        expect(provider.backendId.isNotBlank()).toBe(true)
        if (!provider.isSupported) {
            var listErr: Throwable? = null
            try {
                provider.listPorts()
            } catch (e: Throwable) {
                listErr = e
            }
            expect(listErr is SerialUnsupportedException).toBe(true)
            expect(listErr is KNodeUnsupportedCapabilityException).toBe(true)
        } else {
            val ports = provider.listPorts()
            expect(ports.all { it.path.isNotBlank() }).toBe(true)

            var missingErr: SerialException? = null
            try {
                provider.open("KNODE_NON_EXISTENT_SERIAL_PORT_9999", SerialConfig())
            } catch (e: SerialException) {
                missingErr = e
            }
            expect(missingErr != null).toBe(true)
        }
        provider.dispose()
    }
}
