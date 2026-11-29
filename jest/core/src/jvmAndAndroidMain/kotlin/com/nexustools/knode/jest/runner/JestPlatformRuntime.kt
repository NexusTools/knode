package com.nexustools.knode.jest.runner

import com.nexustools.knode.jest.mock.FakeTimersController
import com.nexustools.knode.loop.KNodeEventLoop
import com.nexustools.knode.loop.KNodeLoopPlatformSupport
import kotlinx.coroutines.ThreadContextElement
import kotlinx.coroutines.runBlocking
import java.io.File
import kotlin.coroutines.CoroutineContext
import kotlin.system.exitProcess

internal actual object JestPlatformRuntime {
    private val activeTestContextLocal = ThreadLocal<Any?>()

    private class JestExecutionThreadContextElement(
        private val loopProvider: () -> KNodeEventLoop?,
        private val testContext: Any?
    ) : ThreadContextElement<Pair<KNodeEventLoop?, Any?>> {
        companion object Key : CoroutineContext.Key<JestExecutionThreadContextElement>

        override val key: CoroutineContext.Key<*> = Key

        override fun updateThreadContext(context: CoroutineContext): Pair<KNodeEventLoop?, Any?> {
            val prevLoop = KNodeLoopPlatformSupport.currentLoop()
            val prevCtx = activeTestContextLocal.get()
            val desiredLoop = loopProvider()
            if (desiredLoop != null) {
                KNodeLoopPlatformSupport.setCurrentLoop(desiredLoop)
            }
            if (testContext != null) {
                activeTestContextLocal.set(testContext)
            }
            return prevLoop to prevCtx
        }

        override fun restoreThreadContext(
            context: CoroutineContext,
            oldState: Pair<KNodeEventLoop?, Any?>
        ) {
            KNodeLoopPlatformSupport.setCurrentLoop(oldState.first)
            if (oldState.second == null) {
                activeTestContextLocal.remove()
            } else {
                activeTestContextLocal.set(oldState.second)
            }
        }
    }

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

    actual fun getEnv(name: String): String? = System.getenv(name)

    actual fun currentWorkingDirectory(): String = File(".").absoluteFile.normalize().path

    actual fun writeStdout(text: String) {
        System.out.print(text)
    }

    actual fun writeStderr(text: String) {
        System.err.print(text)
    }

    actual fun flushOutput() {
        System.out.flush()
        System.err.flush()
    }

    actual fun supportsAnsiColors(): Boolean {
        if (System.getenv("NO_COLOR") != null) return false
        val force = System.getenv("FORCE_COLOR")
        if (force != null && force != "0" && force != "false") return true
        if (!System.getenv("TEAMCITY_VERSION").isNullOrBlank()) return false
        return System.console() != null || !System.getenv("TERM").isNullOrBlank()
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
    ): CoroutineContext =
        JestExecutionThreadContextElement(loopProvider, activeTestContext)

    actual fun getActiveTestContext(): Any? = activeTestContextLocal.get()

    actual fun setActiveTestContext(context: Any?) {
        if (context == null) {
            activeTestContextLocal.remove()
        } else {
            activeTestContextLocal.set(context)
        }
    }

    actual fun tryPatchGlobalFakeTimers(controller: FakeTimersController): (() -> Unit)? = null
}
