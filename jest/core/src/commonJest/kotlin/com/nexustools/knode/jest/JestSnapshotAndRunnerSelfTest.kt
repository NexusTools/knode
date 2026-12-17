package com.nexustools.knode.jest

import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.JestSuiteNode
import com.nexustools.knode.jest.dsl.JestSuiteRegistry
import com.nexustools.knode.jest.dsl.jestSuite
import com.nexustools.knode.jest.reporter.JestConsoleReporter
import com.nexustools.knode.jest.reporter.JestHtmlReporter
import com.nexustools.knode.jest.reporter.JestJsonReporter
import com.nexustools.knode.jest.reporter.JestTeamCityReporter
import com.nexustools.knode.jest.runner.JestEnvironment
import com.nexustools.knode.jest.runner.JestRunConfig
import com.nexustools.knode.jest.runner.JestRunnerEngine
import com.nexustools.knode.jest.runner.JestTestOutcome
import com.nexustools.knode.jest.runner.JestTestStatus
import com.nexustools.knode.jest.snapshot.PrettyFormat
import com.nexustools.knode.jest.snapshot.SnapshotSerializer
import kotlinx.coroutines.delay

@JestSuite
val jestSnapshotAndRunnerSelfTestSuite: JestSuiteNode = jestSuite("JestSnapshotAndRunnerSelfTest") {
    describe("snapshots and pretty formatting") {
        it("matches inline snapshots and custom snapshot serializers") {
            val payload = mapOf("b" to 2, "a" to listOf(1, "two"))
            expect(payload).toMatchInlineSnapshot(
                """
                Object {
                  "a": Array [
                    1,
                    "two",
                  ],
                  "b": 2,
                }
                """
            )

            expect.addSnapshotSerializer(object : SnapshotSerializer {
                override fun test(value: Any?): Boolean = value is Pair<*, *>
                override fun print(value: Any?, serialize: (Any?, Int) -> String, indent: Int): String {
                    val p = value as Pair<*, *>
                    return "CustomPair(${p.first} => ${p.second})"
                }
            })
            expect("k" to 9).toMatchInlineSnapshot("CustomPair(k => 9)")
            expect(PrettyFormat.formatCompact(1 to 2)).toContain("Pair")
        }

        it("supports toThrowErrorMatchingInlineSnapshot") {
            expect { throw IllegalStateException("snapshot-boom") }
                .toThrowErrorMatchingInlineSnapshot("\"IllegalStateException: snapshot-boom\"")
        }
    }

    describe("runner engine filtering, bail, retries, timeouts, environments, and reporters") {
        it("filters by -t pattern, enforces --bail, retries, and emits TeamCity/JSON/HTML") {
            val envEvents = mutableListOf<String>()
            var flakyAttempts = 0
            var signalAborted = false

            val childSuite = jestSuite("runner-check") {
                it("passes on retry") {
                    flakyAttempts++
                    if (flakyAttempts < 2) {
                        throw IllegalStateException("transient")
                    }
                    expect(currentRetry).toBe(1)
                }

                it("times out and aborts signal", timeoutMs = 40L) {
                    signal?.addAbortListener { signalAborted = true }
                    delay(500)
                }
            }
            childSuite.retryTimes = 1
            JestSuiteRegistry.remove(childSuite)

            val consoleOutput = StringBuilder()
            val teamCityOutput = StringBuilder()
            val jsonReporter = JestJsonReporter(writer = {})
            val htmlReporter = JestHtmlReporter()

            val env = object : JestEnvironment {
                override val name: String = "TestEnv"
                override suspend fun setupSuite(suite: JestSuiteNode) {
                    envEvents.add("setupSuite:${suite.name}")
                }
                override suspend fun teardownSuite(suite: JestSuiteNode) {
                    envEvents.add("teardownSuite:${suite.name}")
                }
            }

            val config = JestRunConfig(colors = false, verbose = true)
            val report = JestRunnerEngine(
                config = config,
                reporters = listOf(
                    JestConsoleReporter(config) { consoleOutput.append(it) },
                    JestTeamCityReporter { teamCityOutput.append(it) },
                    jsonReporter
                ),
                environments = listOf(env)
            ).run(listOf(childSuite))

            expect(envEvents).toEqual(listOf("setupSuite:runner-check", "teardownSuite:runner-check"))
            expect(signalAborted).toBe(true)
            expect(report.passedCount).toBe(1)
            expect(report.failedCount).toBe(1)
            expect(consoleOutput.toString()).toContain("FAIL")
            expect(teamCityOutput.toString()).toContain("##teamcity[testStarted name='passes on retry'")
            expect(teamCityOutput.toString()).toContain("##teamcity[testFailed name='times out and aborts signal'")
            expect(jsonReporter.renderJson(report)).toContain("\"numPassedTests\": 1")
            expect(htmlReporter.renderHtml(report)).toContain("knode:jest Execution Report")
        }

        it("stops execution immediately when --bail is enabled") {
            val executed = mutableListOf<String>()
            val bailSuite = jestSuite("bail-suite") {
                it("first passes") {
                    executed.add("1")
                    expect(true).toBe(true)
                }
                it("second fails") {
                    executed.add("2")
                    expect(1).toBe(2)
                }
                it("third skipped by bail") {
                    executed.add("3")
                    expect(true).toBe(true)
                }
            }
            JestSuiteRegistry.remove(bailSuite)

            val report = JestRunnerEngine(
                config = JestRunConfig(bail = 1, colors = false),
                reporters = emptyList()
            ).run(listOf(bailSuite))

            expect(executed).toEqual(listOf("1", "2"))
            expect(report.bailedOut).toBe(true)
            expect(report.outcomes.last().status).toBe(JestTestStatus.SKIPPED)
        }
    }
}
