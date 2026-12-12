package com.nexustools.knode.jest

import com.nexustools.knode.jest.dsl.JestSuiteRegistry
import com.nexustools.knode.jest.dsl.jestSuite
import com.nexustools.knode.jest.expect.AssertionFailureError
import com.nexustools.knode.jest.reporter.JestJUnitXmlReporter
import com.nexustools.knode.jest.runner.JestRunConfig
import com.nexustools.knode.jest.runner.JestRunReport
import com.nexustools.knode.jest.runner.JestRunnerEngine
import com.nexustools.knode.jest.runner.JestTestOutcome
import com.nexustools.knode.jest.runner.JestTestStatus
import com.nexustools.knode.jest.snapshot.PlatformSnapshotStorage

@JestSuite
val jestJUnitXmlReporterTestSuite = jestSuite("JestJUnitXmlReporterTest") {
    describe("JestJUnitXmlReporter formatting, escaping, control-char stripping, and file output") {
        it("renders standard JUnit XML with escaped XML chars, stripped control chars, timestamps, and statuses") {
            val outcomes = listOf(
                JestTestOutcome(
                    suiteName = "Alpha & <Suite>",
                    testName = "passes 'cleanly' \"yes\"",
                    fullName = "Alpha & <Suite> > Nested > passes 'cleanly' \"yes\"",
                    ancestors = listOf("Alpha & <Suite>", "Nested"),
                    status = JestTestStatus.PASSED,
                    durationMs = 1234.0,
                    filePath = "AlphaSpec.kt"
                ),
                JestTestOutcome(
                    suiteName = "Alpha & <Suite>",
                    testName = "fails with\u0000\u0007\u001B[31m ansi & <xml>",
                    fullName = "Alpha & <Suite> > fails",
                    ancestors = listOf("Alpha & <Suite>"),
                    status = JestTestStatus.FAILED,
                    durationMs = 42.0,
                    error = AssertionFailureError(
                        message = "expected <1> & '2' \"3\"\u0008\u000B",
                        matcherName = "toBe",
                        expected = "1",
                        actual = "2",
                        diff = "Expected: 1\nReceived: 2\u001B[0m"
                    ),
                    failureMessage = "expected <1> & '2' \"3\"\u0008\u000B"
                ),
                JestTestOutcome(
                    suiteName = "Alpha & <Suite>",
                    testName = "skipped case",
                    fullName = "Alpha & <Suite> > skipped case",
                    ancestors = listOf("Alpha & <Suite>"),
                    status = JestTestStatus.SKIPPED,
                    durationMs = 0.0
                ),
                JestTestOutcome(
                    suiteName = "Alpha & <Suite>",
                    testName = "todo case",
                    fullName = "Alpha & <Suite> > todo case",
                    ancestors = listOf("Alpha & <Suite>"),
                    status = JestTestStatus.TODO,
                    durationMs = 0.0
                )
            )
            // Epoch 1704067200000L == 2024-01-01T00:00:00Z
            val report = JestRunReport(
                outcomes = outcomes,
                durationMs = 1276.0,
                startTimeMs = 1704067200000L
            )

            val xml = JestJUnitXmlReporter.formatRunReport(report, suiteNameOverride = "OverrideSuite")
            expect(xml).toContain("""<?xml version="1.0" encoding="UTF-8"?>""")
            expect(xml).toContain("""<testsuites name="OverrideSuite" tests="4" failures="1" errors="0" skipped="2" time="1.276">""")
            expect(xml).toContain("""<testsuite name="OverrideSuite" tests="4" failures="1" errors="0" skipped="2" time="1.276" timestamp="2024-01-01T00:00:00Z">""")
            expect(xml).toContain("""<testcase classname="Alpha &amp; &lt;Suite&gt;.Nested" name="passes &apos;cleanly&apos; &quot;yes&quot;" time="1.234"/>""")
            expect(xml).toContain("""name="fails with[31m ansi &amp; &lt;xml&gt;"""")
            expect(xml).toContain("""<failure message="expected &lt;1&gt; &amp; &apos;2&apos; &quot;3&quot;" type="AssertionFailureError">""")
            expect(xml).toContain("Expected: 1")
            expect(xml).toContain("<skipped/>")
            expect(xml).toContain("""<skipped message="todo"/>""")
            expect(xml).toContain("<system-out>")
            expect(xml).toContain("</testsuites>")

            // Verify illegal XML 1.0 control characters are stripped while tabs/newlines remain
            expect(xml).not.toContain("\u0000")
            expect(xml).not.toContain("\u0007")
            expect(xml).not.toContain("\u0008")
            expect(xml).not.toContain("\u000B")
            expect(xml).not.toContain("\u001B")
            expect(JestJUnitXmlReporter.stripIllegalXmlChars("a\u0000b\tc\nd\re\u001Bf")).toBe("ab\tc\nd\ref")
        }

        it("writes combined TEST-results.xml and per-suite TEST-*.xml files via JestRunnerEngine") {
            val suiteA = jestSuite("XmlSuiteA") {
                it("passes A") { expect(2 + 2).toBe(4) }
            }
            val suiteB = jestSuite("XmlSuiteB") {
                it("fails B") { expect(1).toBe(2) }
            }
            JestSuiteRegistry.remove(suiteA)
            JestSuiteRegistry.remove(suiteB)

            val combinedPath = "build/test-tmp/junit-out/TEST-results.xml"
            val perSuiteDir = "build/test-tmp/junit-out"
            val fileA = "$perSuiteDir/TEST-XmlSuiteA.xml"
            val fileB = "$perSuiteDir/TEST-XmlSuiteB.xml"

            try {
                val cfg = JestRunConfig.fromArgs(
                    listOf(
                        "--colors=false",
                        "--junitXml=$combinedPath",
                        "--junitXmlDir", perSuiteDir
                    )
                )
                expect(cfg.junitXmlOutputPath).toBe(combinedPath)
                expect(cfg.junitXmlPerSuiteDir).toBe(perSuiteDir)

                val reporters = JestRunnerEngine.buildReporters(cfg)
                expect(reporters.any { it is JestJUnitXmlReporter }).toBe(true)

                val report = JestRunnerEngine(
                    config = cfg,
                    reporters = listOf(
                        JestJUnitXmlReporter(
                            outputFile = cfg.junitXmlOutputPath,
                            perSuiteOutputDir = cfg.junitXmlPerSuiteDir
                        )
                    )
                ).run(listOf(suiteA, suiteB))

                expect(report.passedCount).toBe(1)
                expect(report.failedCount).toBe(1)

                val combinedText = PlatformSnapshotStorage.readText(combinedPath)
                expect(combinedText).toBeNotNull()
                expect(combinedText).toContain("<testsuites")
                expect(combinedText).toContain("""<testsuite name="XmlSuiteA"""")
                expect(combinedText).toContain("""<testsuite name="XmlSuiteB"""")

                val xmlA = PlatformSnapshotStorage.readText(fileA)
                expect(xmlA).toBeNotNull()
                expect(xmlA).toContain("""<testsuite name="XmlSuiteA" tests="1" failures="0"""")
                expect(xmlA).toContain("""name="passes A"""")

                val xmlB = PlatformSnapshotStorage.readText(fileB)
                expect(xmlB).toBeNotNull()
                expect(xmlB).toContain("""<testsuite name="XmlSuiteB" tests="1" failures="1"""")
                expect(xmlB).toContain("<failure ")
            } finally {
                PlatformSnapshotStorage.delete(combinedPath)
                PlatformSnapshotStorage.delete(fileA)
                PlatformSnapshotStorage.delete(fileB)
            }
        }
    }
}
