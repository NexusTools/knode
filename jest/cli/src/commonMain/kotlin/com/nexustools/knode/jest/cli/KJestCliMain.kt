package com.nexustools.knode.jest.cli

import com.nexustools.knode.KNode
import com.nexustools.knode.exception.KNodeUnsupportedCapabilityException
import com.nexustools.knode.jest.dsl.JestSuiteNode
import com.nexustools.knode.jest.dsl.JestSuiteRegistry
import com.nexustools.knode.jest.runner.JestPlatformRuntime
import com.nexustools.knode.jest.runner.JestRunReport
import com.nexustools.knode.jest.runner.JestRunnerEngine
import com.nexustools.knode.model.KNodeFsWatchOptions
import com.nexustools.knode.runtime.KNodeModuleId
import com.nexustools.knode.runtime.KNodeModuleRegistry
import com.nexustools.knode.runtime.KNodeProcess
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay

/**
 * Standalone CLI runner executing registered or supplied [JestSuiteNode]s with CLI flags.
 */
object KJestCliMain {
    const val VERSION: String = "0.1.0"

    suspend fun execute(
        options: KJestCliOptions,
        suites: List<JestSuiteNode> = JestSuiteRegistry.all(),
        writer: (String) -> Unit = { JestPlatformRuntime.writeStdout(it) }
    ): JestRunReport? {
        if (options.showHelp) {
            writer(KJestCliOptionsParser.helpText() + "\n")
            return null
        }
        if (options.showVersion) {
            writer("kjest v$VERSION\n")
            return null
        }
        if (options.listTests) {
            val names = collectTestNames(suites, options)
            for (name in names) {
                writer("$name\n")
            }
            return null
        }
        val reporters = JestRunnerEngine.buildReporters(options.config)
        return JestRunnerEngine.runSuites(
            suites = suites,
            config = options.config,
            reporters = reporters
        )
    }

    fun run(
        args: Array<String> = emptyArray(),
        suites: List<JestSuiteNode> = JestSuiteRegistry.all(),
        exitOnComplete: Boolean = true
    ) {
        val resolvedArgs = JestPlatformRuntime.readArgs(args)
        val options = KJestCliOptionsParser.parse(resolvedArgs)
        JestPlatformRuntime.runMainSuspend(
            block = {
                if (options.watch && !options.showHelp && !options.showVersion && !options.listTests) {
                    runWatchLoop(options, suites)
                } else {
                    val report = execute(options, suites)
                    if (report == null) 0 else resolveExitCode(report, options)
                }
            },
            exitOnComplete = exitOnComplete
        )
    }

    internal suspend fun runWatchLoop(
        options: KJestCliOptions,
        suites: List<JestSuiteNode> = JestSuiteRegistry.all()
    ): Int {
        if (!KNodeModuleRegistry.isRegistered(KNodeModuleId.FS)) {
            throw KNodeUnsupportedCapabilityException(
                capability = "kjest --watch",
                message = "kjest --watch requires an installed KNode filesystem runtime (use Gradle continuous build '-t' for source recompilation)"
            )
        }
        val watchRoot = KNodeProcess.cwd().ifBlank { "." }
        val changeSignals = Channel<Unit>(Channel.CONFLATED)
        val watcher = KNode.fs.watch(
            filename = watchRoot,
            options = KNodeFsWatchOptions(recursive = true)
        ) {
            changeSignals.trySend(Unit)
        }
        val errorDisp = watcher.onError { err ->
            JestPlatformRuntime.writeStderr("kjest watch error: ${err.message ?: err}\n")
        }
        var lastCode = 0
        try {
            val first = execute(options, suites)
            if (first != null) {
                lastCode = resolveExitCode(first, options)
            }
            for (signal in changeSignals) {
                delay(150L)
                while (changeSignals.tryReceive().isSuccess) {
                    // Coalesce burst filesystem notifications within the debounce window.
                }
                val report = execute(options, suites)
                if (report != null) {
                    lastCode = resolveExitCode(report, options)
                }
            }
        } finally {
            errorDisp.dispose()
            watcher.dispose()
            changeSignals.close()
        }
        return lastCode
    }

    internal fun resolveExitCode(report: JestRunReport, options: KJestCliOptions): Int {
        if (!report.allPassed) return 1
        if (report.totalCount == 0 && !options.passWithNoTests && options.config.testPathPattern != null) {
            JestPlatformRuntime.writeStderr(
                "No tests found matching pattern: ${options.config.testPathPattern}\n"
            )
            return 1
        }
        return 0
    }

    private fun collectTestNames(suites: List<JestSuiteNode>, options: KJestCliOptions): List<String> {
        val pathRegex = options.config.testPathPattern?.let { Regex(it) }
        val nameRegex = options.config.testNamePattern?.let { Regex(it) }
        val out = mutableListOf<String>()

        fun visit(node: JestSuiteNode) {
            for (test in node.tests) {
                if (nameRegex == null || nameRegex.containsMatchIn(test.fullName)) {
                    out.add(test.fullName)
                }
            }
            for (child in node.children) {
                visit(child)
            }
        }

        for (suite in suites) {
            val pathTarget = suite.resolveFilePath() ?: suite.name
            if (pathRegex == null || pathRegex.containsMatchIn(pathTarget) || pathRegex.containsMatchIn(suite.name)) {
                visit(suite)
            }
        }
        return out
    }
}

fun main(args: Array<String>) {
    KJestCliMain.run(args)
}
