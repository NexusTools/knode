package com.nexustools.knode.jest.runner

import com.nexustools.knode.jest.mock.FakeTimersController
import com.nexustools.knode.loop.KNodeEventLoop
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.EmptyCoroutineContext

internal actual object JestPlatformRuntime {
    private var activeJsTestContext: Any? = null
    actual fun runMainSuspend(block: suspend () -> Int, exitOnComplete: Boolean) {
        CoroutineScope(Dispatchers.Default).launch {
            var code = 1
            try {
                code = block()
            } catch (t: Throwable) {
                writeStderr((t.message ?: t.toString()) + "\n")
                code = 1
            } finally {
                flushOutput()
                if (exitOnComplete) {
                    if (JestJsPlatformBridge.isNodeJs()) {
                        JestJsPlatformBridge.setNodeExitCode(code)
                    } else {
                        JestJsPlatformBridge.notifyBrowserComplete(code)
                    }
                }
            }
        }
    }

    actual fun readArgs(provided: Array<String>): List<String> {
        if (provided.isNotEmpty()) return provided.toList()
        return if (JestJsPlatformBridge.isNodeJs()) {
            JestJsPlatformBridge.readNodeArgs()
        } else {
            JestJsPlatformBridge.readBrowserArgs()
        }
    }

    actual fun getEnv(name: String): String? = JestJsPlatformBridge.getEnv(name)

    actual fun currentWorkingDirectory(): String = JestJsPlatformBridge.cwd()

    actual fun writeStdout(text: String) {
        JestJsPlatformBridge.writeStdout(text)
    }

    actual fun writeStderr(text: String) {
        JestJsPlatformBridge.writeStderr(text)
    }

    actual fun flushOutput() {
        JestJsPlatformBridge.flushOutput()
    }

    actual fun supportsAnsiColors(): Boolean {
        if (!JestJsPlatformBridge.isNodeJs()) return false
        if (getEnv("NO_COLOR") != null) return false
        val force = getEnv("FORCE_COLOR")
        if (force != null && force != "0" && force != "false") return true
        if (!getEnv("TEAMCITY_VERSION").isNullOrBlank()) return false
        val term = getEnv("TERM")
        return !term.isNullOrBlank() && term != "dumb"
    }

    actual fun isIdentityEqual(a: Any?, b: Any?): Boolean {
        if (a == null || b == null) return a == null && b == null
        if (a is Double && b is Double) {
            if (a.isNaN() && b.isNaN()) return true
            if (a == 0.0 && b == 0.0) return (1.0 / a) == (1.0 / b)
            return a == b
        }
        if (a is Float && b is Float) {
            if (a.isNaN() && b.isNaN()) return true
            if (a == 0.0f && b == 0.0f) return (1.0f / a) == (1.0f / b)
            return a == b
        }
        if (a is String && b is String) return a == b
        if (a is Boolean && b is Boolean) return a == b
        if (a is Char && b is Char) return a == b
        if (a is Byte && b is Byte) return a == b
        if (a is Short && b is Short) return a == b
        if (a is Int && b is Int) return a == b
        if (a is Long && b is Long) return a == b
        if (a is UByte && b is UByte) return a == b
        if (a is UShort && b is UShort) return a == b
        if (a is UInt && b is UInt) return a == b
        if (a is ULong && b is ULong) return a == b
        return a === b
    }

    actual fun createTestCoroutineContext(
        loopProvider: () -> KNodeEventLoop?,
        activeTestContext: Any?
    ): CoroutineContext = EmptyCoroutineContext

    actual fun getActiveTestContext(): Any? = activeJsTestContext

    actual fun setActiveTestContext(context: Any?) {
        activeJsTestContext = context
    }

    actual fun tryPatchGlobalFakeTimers(controller: FakeTimersController): (() -> Unit)? =
        JestJsPlatformBridge.patchGlobalClocks(
            nowMsFn = { controller.now().toDouble() },
            perfNowFn = { controller.performanceNow() }
        )

    actual fun shouldDeferMainExecution(): Boolean = JestJsPlatformBridge.shouldDeferMainExecution()
}
