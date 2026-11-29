package com.nexustools.knode.conformance

import com.nexustools.knode.KNode
import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.exception.KNodeUnsupportedCapabilityException
import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.jestSuite
import com.nexustools.knode.model.KNodeDgramSocketType
import com.nexustools.knode.runtime.KNodeModuleId
import com.nexustools.knode.runtime.KNodeModuleRegistry

@JestSuite("DgramConformance")
val dgramConformanceSpec = jestSuite("DgramConformance") {
    beforeEach {
        KNodeModuleRegistry.clear()
        ConformancePlatformSupport.installRuntime()
    }

    afterEach {
        KNodeModuleRegistry.clear()
    }

    describe("node:dgram edge cases mirrored from test-dgram-*.js") {
        it("binds UDP4 loopback sockets, sends/receives datagrams, and applies socket options") {
            val dgram = KNode.dgram
            expect(KNode.require(KNodeModuleId.DGRAM.specifier)).toBe(dgram)

            if (ConformancePlatformSupport.isBrowserSandbox) {
                expect {
                    dgram.createSocket(KNodeDgramSocketType.UDP4)
                }.toThrow(KNodeUnsupportedCapabilityException::class)
                return@it
            }

            val server = dgram.createSocket(KNodeDgramSocketType.UDP4)
            val client = dgram.createSocket(KNodeDgramSocketType.UDP4)
            var echoed = ""
            var remotePort = -1
            var remoteFamily = ""

            ConformanceLoopHelper.runCallbacks { _, finish ->
                server.onError { err -> finish(err) }
                client.onError { err -> finish(err) }

                server.onMessage { msg, rinfo ->
                    server.send(
                        KNodeBuffer.from("ack:${msg.toString()}"),
                        port = rinfo.port,
                        address = "127.0.0.1"
                    ).catchError { err ->
                        finish(err)
                        0
                    }
                }

                client.onMessage { msg, rinfo ->
                    echoed = msg.toString()
                    remotePort = rinfo.port
                    remoteFamily = rinfo.family
                    client.close().thenCompose { server.close() }
                        .then { finish(null) }
                        .catchError { err -> finish(err) }
                }

                server.bind(0, "127.0.0.1").thenCompose { bound ->
                    expect(bound.port).toBeGreaterThan(0)
                    client.setBroadcast(true)
                    client.setTTL(32)
                    client.send(KNodeBuffer.from("udp-hello"), port = bound.port, address = "127.0.0.1")
                }.catchError { err ->
                    finish(err)
                    0
                }
            }

            expect(echoed).toBe("ack:udp-hello")
            expect(remotePort).toBeGreaterThan(0)
            expect(remoteFamily).toContain("IPv4")
        }
    }
}
