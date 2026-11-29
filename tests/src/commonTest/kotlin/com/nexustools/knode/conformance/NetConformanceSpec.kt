package com.nexustools.knode.conformance

import com.nexustools.knode.KNode
import com.nexustools.knode.buffer.KNodeBufferEncoding
import com.nexustools.knode.exception.KNodeUnsupportedCapabilityException
import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.jestSuite
import com.nexustools.knode.model.KNodeNetConnectOptions
import com.nexustools.knode.model.KNodeNetListenOptions
import com.nexustools.knode.runtime.KNodeModuleId
import com.nexustools.knode.runtime.KNodeModuleRegistry

@JestSuite("NetConformance")
val netConformanceSpec = jestSuite("NetConformance") {
    beforeEach {
        KNodeModuleRegistry.clear()
        ConformancePlatformSupport.installRuntime()
    }

    afterEach {
        KNodeModuleRegistry.clear()
    }

    describe("node:net edge cases mirrored from test-net-*.js") {
        it("validates IPv4/IPv6 addresses via isIP, isIPv4, and isIPv6") {
            val net = KNode.net
            expect(KNode.require(KNodeModuleId.NET.specifier)).toBe(net)

            expect(net.isIP("127.0.0.1")).toBe(4)
            expect(net.isIP("0.0.0.0")).toBe(4)
            expect(net.isIP("::1")).toBe(6)
            expect(net.isIP("2001:db8::1")).toBe(6)
            expect(net.isIP("127.0.0.256")).toBe(0)
            expect(net.isIP("not-an-ip")).toBe(0)
            expect(net.isIPv4("10.0.0.1")).toBe(true)
            expect(net.isIPv4("::1")).toBe(false)
            expect(net.isIPv6("fe80::1")).toBe(true)
            expect(net.isIPv6("10.0.0.1")).toBe(false)
        }

        it("echoes payloads over loopback TCP server/client with noDelay and graceful close") {
            val net = KNode.net
            if (ConformancePlatformSupport.isBrowserSandbox) {
                expect { net.createServer() }.toThrow(KNodeUnsupportedCapabilityException::class)
                return@it
            }

            var echoed = ""
            val server = net.createServer { conn ->
                conn.onData { buf ->
                    conn.write("tcp:${buf.toString()}")
                    conn.end()
                }
            }

            ConformanceLoopHelper.runCallbacks { _, finish ->
                server.onError { err ->
                    server.close()
                    finish(err)
                }
                server.onListening {
                    val bound = server.address()!!
                    expect(bound.port).toBeGreaterThan(0)
                    val client = net.connect(KNodeNetConnectOptions(port = bound.port, host = "127.0.0.1"))
                    client.onError { err ->
                        server.close()
                        finish(err)
                    }
                    client.onConnect {
                        client.setNoDelay(true)
                        client.write("ping", KNodeBufferEncoding.UTF8)
                    }
                    client.onData { chunk ->
                        echoed += chunk.toString()
                    }
                    client.onEnd {
                        server.close()
                            .then { finish(null) }
                            .catchError { finish(it) }
                    }
                }
                server.listen(KNodeNetListenOptions(port = 0, host = "127.0.0.1"))
            }

            expect(echoed).toBe("tcp:ping")
        }
    }
}
