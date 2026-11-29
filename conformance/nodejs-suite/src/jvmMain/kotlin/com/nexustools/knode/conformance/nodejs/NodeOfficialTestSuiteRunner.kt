package com.nexustools.knode.conformance.nodejs

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import java.io.File
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/**
 * Executes upstream Node.js self-test scripts against the configured NJS + knode launcher
 * ([NodeSuiteConfig.njsNodeExecutable]), replicating `tools/test.py` mechanics:
 * - Parallel execution across worker coroutines with unique `TEST_SERIAL_ID`, `TEST_THREAD_ID`,
 *   and isolated `NODE_TEST_DIR`
 * - Strict 1-at-a-time execution for `sequential` and other serial suites
 * - `NODE_OPTIONS=""` clearing and removal of `NODE_PATH` / `NODE_REPL_EXTERNAL_MODULE`
 * - Upstream `// Flags: ...` forwarding (`_` -> `-`)
 * - Per-test process watchdog (60s normal, 240s `SLOW`) destroying process trees on timeout
 * - Golden-file output matching via [MessageTestVerifier] for `message/` and `pseudo-tty/`
 * - Honest `UPSTREAM_PLATFORM_SKIP` (only from upstream `.status` `SKIP` or `1..0 # Skipped:`/`# SKIP`)
 * - Explicit `ABI_EXTERNAL` tracking for Tier 3 C++/V8/N-API native ABI suites
 */
class NodeOfficialTestSuiteRunner(
    private val config: NodeSuiteConfig = NodeSuiteConfig()
) {
    private val serialCounter = AtomicInteger(0)
    private val skipRegex = Regex("""(?im)(?:^|\s)(?:1\.\.0\s+)?#\s*SKIP(?:PED)?[:\s]*(.*)""")

    fun discover(hostEnvironment: NodeHostEnvironment = NodeHostEnvironment.detectCurrent()): NodeTestDiscoveryResult =
        NodeTestDiscovery.discover(config.testRoot, hostEnvironment)

    fun runTests(
        tests: List<NodeDiscoveredTest>,
        hostEnvironment: NodeHostEnvironment = NodeHostEnvironment.detectCurrent(),
        overrideCommandBuilder: ((NodeDiscoveredTest) -> List<String>)? = null
    ): List<NodeTestExecutionResult> = runBlocking {
        config.tempRootDir.mkdirs()

        val abiTests = tests.filter { it.tier == NodeTestTier.TIER_3_ABI_EXTERNAL }
        val runnableTests = tests.filter { it.tier != NodeTestTier.TIER_3_ABI_EXTERNAL }
        val parallelTests = runnableTests.filter { it.parallel }
        val sequentialTests = runnableTests.filter { !it.parallel }

        val orderedResults = linkedMapOf<String, NodeTestExecutionResult>()

        for (abiTest in abiTests) {
            orderedResults[abiTest.id] = NodeTestExecutionResult(
                test = abiTest,
                outcome = NodeTestOutcomeKind.ABI_EXTERNAL,
                exitCode = null,
                durationMs = 0L,
                stdout = "",
                stderr = "",
                skipReason = "Tier 3 native C++/V8/N-API ABI suite (${abiTest.suite})"
            )
        }

        val workers = config.maxWorkers.coerceAtLeast(1)
        val semaphore = Semaphore(workers)
        val parallelResults = coroutineScope {
            parallelTests.mapIndexed { workerSlot, test ->
                async(Dispatchers.IO) {
                    semaphore.withPermit {
                        executeSingle(
                            test = test,
                            hostEnvironment = hostEnvironment,
                            threadId = (workerSlot % workers) + 1,
                            overrideCommandBuilder = overrideCommandBuilder
                        )
                    }
                }
            }.awaitAll()
        }
        for (res in parallelResults) {
            orderedResults[res.test.id] = res
        }

        for (test in sequentialTests) {
            val res = executeSingle(
                test = test,
                hostEnvironment = hostEnvironment,
                threadId = 0,
                overrideCommandBuilder = overrideCommandBuilder
            )
            orderedResults[test.id] = res
        }

        tests.map { orderedResults.getValue(it.id) }
    }

    fun executeSingle(
        test: NodeDiscoveredTest,
        hostEnvironment: NodeHostEnvironment = NodeHostEnvironment.detectCurrent(),
        threadId: Int = 0,
        overrideCommandBuilder: ((NodeDiscoveredTest) -> List<String>)? = null
    ): NodeTestExecutionResult {
        if (test.tier == NodeTestTier.TIER_3_ABI_EXTERNAL) {
            return NodeTestExecutionResult(
                test = test,
                outcome = NodeTestOutcomeKind.ABI_EXTERNAL,
                exitCode = null,
                durationMs = 0L,
                stdout = "",
                stderr = "",
                skipReason = "Tier 3 native C++/V8/N-API ABI suite (${test.suite})"
            )
        }

        // Upstream pseudo-tty/testcfg.py explicitly skips pseudo-tty on Windows because PTY is unavailable.
        if (test.suite == "pseudo-tty" && hostEnvironment.matchesSystem("win32")) {
            return NodeTestExecutionResult(
                test = test,
                outcome = NodeTestOutcomeKind.UPSTREAM_PLATFORM_SKIP,
                exitCode = null,
                durationMs = 0L,
                stdout = "",
                stderr = "",
                skipReason = "Upstream pseudo-tty/testcfg.py skips pseudo-tty on Windows"
            )
        }

        if (test.statusClassification.isSkip) {
            return NodeTestExecutionResult(
                test = test,
                outcome = NodeTestOutcomeKind.UPSTREAM_PLATFORM_SKIP,
                exitCode = null,
                durationMs = 0L,
                stdout = "",
                stderr = "",
                skipReason = "Upstream ${test.suite}.status marks SKIP for ${hostEnvironment.system}/${hostEnvironment.arch}"
            )
        }

        val serialId = serialCounter.incrementAndGet()
        val testTmpDir = File(config.tempRootDir, "worker-$serialId").apply { mkdirs() }
        val command = if (overrideCommandBuilder != null) {
            overrideCommandBuilder(test)
        } else {
            val scriptArgs = test.flags + test.scriptFile.absolutePath
            config.buildCommand(scriptArgs)
        }

        val timeoutMs = if (test.statusClassification.isSlow) config.slowTimeoutMs else config.normalTimeoutMs
        val startNs = System.nanoTime()

        return try {
            val pb = ProcessBuilder(command)
            pb.directory(config.testRoot.parentFile ?: config.testRoot)
            val env = pb.environment()
            env["NODE_OPTIONS"] = ""
            env.remove("NODE_PATH")
            env.remove("NODE_REPL_EXTERNAL_MODULE")
            env["TEST_SERIAL_ID"] = serialId.toString()
            env["TEST_THREAD_ID"] = threadId.toString()
            env["TEST_PARALLEL"] = if (test.parallel) "1" else "0"
            env["NODE_TEST_DIR"] = testTmpDir.absolutePath

            if (test.stdinFile != null && test.stdinFile.isFile) {
                pb.redirectInput(test.stdinFile)
            }

            val stdoutFile = File(testTmpDir, "_stdout.log")
            val stderrFile = File(testTmpDir, "_stderr.log")
            pb.redirectOutput(stdoutFile)
            pb.redirectError(stderrFile)

            val process = pb.start()
            val finished = process.waitFor(timeoutMs, TimeUnit.MILLISECONDS)
            if (!finished) {
                destroyProcessTree(process)
                val elapsedMs = (System.nanoTime() - startNs) / 1_000_000L
                val outText = readLogSafe(stdoutFile)
                val errText = readLogSafe(stderrFile)
                NodeTestExecutionResult(
                    test = test,
                    outcome = NodeTestOutcomeKind.TIMEOUT,
                    exitCode = null,
                    durationMs = elapsedMs,
                    stdout = outText,
                    stderr = errText,
                    failureMessage = "Timed out after ${timeoutMs}ms"
                )
            } else {
                val exitCode = process.exitValue()
                val elapsedMs = (System.nanoTime() - startNs) / 1_000_000L
                val outText = readLogSafe(stdoutFile)
                val errText = readLogSafe(stderrFile)
                classifyProcessResult(
                    test = test,
                    exitCode = exitCode,
                    elapsedMs = elapsedMs,
                    stdout = outText,
                    stderr = errText
                )
            }
        } finally {
            testTmpDir.deleteRecursively()
        }
    }

    private fun classifyProcessResult(
        test: NodeDiscoveredTest,
        exitCode: Int,
        elapsedMs: Long,
        stdout: String,
        stderr: String
    ): NodeTestExecutionResult {
        val combined = "$stdout\n$stderr"
        val skipMatch = if (exitCode == 0) skipRegex.find(combined) else null
        if (skipMatch != null) {
            val reason = skipMatch.groupValues[1].trim().ifEmpty { "Upstream common.skip()" }
            return NodeTestExecutionResult(
                test = test,
                outcome = NodeTestOutcomeKind.UPSTREAM_PLATFORM_SKIP,
                exitCode = exitCode,
                durationMs = elapsedMs,
                stdout = stdout,
                stderr = stderr,
                skipReason = reason
            )
        }

        if (test.expectedOutFile != null) {
            val msgResult = MessageTestVerifier.verify(
                scriptFile = test.scriptFile,
                expectedOutFile = test.expectedOutFile,
                stdout = stdout,
                stderr = stderr
            )
            val outcome = if (msgResult.matched) NodeTestOutcomeKind.PASS else NodeTestOutcomeKind.FAIL
            return NodeTestExecutionResult(
                test = test,
                outcome = outcome,
                exitCode = exitCode,
                durationMs = elapsedMs,
                stdout = stdout,
                stderr = stderr,
                failureMessage = if (msgResult.matched) null else msgResult.mismatchDetail
            )
        }

        if (test.isKnownIssue) {
            return if (exitCode != 0) {
                NodeTestExecutionResult(
                    test = test,
                    outcome = NodeTestOutcomeKind.EXPECTED_KNOWN_ISSUE,
                    exitCode = exitCode,
                    durationMs = elapsedMs,
                    stdout = stdout,
                    stderr = stderr
                )
            } else {
                NodeTestExecutionResult(
                    test = test,
                    outcome = NodeTestOutcomeKind.FAIL,
                    exitCode = exitCode,
                    durationMs = elapsedMs,
                    stdout = stdout,
                    stderr = stderr,
                    failureMessage = "known_issues test unexpectedly exited with 0"
                )
            }
        }

        val passedByExit = exitCode == 0
        if (passedByExit) {
            return NodeTestExecutionResult(
                test = test,
                outcome = NodeTestOutcomeKind.PASS,
                exitCode = exitCode,
                durationMs = elapsedMs,
                stdout = stdout,
                stderr = stderr
            )
        }

        if (test.statusClassification.allowsFail && !test.statusClassification.allowsPass) {
            return NodeTestExecutionResult(
                test = test,
                outcome = NodeTestOutcomeKind.EXPECTED_KNOWN_ISSUE,
                exitCode = exitCode,
                durationMs = elapsedMs,
                stdout = stdout,
                stderr = stderr
            )
        }

        return NodeTestExecutionResult(
            test = test,
            outcome = NodeTestOutcomeKind.FAIL,
            exitCode = exitCode,
            durationMs = elapsedMs,
            stdout = stdout,
            stderr = stderr,
            failureMessage = "Process exited with code $exitCode"
        )
    }

    private fun destroyProcessTree(process: Process) {
        process.descendants().forEach { child ->
            child.destroyForcibly()
        }
        process.destroyForcibly()
        process.waitFor(2_000L, TimeUnit.MILLISECONDS)
    }

    private fun readLogSafe(file: File): String =
        if (file.isFile) file.readText(Charsets.UTF_8) else ""
}
