package com.nexustools.knode.ipc

import com.nexustools.knode.codecs.BinaryValue
import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.expect
import com.nexustools.knode.jest.dsl.jestSuite

@JestSuite
val ipcPass2ClosureSuite = jestSuite("IpcPass2Closure") {
    it("covers IpcChannelAddress desktop endpoint resolution across OS hints, oversized dirs, and blank defaults") {
        val winAddr = IpcChannelAddress.resolveDesktopEndpoint(
            channelName = "  My Channel  ",
            runtimeDir = "/custom/runtime/",
            osHint = "mingw",
            namespacePrefix = "app"
        )
        expect(winAddr.transportKind).toBe(IpcChannelAddress.TRANSPORT_WINDOWS_NAMED_PIPE)
        expect(winAddr.endpointAddress.startsWith("\\\\.\\pipe\\app.")).toBe(true)

        val macAddr = IpcChannelAddress.resolveDesktopEndpoint(
            channelName = "",
            runtimeDir = "/tmp",
            osHint = "darwin",
            namespacePrefix = ""
        )
        expect(macAddr.transportKind).toBe(IpcChannelAddress.TRANSPORT_UNIX_SOCKET)
        expect(macAddr.endpointAddress.startsWith("/tmp/default-")).toBe(true)

        val oversizedDir = "/very/long/directory/path/" + "segment/".repeat(20)
        val fallbackAddr = IpcChannelAddress.resolveDesktopEndpoint(
            channelName = "over",
            runtimeDir = oversizedDir,
            osHint = "linux"
        )
        expect(fallbackAddr.transportKind).toBe(IpcChannelAddress.TRANSPORT_UNIX_SOCKET)
        expect(fallbackAddr.endpointAddress.encodeToByteArray().size <= 96).toBe(true)

        val unknownHintAddr = IpcChannelAddress.resolveDesktopEndpoint("ch", osHint = "solaris")
        expect(unknownHintAddr.endpointAddress.isNotBlank()).toBe(true)
    }

    it("covers IpcPacket codec & IpcPacketFramer error guards across malformed inputs") {
        expect { IpcPacket.CODEC.decode(BinaryValue.Null) }.toThrow(IpcException::class)
        expect(IpcPacket.fromBinaryValue(BinaryValue.Null)).toBeNull()
        expect(IpcPacket.fromBinaryValue(BinaryValue.ofObject(emptyMap()))).toBeNull()
        expect(IpcPacket.fromBinaryValue(BinaryValue.ofObject(mapOf("type" to BinaryValue.ofInt32(1))))).toBeNull()

        val partial = IpcPacket.fromBinaryValue(
            BinaryValue.ofMap(
                linkedMapOf(
                    "type" to BinaryValue.ofString("evt"),
                    "replyToId" to BinaryValue.ofString("not-num"),
                    "error" to BinaryValue.ofString("oops"),
                    "headers" to BinaryValue.ofMap(linkedMapOf("ok" to BinaryValue.ofString("1"), "skip" to BinaryValue.Null))
                )
            )
        )!!
        expect(partial.type).toBe("evt")
        expect(partial.replyToId).toBeNull()
        expect(partial.error).toBe("oops")
        expect(partial.headers).toEqual(mapOf("ok" to "1"))

        val nonMapHeaders = IpcPacket.fromBinaryValue(
            BinaryValue.ofObject(
                linkedMapOf(
                    "type" to BinaryValue.ofString("t"),
                    "headers" to BinaryValue.ofInt32(9)
                )
            )
        )!!
        expect(nonMapHeaders.headers).toEqual(emptyMap<String, String>())

        expect { IpcPacketFramer.encodeFrame(byteArrayOf(1), maxBytes = 0) }.toThrow(IpcException::class)
        expect { IpcPacketFramer.encodeFrame(ByteArray(0), maxBytes = 10) }.toThrow(IpcException::class)
        expect { IpcPacketFramer.encodeFrame(byteArrayOf(1, 2, 3), maxBytes = 2) }.toThrow(IpcException::class)
        expect(IpcPacketFramer.decodePacket(ByteArray(0))).toBeNull()
        expect(IpcPacketFramer.decodePacket(byteArrayOf(1, 2, 3), maxBytes = 2)).toBeNull()
        expect { IpcPacketFramer.writeIntBE(ByteArray(2), 0, 1) }.toThrow(IpcException::class)
        expect { IpcPacketFramer.readIntBE(ByteArray(2), 0) }.toThrow(IpcException::class)
    }
}
