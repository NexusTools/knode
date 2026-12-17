package com.nexustools.knode.modules.os

import com.nexustools.knode.desktop.linux.LinuxDesktopRuntime
import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.jestSuite

@JestSuite("LinuxOs")
val linuxOsSuite = jestSuite("LinuxOs") {
    describe("LinuxOs") {
        it("linuxQueriesRealInterfacesCpusUserInfoAndPriority") {
            LinuxDesktopRuntime.install()
            val cpus = KNodeOs.cpus()
            expect(cpus.isNotEmpty()).toBe(true)
            val ifaces = KNodeOs.networkInterfaces()
            expect(ifaces.isNotEmpty()).toBe(true)
            val hasLoopback = ifaces.values.flatten().any {
                it.internal && (it.address == "127.0.0.1" || it.address == "::1")
            }
            expect(hasLoopback).toBe(true)

            val user = KNodeOs.userInfo()
            expect(user.username.isNotBlank()).toBe(true)
            expect(user.homedir.isNotBlank()).toBe(true)

            val prio = KNodeOs.getPriority(0)
            expect(prio in -20..19).toBe(true)
        }
    }
}
