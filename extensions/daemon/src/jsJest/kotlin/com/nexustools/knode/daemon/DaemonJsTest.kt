package com.nexustools.knode.daemon

import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.JestSuiteNode
import com.nexustools.knode.jest.dsl.jestSuite
import com.nexustools.knode.nodejs.KNodeNodeJsRuntime
import com.nexustools.knode.web.KNodeWebRuntime

private fun isNodeJsEnv(): Boolean =
    js("typeof process !== 'undefined' && process != null && process.versions != null && process.versions.node != null") as Boolean

@JestSuite
val daemonJsSuite: JestSuiteNode = jestSuite("DaemonJsTest") {
    it("exercises NodeDaemonIpcTransport and DaemonHost on Node.js or fails fast on Browser", timeoutMs = 10_000L) {
        val nodeJs = isNodeJsEnv()
        verifyDaemonJsOrWasmTarget(nodeJs) {
            if (nodeJs) {
                KNodeNodeJsRuntime.install()
            } else {
                KNodeWebRuntime.install()
            }
        }
    }
}
