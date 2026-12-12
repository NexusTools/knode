package com.nexustools.knode.modules.os

import com.nexustools.knode.desktop.windows.Win32DesktopRuntime
import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.jestSuite

@JestSuite("Win32Os")
val win32OsSuite = jestSuite("Win32Os") {
    describe("Win32Os") {
        it("win32QueriesRealAdaptersCpusMemoryAndPriority") {
            Win32DesktopRuntime.install()
            expect(KNodeOs.platform()).toBe("win32")
            expect(KNodeOs.type()).toBe("Windows_NT")
            expect(KNodeOs.eol).toBe("\r\n")
            expect(KNodeOs.devNull).toBe("\\\\.\\nul")
            val ifaces = KNodeOs.networkInterfaces()
            expect(ifaces.isNotEmpty()).toBe(true)
            val hasLoopback = ifaces.values.flatten().any { it.internal && (it.address == "127.0.0.1" || it.address == "::1") }
            expect(hasLoopback).toBe(true)
            val prio = KNodeOs.getPriority(0)
            expect(prio in -20..19).toBe(true)
            expect(KNodeOs.userInfo().username.isNotBlank()).toBe(true)
            expect(KNodeOs.userInfo().uid).toBe(-1)
        }
    }
}
