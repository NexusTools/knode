package com.nexustools.knode.jest

import com.nexustools.knode.exception.KNodeAssertionError
import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.JestSuiteNode
import com.nexustools.knode.jest.dsl.JestSuiteRegistry
import com.nexustools.knode.jest.dsl.jestSuite
import com.nexustools.knode.jest.expect.AssertionFailureError
import com.nexustools.knode.jest.reporter.JestConsoleReporter
import com.nexustools.knode.jest.reporter.JestHtmlReporter
import com.nexustools.knode.jest.reporter.JestJsonReporter
import com.nexustools.knode.jest.reporter.JestTeamCityReporter
import com.nexustools.knode.jest.runner.JestRunConfig
import com.nexustools.knode.jest.runner.JestRunReport
import com.nexustools.knode.jest.runner.JestRunnerEngine
import com.nexustools.knode.jest.runner.JestTestOutcome
import com.nexustools.knode.jest.runner.JestTestStatus
import com.nexustools.knode.jest.snapshot.PlatformSnapshotStorage
import com.nexustools.knode.loop.KNodeEventLoop
import com.nexustools.knode.promise.KNodePromise
import kotlinx.coroutines.delay

@JestSuite
val jestRunnerEngineDeepTestSuite: JestSuiteNode = jestSuite("JestRunnerEngineDeepTest") {
    describe("JestRunConfig argument parsing") {
        it("parses all CLI flags in both spaced and equals forms") {
            val cfg = JestRunConfig.fromArgs(
                listOf(
                    "--testNamePattern=alpha.*",
                    "--testPathPattern=specs/",
                    "--updateSnapshot",
                    "--bail=3",
                    "--testTimeout=1500",
                    "--maxWorkers=6",
                    "--runInBand",
                    "--verbose",
                    "--no-color",
                    "--randomize",
                    "--seed=42",
                    "--json",
                    "--html",
                    "--outputFile=out/res.json",
                    "--snapshotDir=snaps"
                )
            )
            expect(cfg.testNamePattern).toBe("alpha.*")
            expect(cfg.testPathPattern).toBe("specs/")
            expect(cfg.updateSnapshots).toBe(true)
            expect(cfg.bail).toBe(3)
            expect(cfg.isBailEnabled).toBe(true)
            expect(cfg.timeoutMs).toBe(1500L)
            expect(cfg.maxWorkers).toBe(6)
            expect(cfg.runInBand).toBe(true)
            expect(cfg.verbose).toBe(true)
            expect(cfg.colors).toBe(false)
            expect(cfg.randomize).toBe(true)
            expect(cfg.seed).toBe(42L)
            expect(cfg.json).toBe(true)
            expect(cfg.html).toBe(true)
            expect(cfg.outputFile).toBe("out/res.json")
            expect(cfg.snapshotDir).toBe("snaps")

            val positional = JestRunConfig.fromArgs(listOf("-b", "--colors", "--seed", "99", "FooSpec"))
            expect(positional.bail).toBe(1)
            expect(positional.colors).toBe(true)
            expect(positional.seed).toBe(99L)
            expect(positional.testPathPattern).toBe("FooSpec")
        }
    }

    describe("runner lifecycle error propagation, assertions(n), randomize, runInBand, and bail") {
        it("propagates beforeAll failures and records afterAll failures cleanly") {
            var afterAllRan = false
            val suite = jestSuite("hook-errors") {
                beforeAll {
                    throw IllegalStateException("beforeAll-boom")
                }
                afterAll {
                    afterAllRan = true
                    throw IllegalArgumentException("afterAll-boom")
                }
                it("never runs body when beforeAll fails") {
                    expect(1).toBe(1)
                }
                describe("nested child") {
                    it("also fails from parent beforeAll") {
                        expect(1).toBe(1)
                    }
                }
            }
            JestSuiteRegistry.remove(suite)

            val report = JestRunnerEngine(
                config = JestRunConfig(colors = false),
                reporters = emptyList()
            ).run(listOf(suite))

            expect(afterAllRan).toBe(true)
            expect(report.failedCount).toBe(3)
            expect(report.outcomes[0].failureMessage).toContain("beforeAll-boom")
            expect(report.outcomes[1].failureMessage).toContain("beforeAll-boom")
            expect(report.outcomes[2].testName).toContain("afterAll")
            expect(report.outcomes[2].failureMessage).toContain("afterAll-boom")
        }

        it("handles beforeEach and afterEach errors without masking test failures") {
            val suite = jestSuite("each-errors") {
                describe("afterEach fails after passing test") {
                    afterEach { throw IllegalStateException("afterEach-fail") }
                    it("passes body") { expect(1).toBe(1) }
                }
                describe("afterEach fails after failing test") {
                    afterEach { throw IllegalStateException("afterEach-secondary") }
                    it("fails body first") { throw IllegalStateException("primary-fail") }
                }
                describe("beforeEach fails") {
                    beforeEach { throw IllegalStateException("beforeEach-fail") }
                    it("does not run") { expect(1).toBe(1) }
                }
            }
            JestSuiteRegistry.remove(suite)

            val report = JestRunnerEngine(
                config = JestRunConfig(colors = false),
                reporters = emptyList()
            ).run(listOf(suite))

            expect(report.failedCount).toBe(3)
            expect(report.outcomes[0].failureMessage).toContain("afterEach-fail")
            expect(report.outcomes[1].failureMessage).toContain("primary-fail")
            expect(report.outcomes[2].failureMessage).toContain("beforeEach-fail")
        }

        it("enforces assertions(n), hasAssertions(), failing() unexpected pass, and unhandled promise rejections") {
            var rejectedPromise: KNodePromise<Unit>? = null
            val suite = jestSuite("validation-rules") {
                it("fails when assertions count mismatches") {
                    assertions(2)
                    expect(1).toBe(1)
                }
                it("fails when hasAssertions sees zero assertions") {
                    hasAssertions()
                }
                it.failing("fails when marked failing but succeeds") {
                    expect(true).toBe(true)
                }
                it("fails on unhandled rejected KNodePromise") {
                    rejectedPromise = KNodePromise.reject<Unit>(
                        IllegalStateException("unhandled-rejection-boom"),
                        KNodeEventLoop.current()
                    )
                    expect(1).toBe(1)
                }
            }
            JestSuiteRegistry.remove(suite)

            val report = JestRunnerEngine(
                config = JestRunConfig(colors = false),
                reporters = emptyList()
            ).run(listOf(suite))
            rejectedPromise?.catchError { }

            expect(report.failedCount).toBe(4)
            expect(report.outcomes[0].failureMessage).toContain("2 assertions")
            expect(report.outcomes[1].failureMessage).toContain("at least one assertion")
            expect(report.outcomes[2].failureMessage).toContain("to fail, but it passed")
            expect(report.outcomes[3].failureMessage).toContain("unhandled-rejection-boom")
        }

        it("supports deterministic randomize with seed, testPathPattern/testNamePattern, runInBand, and bail > 1") {
            val orderA = mutableListOf<String>()
            val orderB = mutableListOf<String>()
            fun makeSuite(sink: MutableList<String>): JestSuiteNode {
                val s = jestSuite("rand-suite", filePath = "specs/RandSpec.kt") {
                    it("alpha") { sink.add("alpha"); expect(1).toBe(1) }
                    it("beta") { sink.add("beta"); expect(1).toBe(1) }
                    it("gamma") { sink.add("gamma"); expect(1).toBe(1) }
                    it("delta") { sink.add("delta"); expect(1).toBe(1) }
                }
                JestSuiteRegistry.remove(s)
                return s
            }

            val cfg = JestRunConfig(randomize = true, seed = 12345L, colors = false)
            JestRunnerEngine(cfg, reporters = emptyList()).run(listOf(makeSuite(orderA)))
            JestRunnerEngine(cfg, reporters = emptyList()).run(listOf(makeSuite(orderB)))
            expect(orderA).toEqual(orderB)
            expect(orderA.toSet()).toEqual(setOf("alpha", "beta", "gamma", "delta"))

            val concurrentTrace = mutableListOf<String>()
            val seqSuite = jestSuite("inband-suite", filePath = "specs/InBandSpec.kt") {
                it.concurrent("c1") {
                    concurrentTrace.add("c1:start")
                    delay(10)
                    concurrentTrace.add("c1:end")
                    expect(1).toBe(1)
                }
                it.concurrent("c2") {
                    concurrentTrace.add("c2:start")
                    expect(1).toBe(1)
                }
            }
            JestSuiteRegistry.remove(seqSuite)
            val seqReport = JestRunnerEngine(
                JestRunConfig(runInBand = true, testPathPattern = "InBand", testNamePattern = "c[12]", colors = false),
                reporters = emptyList()
            ).run(listOf(seqSuite))
            expect(seqReport.passedCount).toBe(2)
            expect(concurrentTrace).toEqual(listOf("c1:start", "c1:end", "c2:start"))

            val multiBail = jestSuite("bail2-suite") {
                it("fail1") { expect(1).toBe(2) }
                it("fail2") { expect(1).toBe(3) }
                it("skip3") { expect(1).toBe(1) }
            }
            JestSuiteRegistry.remove(multiBail)
            val bailReport = JestRunnerEngine(
                JestRunConfig(bail = 2, colors = false),
                reporters = emptyList()
            ).run(listOf(multiBail))
            expect(bailReport.failedCount).toBe(2)
            expect(bailReport.skippedCount).toBe(1)
            expect(bailReport.bailedOut).toBe(true)
        }
    }

    describe("reporters and JestRunReport") {
        it("renders Console, JSON, HTML, and TeamCity outputs for all statuses and escapes special characters") {
            val outcomes = listOf(
                JestTestOutcome(
                    suiteName = "MainSuite",
                    testName = "passes nested",
                    fullName = "MainSuite > Sub > passes nested",
                    ancestors = listOf("MainSuite", "Sub"),
                    status = JestTestStatus.PASSED,
                    durationMs = 12.0,
                    filePath = "MainSpec.kt"
                ),
                JestTestOutcome(
                    suiteName = "MainSuite",
                    testName = "fails [with] 'pipes'|\nline",
                    fullName = "MainSuite > fails [with] 'pipes'|\nline",
                    ancestors = listOf("MainSuite"),
                    status = JestTestStatus.FAILED,
                    durationMs = 5.0,
                    error = AssertionFailureError(
                        message = "mismatch & <tag> \"quote\"",
                        matcherName = "toBe",
                        expected = "a",
                        actual = "b"
                    ),
                    failureMessage = "mismatch & <tag> \"quote\"",
                    filePath = "MainSpec.kt"
                ),
                JestTestOutcome(
                    suiteName = "MainSuite",
                    testName = "skipped test",
                    fullName = "MainSuite > skipped test",
                    ancestors = listOf("MainSuite"),
                    status = JestTestStatus.SKIPPED,
                    durationMs = 0.0
                ),
                JestTestOutcome(
                    suiteName = "MainSuite",
                    testName = "todo test",
                    fullName = "MainSuite > todo test",
                    ancestors = listOf("MainSuite"),
                    status = JestTestStatus.TODO,
                    durationMs = 0.0
                )
            )
            val report = JestRunReport(
                outcomes = outcomes,
                durationMs = 17.0,
                startTimeMs = 1000L,
                snapshotsAdded = 1,
                snapshotsUpdated = 2,
                snapshotsMatched = 3,
                snapshotsFailed = 1
            )
            expect(report.suiteCount).toBe(1)
            expect(report.passedSuiteCount).toBe(0)
            expect(report.failedSuiteCount).toBe(1)
            expect(report.allPassed).toBe(false)
            expect(report.formatSummary()).toContain("1 failed")
            expect(report.formatSummary()).toContain("1 passed")
            expect(report.formatSummary()).toContain("1 skipped")
            expect(report.formatSummary()).toContain("1 todo")

            val suite = jestSuite("MainSuite", filePath = "MainSpec.kt") {}
            JestSuiteRegistry.remove(suite)

            val coloredBuf = StringBuilder()
            val consoleColored = JestConsoleReporter(JestRunConfig(colors = true, verbose = true)) { coloredBuf.append(it) }
            consoleColored.onSuiteComplete(suite, outcomes)
            consoleColored.onRunComplete(report)
            expect(coloredBuf.toString()).toContain("\u001B[")
            expect(coloredBuf.toString()).toContain("Sub › passes nested")
            expect(coloredBuf.toString()).toContain("skipped")
            expect(coloredBuf.toString()).toContain("todo")

            val tcBuf = StringBuilder()
            val tc = JestTeamCityReporter { tcBuf.append(it) }
            tc.onTestStart(com.nexustools.knode.jest.dsl.JestTestCase("passes nested", listOf("MainSuite", "Sub"), block = {}))
            tc.onTestComplete(outcomes[0])
            tc.onTestComplete(outcomes[1])
            tc.onTestComplete(outcomes[2])
            tc.onTestComplete(outcomes[3])
            tc.onRunComplete(report)
            val tcStr = tcBuf.toString()
            expect(tcStr).toContain("##teamcity[testSuiteStarted name='Sub']")
            expect(tcStr).toContain("type='comparisonFailure'")
            expect(tcStr).toContain("|[with|] |'pipes|'|||nline")
            expect(tcStr).toContain("message='skipped'")
            expect(tcStr).toContain("message='todo'")
            expect(tcStr).toContain("##teamcity[testSuiteFinished name='MainSuite']")

            val jsonOutPath = "build/test-tmp/jest-core-report.json"
            val htmlOutPath = "build/test-tmp/jest-core-report.html"
            try {
                val jsonRep = JestJsonReporter(outputFile = jsonOutPath)
                jsonRep.onRunComplete(report)
                expect(jsonRep.lastJson).toContain("\"numTotalTests\": 4")
                expect(jsonRep.lastJson).toContain("\"pending\"")
                expect(jsonRep.lastJson).toContain("\"todo\"")
                expect(jsonRep.lastJson).toContain("\\\"quote\\\"")
                expect(PlatformSnapshotStorage.exists(jsonOutPath)).toBe(true)

                val htmlRep = JestHtmlReporter(outputFile = htmlOutPath)
                htmlRep.onRunComplete(report)
                expect(htmlRep.lastHtml).toContain("&amp; &lt;tag&gt; &quot;quote&quot;")
                expect(PlatformSnapshotStorage.exists(htmlOutPath)).toBe(true)
            } finally {
                PlatformSnapshotStorage.delete(jsonOutPath)
                PlatformSnapshotStorage.delete(htmlOutPath)
            }

            val tcReporters = JestRunnerEngine.buildReporters(JestRunConfig(teamcity = true, json = true, outputFile = "x.json", html = true))
            expect(tcReporters[0]).toBeInstanceOf(JestTeamCityReporter::class)
            expect(tcReporters[1]).toBeInstanceOf(JestJsonReporter::class)
            expect(tcReporters[2]).toBeInstanceOf(JestHtmlReporter::class)

            val jsonStdoutReporters = JestRunnerEngine.buildReporters(JestRunConfig(json = true))
            expect(jsonStdoutReporters).toHaveLength(1)
            expect(jsonStdoutReporters[0]).toBeInstanceOf(JestJsonReporter::class)

            val htmlDefaultReporters = JestRunnerEngine.buildReporters(JestRunConfig(html = true))
            expect(htmlDefaultReporters[0]).toBeInstanceOf(JestConsoleReporter::class)
            expect(htmlDefaultReporters[1]).toBeInstanceOf(JestHtmlReporter::class)

            val htmlCustomReporters = JestRunnerEngine.buildReporters(JestRunConfig(html = true, outputFile = "build/test-tmp/out.html"))
            expect(htmlCustomReporters[1]).toBeInstanceOf(JestHtmlReporter::class)
        }

        it("handles hook timeouts, JestEnvironment per-test lifecycle, and JestRunnerEngine.runSuites") {
            val envEvents = mutableListOf<String>()
            val testEnv = object : com.nexustools.knode.jest.runner.JestEnvironment {
                override val name: String = "DeepTestEnv"
                override suspend fun setupTest(context: com.nexustools.knode.jest.dsl.JestTestContext) {
                    envEvents.add("setup:${context.testName}")
                }
                override suspend fun teardownTest(
                    context: com.nexustools.knode.jest.dsl.JestTestContext,
                    outcome: JestTestOutcome?
                ) {
                    envEvents.add("teardown:${context.testName}:${outcome?.status}")
                }
            }
            com.nexustools.knode.jest.runner.JestEnvironmentRegistry.register(testEnv)
            try {
                val hookTimeoutSuite = jestSuite("hook-timeout-suite") {
                    beforeEach(timeoutMs = 15L) {
                        delay(200)
                    }
                    it("fails due to hook timeout") {
                        expect(1).toBe(1)
                    }
                }
                JestSuiteRegistry.remove(hookTimeoutSuite)

                val timeoutReport = JestRunnerEngine.runSuites(
                    suites = listOf(hookTimeoutSuite),
                    config = JestRunConfig(colors = false),
                    reporters = emptyList()
                )
                expect(timeoutReport.failedCount).toBe(1)
                expect(timeoutReport.outcomes.single().failureMessage).toContain("Exceeded timeout of 15ms in beforeEach hook")
                expect(envEvents).toContain("setup:fails due to hook timeout")
                expect(envEvents.any { it.startsWith("teardown:fails due to hook timeout:") }).toBe(true)
            } finally {
                com.nexustools.knode.jest.runner.JestEnvironmentRegistry.unregister(testEnv)
            }
        }
    }
}
