package com.nexustools.knode.modules.os

import com.nexustools.knode.apple.AppleRuntime
import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.jestSuite

@JestSuite("AppleOs")
val appleOsSuite = jestSuite("AppleOs") {
    describe("AppleOs") {
        it("appleQueriesRealInterfacesCpusUserInfoAndPriority") {
            AppleRuntime.install()
            val cpus = KNodeOs.cpus()
            expect(cpus.isNotEmpty()).toBe(true)
            val firstCpu = cpus.first()
            expect(firstCpu.speed >= 0).toBe(true)
            val totalTicks = firstCpu.times.user + firstCpu.times.sys + firstCpu.times.idle + firstCpu.times.nice
            expect(totalTicks > 0L).toBe(true)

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
