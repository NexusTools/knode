package com.nexustools.knode.jest

import com.nexustools.knode.jest.dsl.JestSuite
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

        it("covers empty reports, stdout writer, surrogate XML escaping, collision filenames, and pre-1970 timestamps") {
            val written = StringBuilder()
            val stdoutReporter = JestJUnitXmlReporter(writer = { written.append(it) })
            val emptyReport = JestRunReport(outcomes = emptyList(), durationMs = Double.NaN, startTimeMs = -86_400_000L)
            stdoutReporter.onRunComplete(emptyReport)
            expect(written.toString()).toContain("<testsuites tests=\"0\" failures=\"0\" errors=\"0\" skipped=\"0\" time=\"0.000\"/>")

            val emptyNamedXml = JestJUnitXmlReporter.formatRunReport(emptyReport, suiteNameOverride = "SoloEmpty")
            expect(emptyNamedXml).toContain("""<testsuites name="SoloEmpty" tests="0"""")
            expect(emptyNamedXml).toContain("""<testsuite name="SoloEmpty" tests="0" failures="0" errors="0" skipped="0" time="0.000" timestamp="1969-12-31T00:00:00Z">""")

            val dir = "build/test-tmp/junit-edge-out"
            val pathA = "$dir/TEST-Suite_A.xml"
            val pathA2 = "$dir/TEST-Suite_A-2.xml"
            val pathSanitized = "$dir/TEST-suite.xml"
            val pathEmptyOverride = "$dir/TEST-EmptyDirSuite.xml"
            try {
                // Empty per-suite dir with suiteNameOverride
                JestJUnitXmlReporter(perSuiteOutputDir = dir, suiteNameOverride = "EmptyDirSuite").onRunComplete(emptyReport)
                expect(PlatformSnapshotStorage.exists(pathEmptyOverride)).toBe(true)

                // Empty per-suite dir without suiteNameOverride writes nothing
                JestJUnitXmlReporter(perSuiteOutputDir = dir).onRunComplete(emptyReport)

                // Colliding sanitized suite names, blank sanitized name, expectedFailure+retries, null error+failureMessage
                val edgeOutcomes = listOf(
                    JestTestOutcome(
                        suiteName = "Suite/A",
                        testName = "retry-expected-fail",
                        fullName = "Suite/A > retry-expected-fail",
                        ancestors = emptyList(),
                        status = JestTestStatus.PASSED,
                        durationMs = -5.0,
                        expectedFailure = true,
                        retryCount = 2
                    ),
                    JestTestOutcome(
                        suiteName = "Suite:A",
                        testName = "unknown-failure",
                        fullName = "Suite:A > unknown-failure",
                        ancestors = emptyList(),
                        status = JestTestStatus.FAILED,
                        durationMs = 10.0,
                        error = null,
                        failureMessage = null
                    ),
                    JestTestOutcome(
                        suiteName = "!!!",
                        testName = "blank-name-suite",
                        fullName = "!!! > blank-name-suite",
                        ancestors = listOf("!!!"),
                        status = JestTestStatus.PASSED,
                        durationMs = 1.0
                    )
                )
                val edgeReport = JestRunReport(edgeOutcomes, durationMs = 11.0, startTimeMs = 0L)
                val perSuiteReporter = JestJUnitXmlReporter(perSuiteOutputDir = dir, suiteNameOverride = "IgnoredOnMulti")
                perSuiteReporter.onRunComplete(edgeReport)
                expect(PlatformSnapshotStorage.readText(pathA)).toContain("expectedFailure=true, retries=2")
                expect(PlatformSnapshotStorage.readText(pathA2)).toContain("""<failure message="Test failed" type="AssertionError">""")
                expect(PlatformSnapshotStorage.exists(pathSanitized)).toBe(true)

                // Surrogate pairs, lone high/low surrogates, PUA char \uE001, and entities
                val loneHigh = charArrayOf(0xD83D.toChar()).concatToString()
                val loneLow = charArrayOf(0xDE80.toChar()).concatToString()
                val raw = "ok\uD83D\uDE80hi${loneHigh}lo${loneLow}pua\uE001>&<\"'"
                expect(JestJUnitXmlReporter.stripIllegalXmlChars(raw)).toBe("ok\uD83D\uDE80hilopua\uE001>&<\"'")
                expect(JestJUnitXmlReporter.escapeXml(raw)).toBe("ok\uD83D\uDE80hilopua\uE001&gt;&amp;&lt;&quot;&apos;")
            } finally {
                PlatformSnapshotStorage.delete(pathA)
                PlatformSnapshotStorage.delete(pathA2)
                PlatformSnapshotStorage.delete(pathSanitized)
                PlatformSnapshotStorage.delete(pathEmptyOverride)
            }
        }
    }
}
