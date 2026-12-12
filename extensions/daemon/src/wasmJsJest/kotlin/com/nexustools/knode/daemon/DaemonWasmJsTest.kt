package com.nexustools.knode.daemon

import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.JestSuiteNode
import com.nexustools.knode.jest.dsl.jestSuite
import com.nexustools.knode.nodejs.KNodeNodeJsRuntime
import com.nexustools.knode.web.KNodeWebRuntime
import kotlin.JsFun
import kotlin.js.ExperimentalWasmJsInterop

@OptIn(ExperimentalWasmJsInterop::class)
@JsFun("() => typeof process !== 'undefined' && process != null && process.versions != null && process.versions.node != null")
private external fun isWasmNodeJsEnv(): Boolean

@JestSuite
val daemonWasmJsSuite: JestSuiteNode = jestSuite("DaemonWasmJsTest") {
    it("exercises NodeDaemonIpcTransport and DaemonHost on Node.js or fails fast on Browser", timeoutMs = 10_000L) {
        val nodeJs = isWasmNodeJsEnv()
        verifyDaemonJsOrWasmTarget(nodeJs) {
            if (nodeJs) {
                KNodeNodeJsRuntime.install()
            } else {
                KNodeWebRuntime.install()
            }
        }
    }
}
