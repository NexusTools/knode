package com.nexustools.knode.modules.path

import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.jestSuite

@JestSuite("JvmPath")
val jvmPathSuite = jestSuite("JvmPath") {
    describe("JvmPath") {
        it("selectJvmHostPathEngineDistinguishesWindowsAndPosix") {
            expect(selectJvmHostPathEngine("Windows 11")).toBe(Win32PathEngine)
            expect(selectJvmHostPathEngine("Mac OS X")).toBe(PosixPathEngine)
            expect(selectJvmHostPathEngine("Linux")).toBe(PosixPathEngine)
            expect(hostPathEngine === Win32PathEngine || hostPathEngine === PosixPathEngine).toBe(true)
        }
    }
}
