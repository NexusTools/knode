@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package com.nexustools.knode.jest.runner

import com.nexustools.knode.jest.mock.FakeTimersController
import com.nexustools.knode.loop.KNodeEventLoop
import kotlinx.cinterop.ByteVar
import kotlinx.cinterop.allocArray
import kotlinx.cinterop.convert
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.toKString
import kotlinx.coroutines.runBlocking
import platform.posix.fflush
import platform.posix.fprintf
import platform.posix.getenv
import platform.posix.stderr
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.native.concurrent.ThreadLocal
import kotlin.system.exitProcess

@ThreadLocal
private var activeNativeTestContext: Any? = null

internal actual object JestPlatformRuntime {
    actual fun runMainSuspend(block: suspend () -> Int, exitOnComplete: Boolean) {
        val code = runBlocking {
            block()
        }
        flushOutput()
        if (exitOnComplete) {
            exitProcess(code)
        }
    }

    actual fun readArgs(provided: Array<String>): List<String> = provided.toList()

    actual fun getEnv(name: String): String? = getenv(name)?.toKString()

    actual fun currentWorkingDirectory(): String = jestNativeCurrentWorkingDirectory()

    actual fun writeStdout(text: String) {
        print(text)
    }

    actual fun writeStderr(text: String) {
        fprintf(stderr, "%s", text)
    }

    actual fun flushOutput() {
        fflush(null)
    }

    actual fun supportsAnsiColors(): Boolean {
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

    actual fun getActiveTestContext(): Any? = activeNativeTestContext

    actual fun setActiveTestContext(context: Any?) {
        activeNativeTestContext = context
    }

    actual fun tryPatchGlobalFakeTimers(controller: FakeTimersController): (() -> Unit)? = null

    actual fun shouldDeferMainExecution(): Boolean = false
}
