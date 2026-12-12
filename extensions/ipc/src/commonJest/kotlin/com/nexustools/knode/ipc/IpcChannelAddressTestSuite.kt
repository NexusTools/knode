package com.nexustools.knode.ipc

import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.jestSuite
import com.nexustools.knode.jest.dsl.expect

@JestSuite
val ipcChannelAddressSuite = jestSuite("IpcChannelAddress") {
    describe("endpoint resolution and configuration validation") {
        it("resolves deterministic knode named pipes on Windows and short unix sockets on POSIX") {
            val winA1 = IpcChannelAddress.resolveDesktopEndpoint(
                channelName = "ServiceWorker",
                runtimeDir = "C:\\Users\\Alice\\AppData\\Local\\App\\",
                osHint = "windows"
            )
            val winA2 = IpcChannelAddress.resolveDesktopEndpoint(
                channelName = "  serviceworker ",
                runtimeDir = "c:/users/alice/appdata/local/app",
                osHint = "win32"
            )
            val winOtherChannel = IpcChannelAddress.resolveDesktopEndpoint(
                channelName = "webview-gpu",
                runtimeDir = "C:\\Users\\Alice\\AppData\\Local\\App",
                osHint = "windows"
            )
            val winOtherDir = IpcChannelAddress.resolveDesktopEndpoint(
                channelName = "ServiceWorker",
                runtimeDir = "C:\\Users\\Alice\\AppData\\Local\\Other",
                osHint = "windows"
            )

            expect(winA1.transportKind).toBe(IpcChannelAddress.TRANSPORT_WINDOWS_NAMED_PIPE)
            expect(winA1.endpointAddress.startsWith("\\\\.\\pipe\\knode.")).toBe(true)
            expect(winA1).toEqual(winA2)
            expect(winA1).not.toEqual(winOtherChannel)
            expect(winA1).not.toEqual(winOtherDir)

            val linuxShort = IpcChannelAddress.resolveDesktopEndpoint(
                channelName = "renderer-1",
                runtimeDir = "/tmp/ipc-short",
                osHint = "linux"
            )
            expect(linuxShort.transportKind).toBe(IpcChannelAddress.TRANSPORT_UNIX_SOCKET)
            expect(linuxShort.endpointAddress.startsWith("/tmp/ipc-short/")).toBe(true)
            expect(linuxShort.endpointAddress.endsWith(".sock")).toBe(true)

            val longDir = "/tmp/" + "very-long-runtime-segment-".repeat(6) + "dir"
            expect(longDir.encodeToByteArray().size).toBeGreaterThan(120)
            val macosLong = IpcChannelAddress.resolveDesktopEndpoint(
                channelName = "renderer-1",
                runtimeDir = longDir,
                osHint = "macos"
            )
            expect(macosLong.transportKind).toBe(IpcChannelAddress.TRANSPORT_UNIX_SOCKET)
            expect(macosLong.endpointAddress.encodeToByteArray().size).toBeLessThanOrEqual(96)
            expect(macosLong.endpointAddress.endsWith(".sock")).toBe(true)
        }

        it("rejects out-of-bounds IpcConfig options") {
            val defaults = IpcConfig()
            expect(defaults.connectTimeoutMs).toBe(5_000)
            expect(defaults.maxPacketBytes).toBe(16 * 1024 * 1024)
            expect(defaults.pipeBufferSizeBytes).toBe(65_536)

            expect { IpcConfig(connectTimeoutMs = -1) }.toThrow()
            expect { IpcConfig(maxPacketBytes = 0) }.toThrow()
            expect { IpcConfig(pipeBufferSizeBytes = 0) }.toThrow()
        }
    }
}
