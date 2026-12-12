package com.nexustools.knode.ipc

import com.nexustools.knode.codecs.BinaryValue
import com.nexustools.knode.exception.KNodeUnsupportedCapabilityException
import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.jestSuite
import com.nexustools.knode.jest.dsl.expect

@JestSuite
val nodeJsIpcSuite = jestSuite("NodeJsIpc") {
    describe("JS/Wasm IPC transport") {
        it("round-trips async packets when Node.js net is registered or fails fast on browser") {
            if (!IpcExtension.isSupported) {
                var clientRejectedWithUnsupported = false
                try {
                    IpcClient.connectAsync(
                        IpcChannelAddress(
                            transportKind = IpcChannelAddress.TRANSPORT_UNIX_SOCKET,
                            endpointAddress = "/tmp/knode-browser-unsupported.sock"
                        ),
                        timeoutMs = 200
                    )
                } catch (err: KNodeUnsupportedCapabilityException) {
                    clientRejectedWithUnsupported = err.message != null
                }
                expect(clientRejectedWithUnsupported).toBe(true)

                val server = IpcServer()
                var serverRejectedWithUnsupported = false
                try {
                    server.bindAsync("browser-unsupported") {}
                } catch (err: KNodeUnsupportedCapabilityException) {
                    serverRejectedWithUnsupported = err.message != null
                }
                expect(serverRejectedWithUnsupported).toBe(true)
                return@it
            }

            val server = IpcServer()
            val addr = server.bindAsync(channelName = "knode-nodejs-ipc-test") { conn ->
                conn.onPacket { pkt ->
                    conn.sendPacket(
                        IpcPacket(
                            id = pkt.id + 1L,
                            type = "node-ack",
                            channel = pkt.channel,
                            payload = pkt.payload,
                            replyToId = pkt.id
                        )
                    )
                }
            }

            expect(server.isRunning).toBe(true)
            val client = IpcClient.connectAsync(addr, timeoutMs = 4_000)
            expect(client).toBeNotNull()
            try {
                val payload = BinaryValue.ofString("hello-from-nodejs-ipc")
                val reply = client!!.requestPacketAsync(
                    IpcPacket(id = 42L, type = "ping", channel = "main", payload = payload),
                    timeoutMs = 4_000
                )
                expect(reply).toBeNotNull()
                expect(reply!!.replyToId).toBe(42L)
                expect(reply.payload.asString()).toBe("hello-from-nodejs-ipc")
            } finally {
                client?.closeAsync()
                server.closeAsync()
            }
        }
    }
}
