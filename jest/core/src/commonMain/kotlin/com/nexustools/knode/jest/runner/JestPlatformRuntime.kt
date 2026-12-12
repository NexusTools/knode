package com.nexustools.knode.jest.runner

import com.nexustools.knode.jest.mock.FakeTimersController
import com.nexustools.knode.loop.KNodeEventLoop
import kotlin.coroutines.CoroutineContext

/**
 * Internal per-platform runtime primitives for executing async suites, reading CLI args/env,
 * writing console/report output, propagating event loop context, and patching virtual clocks.
 */
internal expect object JestPlatformRuntime {
    fun runMainSuspend(block: suspend () -> Int, exitOnComplete: Boolean)
    fun readArgs(provided: Array<String>): List<String>
    fun getEnv(name: String): String?
    fun currentWorkingDirectory(): String
    fun writeStdout(text: String)
    fun writeStderr(text: String)
    fun flushOutput()
    fun supportsAnsiColors(): Boolean
    fun isIdentityEqual(a: Any?, b: Any?): Boolean
    fun createTestCoroutineContext(
        loopProvider: () -> KNodeEventLoop?,
        activeTestContext: Any? = null
    ): CoroutineContext
    fun getActiveTestContext(): Any?
    fun setActiveTestContext(context: Any?)
    fun tryPatchGlobalFakeTimers(controller: FakeTimersController): (() -> Unit)?
    fun shouldDeferMainExecution(): Boolean
}
