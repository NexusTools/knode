package com.nexustools.knode.jest.runner

import com.nexustools.knode.events.KNodeAbortController
import com.nexustools.knode.exception.KNodeException
import com.nexustools.knode.jest.dsl.JestLifecycleHook
import com.nexustools.knode.jest.dsl.JestLifecyclePhase
import com.nexustools.knode.jest.dsl.JestSuiteNode
import com.nexustools.knode.jest.dsl.JestSuiteRegistry
import com.nexustools.knode.jest.dsl.JestTestCase
import com.nexustools.knode.jest.dsl.JestTestContext
import com.nexustools.knode.jest.dsl.JestTestModifier
import com.nexustools.knode.jest.expect.AssertionFailureError
import com.nexustools.knode.jest.expect.ExpectFactory
import com.nexustools.knode.jest.mock.JestController
import com.nexustools.knode.jest.reporter.JestConsoleReporter
import com.nexustools.knode.jest.reporter.JestHtmlReporter
import com.nexustools.knode.jest.reporter.JestJsonReporter
import com.nexustools.knode.jest.reporter.JestJUnitXmlReporter
import com.nexustools.knode.jest.reporter.JestReporter
import com.nexustools.knode.jest.reporter.JestTeamCityReporter
import com.nexustools.knode.jest.snapshot.SnapshotManager
import com.nexustools.knode.loop.KNodeEventLoop
import com.nexustools.knode.promise.KNodePromise
import com.nexustools.knode.runtime.KNodePlatformLock
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlin.random.Random

/**
 * Core Jest execution engine coordinating suite traversal, `.only`/`.skip`/`.todo`/`.failing`
 * filtering, `--bail`, `--testNamePattern`, `--testPathPattern`, lifecycle hooks, concurrent
 * execution batches, timeouts, retries, `assertions(n)` validation, unhandled rejection
 * detection, and reporters.
 */
class JestRunnerEngine(
    val config: JestRunConfig = JestRunConfig(),
    val reporters: List<JestReporter> = listOf(JestConsoleReporter(config)),
    val environments: List<JestEnvironment> = emptyList(),
    val jestController: JestController = JestController(),
    val expectFactory: ExpectFactory = ExpectFactory(
        jestController = jestController,
        colorsProvider = { config.colors }
    )
) {
    private val clockHook = KNodeEventLoop.default.hook
    private val stateLock = KNodePlatformLock()

    private fun activeEnvironments(): List<JestEnvironment> {
        val global = JestEnvironmentRegistry.all()
        if (global.isEmpty()) return environments
        if (environments.isEmpty()) return global
        return (environments + global).distinct()
    }

    suspend fun run(suites: List<JestSuiteNode> = JestSuiteRegistry.all()): JestRunReport {
        val startMs = clockHook.currentTimeMillis()
        val startNanos = clockHook.monotonicNanos()
        val pathRegex = config.testPathPattern?.let { Regex(it) }
        val nameRegex = config.testNamePattern?.let { Regex(it) }

        val candidateSuites = suites.filter { suite ->
            if (pathRegex == null) {
                true
            } else {
                val targetStr = suite.resolveFilePath() ?: suite.name
                pathRegex.containsMatchIn(targetStr) || pathRegex.containsMatchIn(suite.name)
            }
        }
        val orderedSuites = if (config.randomize) {
            val rng = Random(config.seed ?: startMs)
            candidateSuites.shuffled(rng)
        } else {
            candidateSuites
        }

        val hasGlobalOnly = orderedSuites.any { it.hasAnyOnly() }
        val totalTests = orderedSuites.sumOf { it.countTests() }
        val snapshotManager = SnapshotManager(
            updateSnapshots = config.updateSnapshots,
            snapshotDir = config.snapshotDir,
            colors = config.colors,
            initialSerializers = expectFactory.snapshotSerializers()
        )

        notifyRunStart(orderedSuites.size, totalTests)

        val allOutcomes = mutableListOf<JestTestOutcome>()
        var failureCount = 0
        var bailedOut = false
        val concurrencyLimit = if (config.runInBand) 1 else config.maxWorkers.coerceAtLeast(1)
        val concurrencySemaphore = Semaphore(concurrencyLimit)

        for (rootSuite in orderedSuites) {
            jestController.resetRunnerOverrides()
            notifySuiteStart(rootSuite)
            val suiteEnvs = activeEnvironments()
            val suiteOutcomes = mutableListOf<JestTestOutcome>()
            try {
                for (env in suiteEnvs) {
                    env.setupSuite(rootSuite)
                }
                executeSuiteNode(
                    node = rootSuite,
                    rootSuiteName = rootSuite.name,
                    inheritedOnly = false,
                    inheritedSkip = rootSuite.modifier == JestTestModifier.SKIP,
                    hasGlobalOnly = hasGlobalOnly,
                    ancestorBeforeEach = emptyList(),
                    ancestorAfterEach = emptyList(),
                    beforeAllFailure = null,
                    nameRegex = nameRegex,
                    snapshotManager = snapshotManager,
                    concurrencySemaphore = concurrencySemaphore,
                    suiteOutcomes = suiteOutcomes,
                    failureCountProvider = { failureCount },
                    onTestFailed = {
                        failureCount++
                        if (config.isBailEnabled && failureCount >= config.bail) {
                            bailedOut = true
                        }
                    },
                    isBailed = { bailedOut }
                )
            } finally {
                for (env in suiteEnvs.asReversed()) {
                    env.teardownSuite(rootSuite)
                }
                jestController.fakeTimers.useRealTimers()
            }
            allOutcomes.addAll(suiteOutcomes)
            notifySuiteComplete(rootSuite, suiteOutcomes)
            if (bailedOut) break
        }

        val elapsedMs = (clockHook.monotonicNanos() - startNanos).coerceAtLeast(0L).toDouble() / 1_000_000.0
        val report = JestRunReport(
            outcomes = allOutcomes,
            durationMs = elapsedMs,
            startTimeMs = startMs,
            snapshotsAdded = snapshotManager.addedCount,
            snapshotsUpdated = snapshotManager.updatedCount,
            snapshotsMatched = snapshotManager.matchedCount,
            snapshotsFailed = snapshotManager.failedCount,
            bailedOut = bailedOut
        )
        notifyRunComplete(report)
        return report
    }

    private suspend fun executeSuiteNode(
        node: JestSuiteNode,
        rootSuiteName: String,
        inheritedOnly: Boolean,
        inheritedSkip: Boolean,
        hasGlobalOnly: Boolean,
        ancestorBeforeEach: List<JestLifecycleHook>,
        ancestorAfterEach: List<JestLifecycleHook>,
        beforeAllFailure: Throwable?,
        nameRegex: Regex?,
        snapshotManager: SnapshotManager,
        concurrencySemaphore: Semaphore,
        suiteOutcomes: MutableList<JestTestOutcome>,
        failureCountProvider: () -> Int,
        onTestFailed: () -> Unit,
        isBailed: () -> Boolean
    ) {
        val nodeOnly = inheritedOnly || node.modifier == JestTestModifier.ONLY
        val nodeSkipped = inheritedSkip || node.modifier == JestTestModifier.SKIP

        val nodeBeforeAll = node.hooks.filter { it.phase == JestLifecyclePhase.BEFORE_ALL }
        val nodeAfterAll = node.hooks.filter { it.phase == JestLifecyclePhase.AFTER_ALL }
        val nodeBeforeEach = ancestorBeforeEach + node.hooks.filter { it.phase == JestLifecyclePhase.BEFORE_EACH }
        val nodeAfterEach = node.hooks.filter { it.phase == JestLifecyclePhase.AFTER_EACH } + ancestorAfterEach

        val hasRunnableTests = hasAnyActiveRunnableTest(node, nodeOnly, nodeSkipped, hasGlobalOnly, nameRegex)
        var effectiveBeforeAllErr = beforeAllFailure

        if (hasRunnableTests && effectiveBeforeAllErr == null && !isBailed()) {
            for (hook in nodeBeforeAll) {
                try {
                    runHookWithTimeout(hook, "beforeAll")
                } catch (t: Throwable) {
                    effectiveBeforeAllErr = t
                    break
                }
            }
        }

        try {
            val testsInOrder = if (config.randomize) {
                node.tests.shuffled(Random(config.seed ?: clockHook.currentTimeMillis()))
            } else {
                node.tests
            }

            var index = 0
            while (index < testsInOrder.size) {
                val current = testsInOrder[index]
                if (current.concurrent && !config.runInBand) {
                    val batch = mutableListOf<JestTestCase>()
                    while (index < testsInOrder.size && testsInOrder[index].concurrent) {
                        batch.add(testsInOrder[index])
                        index++
                    }
                    val batchOutcomes = coroutineScope {
                        batch.map { test ->
                            async {
                                concurrencySemaphore.withPermit {
                                    executeSingleTest(
                                        node = node,
                                        rootSuiteName = rootSuiteName,
                                        test = test,
                                        nodeOnly = nodeOnly,
                                        nodeSkipped = nodeSkipped,
                                        hasGlobalOnly = hasGlobalOnly,
                                        beforeEachHooks = nodeBeforeEach,
                                        afterEachHooks = nodeAfterEach,
                                        beforeAllFailure = effectiveBeforeAllErr,
                                        nameRegex = nameRegex,
                                        snapshotManager = snapshotManager,
                                        isBailed = isBailed
                                    )
                                }
                            }
                        }.awaitAll()
                    }
                    for (outcome in batchOutcomes) {
                        suiteOutcomes.add(outcome)
                        if (outcome.status == JestTestStatus.FAILED) {
                            onTestFailed()
                        }
                    }
                } else {
                    val outcome = executeSingleTest(
                        node = node,
                        rootSuiteName = rootSuiteName,
                        test = current,
                        nodeOnly = nodeOnly,
                        nodeSkipped = nodeSkipped,
                        hasGlobalOnly = hasGlobalOnly,
                        beforeEachHooks = nodeBeforeEach,
                        afterEachHooks = nodeAfterEach,
                        beforeAllFailure = effectiveBeforeAllErr,
                        nameRegex = nameRegex,
                        snapshotManager = snapshotManager,
                        isBailed = isBailed
                    )
                    suiteOutcomes.add(outcome)
                    if (outcome.status == JestTestStatus.FAILED) {
                        onTestFailed()
                    }
                    index++
                }
            }

            val childrenInOrder = if (config.randomize) {
                node.children.shuffled(Random(config.seed ?: clockHook.currentTimeMillis()))
            } else {
                node.children
            }
            for (child in childrenInOrder) {
                executeSuiteNode(
                    node = child,
                    rootSuiteName = rootSuiteName,
                    inheritedOnly = nodeOnly,
                    inheritedSkip = nodeSkipped,
                    hasGlobalOnly = hasGlobalOnly,
                    ancestorBeforeEach = nodeBeforeEach,
                    ancestorAfterEach = nodeAfterEach,
                    beforeAllFailure = effectiveBeforeAllErr,
                    nameRegex = nameRegex,
                    snapshotManager = snapshotManager,
                    concurrencySemaphore = concurrencySemaphore,
                    suiteOutcomes = suiteOutcomes,
                    failureCountProvider = failureCountProvider,
                    onTestFailed = onTestFailed,
                    isBailed = isBailed
                )
            }
        } finally {
            if (hasRunnableTests && beforeAllFailure == null) {
                for (hook in nodeAfterAll) {
                    try {
                        runHookWithTimeout(hook, "afterAll")
                    } catch (hookErr: Throwable) {
                        val synthetic = JestTestOutcome(
                            suiteName = rootSuiteName,
                            testName = "${node.name} afterAll",
                            fullName = "${node.ancestors().joinToString(" > ")} > afterAll",
                            ancestors = node.ancestors(),
                            status = JestTestStatus.FAILED,
                            durationMs = 0.0,
                            error = hookErr,
                            failureMessage = hookErr.message ?: hookErr.toString(),
                            filePath = node.resolveFilePath()
                        )
                        suiteOutcomes.add(synthetic)
                        onTestFailed()
                    }
                }
            }
        }
    }

    private suspend fun executeSingleTest(
        node: JestSuiteNode,
        rootSuiteName: String,
        test: JestTestCase,
        nodeOnly: Boolean,
        nodeSkipped: Boolean,
        hasGlobalOnly: Boolean,
        beforeEachHooks: List<JestLifecycleHook>,
        afterEachHooks: List<JestLifecycleHook>,
        beforeAllFailure: Throwable?,
        nameRegex: Regex?,
        snapshotManager: SnapshotManager,
        isBailed: () -> Boolean
    ): JestTestOutcome {
        if (test.modifier == JestTestModifier.TODO) {
            val outcome = JestTestOutcome(
                suiteName = rootSuiteName,
                testName = test.name,
                fullName = test.fullName,
                ancestors = test.ancestors,
                status = JestTestStatus.TODO,
                durationMs = 0.0,
                filePath = test.filePath
            )
            notifyTestComplete(outcome)
            return outcome
        }

        val skippedByOnly = hasGlobalOnly && !(nodeOnly || test.modifier == JestTestModifier.ONLY)
        val skippedByFilter = nameRegex != null && !nameRegex.containsMatchIn(test.fullName)
        val skipped = nodeSkipped ||
            test.modifier == JestTestModifier.SKIP ||
            skippedByOnly ||
            skippedByFilter ||
            isBailed()

        if (skipped) {
            val outcome = JestTestOutcome(
                suiteName = rootSuiteName,
                testName = test.name,
                fullName = test.fullName,
                ancestors = test.ancestors,
                status = JestTestStatus.SKIPPED,
                durationMs = 0.0,
                filePath = test.filePath
            )
            notifyTestComplete(outcome)
            return outcome
        }

        notifyTestStart(test)

        if (beforeAllFailure != null) {
            val outcome = JestTestOutcome(
                suiteName = rootSuiteName,
                testName = test.name,
                fullName = test.fullName,
                ancestors = test.ancestors,
                status = JestTestStatus.FAILED,
                durationMs = 0.0,
                error = beforeAllFailure,
                failureMessage = beforeAllFailure.message ?: beforeAllFailure.toString(),
                filePath = test.filePath
            )
            notifyTestComplete(outcome)
            return outcome
        }

        val maxRetries = maxOf(
            test.retries,
            node.resolveRetryTimes(),
            jestController.configuredRetryCount
        )
        val resolvedNodeDefault = node.resolveDefaultTimeoutMs(-1L).takeIf { it > 0L }
        val effectiveTimeoutMs = when {
            test.timeoutMs != 5000L -> test.timeoutMs
            jestController.configuredTimeoutMs != null -> jestController.configuredTimeoutMs!!
            resolvedNodeDefault != null -> maxOf(resolvedNodeDefault, config.timeoutMs)
            else -> config.timeoutMs
        }

        var attempt = 0
        var finalOutcome: JestTestOutcome? = null
        while (attempt <= maxRetries) {
            finalOutcome = runSingleAttempt(
                rootSuiteName = rootSuiteName,
                test = test,
                retryIndex = attempt,
                timeoutMs = effectiveTimeoutMs,
                beforeEachHooks = beforeEachHooks,
                afterEachHooks = afterEachHooks,
                snapshotManager = snapshotManager
            )
            if (finalOutcome.status == JestTestStatus.PASSED) {
                break
            }
            if (attempt < maxRetries && jestController.logErrorsBeforeRetry) {
                JestPlatformRuntime.writeStderr(
                    "Retrying failed test (${attempt + 1}/$maxRetries): ${test.fullName}\n"
                )
            }
            attempt++
        }

        val resolved = finalOutcome!!
        notifyTestComplete(resolved)
        return resolved
    }

    private suspend fun runSingleAttempt(
        rootSuiteName: String,
        test: JestTestCase,
        retryIndex: Int,
        timeoutMs: Long,
        beforeEachHooks: List<JestLifecycleHook>,
        afterEachHooks: List<JestLifecycleHook>,
        snapshotManager: SnapshotManager
    ): JestTestOutcome {
        val abortController = KNodeAbortController()
        val testContext = JestTestContext(
            testName = test.name,
            fullName = test.fullName,
            ancestors = test.ancestors,
            currentRetry = retryIndex,
            signal = abortController.signal,
            filePath = test.filePath,
            jest = jestController,
            snapshotManager = snapshotManager
        )

        val attemptStartNanos = clockHook.monotonicNanos()
        var failureError: Throwable? = null

        val unhandledReasons = mutableListOf<Pair<KNodePromise<*>, Throwable>>()
        val unhandledDisposable = KNodePromise.addUnhandledRejectionListener { reason, promise ->
            stateLock.withLock {
                unhandledReasons.add(promise to reason)
            }
        }
        val handledDisposable = KNodePromise.addRejectionHandledListener { promise ->
            stateLock.withLock {
                unhandledReasons.removeAll { it.first === promise }
            }
        }

        val attemptLoop = KNodeEventLoop()
        attemptLoop.addRef()
        val executionContext = JestPlatformRuntime.createTestCoroutineContext(
            loopProvider = { jestController.fakeTimers.eventLoop ?: attemptLoop },
            activeTestContext = testContext
        )

        val previousLoop = KNodeEventLoop.setCurrent(jestController.fakeTimers.eventLoop ?: attemptLoop)
        try {
            withContext(executionContext) {
                coroutineScope {
                    val loopPumpJob = launch {
                        attemptLoop.runAsync()
                    }
                    try {
                        JestTestContext.withActive(testContext) {
                            val testEnvs = activeEnvironments()
                            for (env in testEnvs) {
                                env.setupTest(testContext)
                            }
                            try {
                                for (hook in beforeEachHooks) {
                                    runHookWithTimeout(hook, "beforeEach")
                                }
                                val body = test.block
                                if (body != null) {
                                    try {
                                        coroutineScope {
                                            val timeoutAbortJob = launch {
                                                delay(timeoutMs)
                                                abortController.abort(
                                                    KNodeException(
                                                        message = "Exceeded timeout of ${timeoutMs}ms for test \"${test.fullName}\"",
                                                        code = "ERR_TEST_TIMEOUT"
                                                    )
                                                )
                                            }
                                            try {
                                                withTimeout(timeoutMs) {
                                                    testContext.body()
                                                }
                                            } finally {
                                                timeoutAbortJob.cancel()
                                            }
                                        }
                                    } catch (timeoutEx: TimeoutCancellationException) {
                                        val timeoutError = KNodeException(
                                            message = "Exceeded timeout of ${timeoutMs}ms for test \"${test.fullName}\"",
                                            cause = timeoutEx,
                                            code = "ERR_TEST_TIMEOUT"
                                        )
                                        if (!abortController.signal.aborted) {
                                            abortController.abort(timeoutError)
                                        }
                                        throw timeoutError
                                    }
                                }
                                testContext.verifyAssertionExpectations()
                                attemptLoop.drainMicrotasks()
                                jestController.fakeTimers.eventLoop?.drainMicrotasks()
                                val remainingUnhandled = stateLock.withLock {
                                    unhandledReasons.removeAll { it.first.isRejectionHandled }
                                    unhandledReasons.firstOrNull()?.second
                                }
                                if (remainingUnhandled != null) {
                                    throw remainingUnhandled
                                }
                            } catch (t: Throwable) {
                                failureError = t
                            } finally {
                                for (hook in afterEachHooks) {
                                    try {
                                        runHookWithTimeout(hook, "afterEach")
                                    } catch (hookErr: Throwable) {
                                        if (failureError == null) {
                                            failureError = hookErr
                                        }
                                    }
                                }
                                val provisionalOutcome = buildOutcome(
                                    rootSuiteName = rootSuiteName,
                                    test = test,
                                    retryIndex = retryIndex,
                                    startNanos = attemptStartNanos,
                                    failureError = failureError
                                )
                                for (env in testEnvs.asReversed()) {
                                    env.teardownTest(testContext, provisionalOutcome)
                                }
                            }
                        }
                    } finally {
                        attemptLoop.drainMicrotasks()
                        attemptLoop.removeRef()
                        attemptLoop.stop(0)
                        loopPumpJob.cancel()
                        loopPumpJob.join()
                    }
                }
            }
        } catch (outerErr: Throwable) {
            if (failureError == null) {
                failureError = outerErr
            }
        } finally {
            KNodeEventLoop.setCurrent(previousLoop)
            unhandledDisposable.dispose()
            handledDisposable.dispose()
        }

        return buildOutcome(
            rootSuiteName = rootSuiteName,
            test = test,
            retryIndex = retryIndex,
            startNanos = attemptStartNanos,
            failureError = failureError
        )
    }

    private fun buildOutcome(
        rootSuiteName: String,
        test: JestTestCase,
        retryIndex: Int,
        startNanos: Long,
        failureError: Throwable?
    ): JestTestOutcome {
        val durationMs = (clockHook.monotonicNanos() - startNanos).coerceAtLeast(0L).toDouble() / 1_000_000.0
        val isFailingModifier = test.modifier == JestTestModifier.FAILING
        if (isFailingModifier) {
            return if (failureError != null) {
                JestTestOutcome(
                    suiteName = rootSuiteName,
                    testName = test.name,
                    fullName = test.fullName,
                    ancestors = test.ancestors,
                    status = JestTestStatus.PASSED,
                    durationMs = durationMs,
                    retryCount = retryIndex,
                    expectedFailure = true,
                    filePath = test.filePath
                )
            } else {
                val unexpectedPass = AssertionFailureError(
                    message = "Expected failing test \"${test.fullName}\" to fail, but it passed",
                    matcherName = "failing",
                    expected = "<failure>",
                    actual = "<passed>"
                )
                JestTestOutcome(
                    suiteName = rootSuiteName,
                    testName = test.name,
                    fullName = test.fullName,
                    ancestors = test.ancestors,
                    status = JestTestStatus.FAILED,
                    durationMs = durationMs,
                    retryCount = retryIndex,
                    error = unexpectedPass,
                    failureMessage = unexpectedPass.message,
                    filePath = test.filePath
                )
            }
        }
        return if (failureError == null) {
            JestTestOutcome(
                suiteName = rootSuiteName,
                testName = test.name,
                fullName = test.fullName,
                ancestors = test.ancestors,
                status = JestTestStatus.PASSED,
                durationMs = durationMs,
                retryCount = retryIndex,
                filePath = test.filePath
            )
        } else {
            val diff = (failureError as? AssertionFailureError)?.diff
            JestTestOutcome(
                suiteName = rootSuiteName,
                testName = test.name,
                fullName = test.fullName,
                ancestors = test.ancestors,
                status = JestTestStatus.FAILED,
                durationMs = durationMs,
                retryCount = retryIndex,
                error = failureError,
                failureMessage = failureError.message ?: failureError.toString(),
                diff = diff,
                filePath = test.filePath
            )
        }
    }

    private suspend fun runHookWithTimeout(hook: JestLifecycleHook, label: String) {
        try {
            withTimeout(hook.timeoutMs) {
                hook.block()
            }
        } catch (timeoutEx: TimeoutCancellationException) {
            throw KNodeException(
                message = "Exceeded timeout of ${hook.timeoutMs}ms in $label hook",
                cause = timeoutEx,
                code = "ERR_HOOK_TIMEOUT"
            )
        }
    }

    private fun hasAnyActiveRunnableTest(
        node: JestSuiteNode,
        inheritedOnly: Boolean,
        inheritedSkip: Boolean,
        hasGlobalOnly: Boolean,
        nameRegex: Regex?
    ): Boolean {
        val nodeOnly = inheritedOnly || node.modifier == JestTestModifier.ONLY
        val nodeSkipped = inheritedSkip || node.modifier == JestTestModifier.SKIP
        if (nodeSkipped) return false
        for (test in node.tests) {
            if (test.modifier == JestTestModifier.SKIP || test.modifier == JestTestModifier.TODO) continue
            if (hasGlobalOnly && !(nodeOnly || test.modifier == JestTestModifier.ONLY)) continue
            if (nameRegex != null && !nameRegex.containsMatchIn(test.fullName)) continue
            return true
        }
        return node.children.any {
            hasAnyActiveRunnableTest(it, nodeOnly, nodeSkipped, hasGlobalOnly, nameRegex)
        }
    }

    private fun notifyRunStart(totalSuites: Int, totalTests: Int) {
        for (reporter in reporters) reporter.onRunStart(totalSuites, totalTests, config)
    }

    private fun notifySuiteStart(suite: JestSuiteNode) {
        for (reporter in reporters) reporter.onSuiteStart(suite)
    }

    private fun notifyTestStart(test: JestTestCase) {
        for (reporter in reporters) reporter.onTestStart(test)
    }

    private fun notifyTestComplete(outcome: JestTestOutcome) {
        for (reporter in reporters) reporter.onTestComplete(outcome)
    }

    private fun notifySuiteComplete(suite: JestSuiteNode, outcomes: List<JestTestOutcome>) {
        for (reporter in reporters) reporter.onSuiteComplete(suite, outcomes)
    }

    private fun notifyRunComplete(report: JestRunReport) {
        for (reporter in reporters) reporter.onRunComplete(report)
    }

    companion object {
        suspend fun runSuites(
            suites: List<JestSuiteNode> = JestSuiteRegistry.all(),
            config: JestRunConfig = JestRunConfig(),
            reporters: List<JestReporter> = buildReporters(config),
            environments: List<JestEnvironment> = emptyList()
        ): JestRunReport {
            val engine = JestRunnerEngine(
                config = config,
                reporters = reporters,
                environments = environments
            )
            return engine.run(suites)
        }

        fun runMain(
            args: Array<String> = emptyArray(),
            suites: List<JestSuiteNode> = JestSuiteRegistry.all()
        ) {
            if (JestPlatformRuntime.shouldDeferMainExecution()) {
                for (suite in suites) {
                    JestSuiteRegistry.register(suite)
                }
                return
            }
            val resolvedArgs = JestPlatformRuntime.readArgs(args)
            val config = JestRunConfig.fromArgs(resolvedArgs)
            val reporters = buildReporters(config)
            JestPlatformRuntime.runMainSuspend(
                block = {
                    val report = runSuites(
                        suites = suites,
                        config = config,
                        reporters = reporters
                    )
                    if (report.allPassed) 0 else 1
                },
                exitOnComplete = true
            )
        }

        fun buildReporters(config: JestRunConfig): List<JestReporter> {
            val list = mutableListOf<JestReporter>()
            if (config.teamcity) {
                list.add(JestTeamCityReporter())
            } else if (config.json && config.outputFile == null) {
                list.add(JestJsonReporter())
            } else {
                list.add(JestConsoleReporter(config))
            }
            if (config.json && config.outputFile != null) {
                list.add(JestJsonReporter(outputFile = config.outputFile))
            }
            if (config.html) {
                val htmlPath = config.outputFile?.takeIf { !config.json } ?: "build/reports/kjest/index.html"
                list.add(JestHtmlReporter(outputFile = htmlPath))
            }
            if (!config.junitXmlOutputPath.isNullOrBlank() || !config.junitXmlPerSuiteDir.isNullOrBlank()) {
                list.add(
                    JestJUnitXmlReporter(
                        outputFile = config.junitXmlOutputPath,
                        perSuiteOutputDir = config.junitXmlPerSuiteDir
                    )
                )
            }
            return list
        }
    }
}
