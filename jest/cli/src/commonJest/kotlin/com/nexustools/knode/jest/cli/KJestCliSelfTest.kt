package com.nexustools.knode.jest.cli

import com.nexustools.knode.jest.dsl.JestSuiteNode
import com.nexustools.knode.jest.dsl.JestSuiteRegistry
import com.nexustools.knode.jest.dsl.jestSuite
import com.nexustools.knode.jest.runner.JestRunReport
import com.nexustools.knode.jest.runner.JestTestOutcome
import com.nexustools.knode.jest.runner.JestTestStatus

@JestSuite
val kJestCliSelfTestSuite: JestSuiteNode = jestSuite("KJestCliSelfTest") {
    describe("CLI options parsing") {
        it("parses all supported flags and values") {
            val opts = KJestCliOptionsParser.parse(
                arrayOf(
                    "--testPathPattern", "foo/bar",
                    "-t", "renders.*",
                    "-u",
                    "--bail=2",
                    "--verbose",
                    "--json",
                    "--outputFile", "out/report.json",
                    "--teamcity",
                    "--html",
                    "--runInBand",
                    "--maxWorkers", "8",
                    "--junitXml", "out/TEST-results.xml",
                    "--junitXmlDir", "out/junit-suites",
                    "--passWithNoTests"
                )
            )
            expect(opts.config.testPathPattern).toBe("foo/bar")
            expect(opts.config.testNamePattern).toBe("renders.*")
            expect(opts.config.updateSnapshots).toBe(true)
            expect(opts.config.bail).toBe(2)
            expect(opts.config.verbose).toBe(true)
            expect(opts.config.json).toBe(true)
            expect(opts.config.outputFile).toBe("out/report.json")
            expect(opts.config.teamcity).toBe(true)
            expect(opts.config.html).toBe(true)
            expect(opts.config.runInBand).toBe(true)
            expect(opts.config.maxWorkers).toBe(8)
            expect(opts.config.junitXmlOutputPath).toBe("out/TEST-results.xml")
            expect(opts.config.junitXmlPerSuiteDir).toBe("out/junit-suites")
            expect(opts.passWithNoTests).toBe(true)
        }

        it("parses short aliases, equals forms, watch, randomize, seed, snapshotDir, and trailing missing values") {
            val opts = KJestCliOptionsParser.parse(
                listOf(
                    "-h",
                    "-v",
                    "--listTests",
                    "--watchAll",
                    "--updateSnapshot",
                    "-b",
                    "--testTimeout=2500",
                    "-w", "3",
                    "-i",
                    "--no-color",
                    "--randomize",
                    "--seed", "777",
                    "--snapshotDir", "custom_snaps",
                    "positional/Spec"
                )
            )
            expect(opts.showHelp).toBe(true)
            expect(opts.showVersion).toBe(true)
            expect(opts.listTests).toBe(true)
            expect(opts.watch).toBe(true)
            expect(opts.config.updateSnapshots).toBe(true)
            expect(opts.config.bail).toBe(1)
            expect(opts.config.timeoutMs).toBe(2500L)
            expect(opts.config.maxWorkers).toBe(3)
            expect(opts.config.runInBand).toBe(true)
            expect(opts.config.colors).toBe(false)
            expect(opts.config.randomize).toBe(true)
            expect(opts.config.seed).toBe(777L)
            expect(opts.config.snapshotDir).toBe("custom_snaps")
            expect(opts.config.testPathPattern).toBe("positional/Spec")

            // Missing flag value at end of argument list should not throw
            val truncated = KJestCliOptionsParser.parse(arrayOf("-t"))
            expect(truncated.config.testNamePattern).toBeNull()
            expect(truncated.showHelp).toBe(false)
        }

        it("handles help, version, listTests with nested suites, execute, and resolveExitCode") {
            val buf = StringBuilder()
            val helpReport = KJestCliMain.execute(
                KJestCliOptionsParser.parse(arrayOf("--help")),
                emptyList()
            ) { buf.append(it) }
            expect(helpReport).toBeNull()
            expect(buf.toString()).toContain("--testNamePattern")
            expect(buf.toString()).toContain("--junitXml")
            expect(buf.toString()).toContain("--passWithNoTests")

            buf.clear()
            KJestCliMain.execute(
                KJestCliOptionsParser.parse(arrayOf("-v")),
                emptyList()
            ) { buf.append(it) }
            expect(buf.toString()).toContain("kjest v${KJestCliMain.VERSION}")

            var sampleAlphaCount = 0
            var sampleBetaCount = 0
            val sampleSuite = jestSuite("cli-sample", filePath = "specs/CliSampleSpec.kt") {
                it("alpha test") {
                    sampleAlphaCount += 1
                    expect(sampleAlphaCount).toBe(1)
                }
                describe("nested") {
                    it("beta test") {
                        sampleBetaCount += 1
                        expect(sampleBetaCount).toBe(1)
                    }
                }
            }
            JestSuiteRegistry.remove(sampleSuite)

            buf.clear()
            KJestCliMain.execute(
                KJestCliOptionsParser.parse(arrayOf("--listTests", "--testPathPattern", "CliSample", "-t", "beta")),
                listOf(sampleSuite)
            ) { buf.append(it) }
            expect(buf.toString()).toContain("cli-sample > nested > beta test")
            expect(buf.toString()).not.toContain("alpha test")

            val passReport = KJestCliMain.execute(
                KJestCliOptionsParser.parse(arrayOf("--json", "--no-color", "-t", "alpha")),
                listOf(sampleSuite)
            )
            expect(passReport).toBeNotNull()
            expect(passReport?.passedCount).toBe(1)
            expect(KJestCliMain.resolveExitCode(passReport!!, KJestCliOptionsParser.parse(emptyArray()))).toBe(0)

            val emptyReport = JestRunReport(outcomes = emptyList(), durationMs = 0.0, startTimeMs = 0L)
            expect(
                KJestCliMain.resolveExitCode(
                    emptyReport,
                    KJestCliOptionsParser.parse(arrayOf("--testPathPattern", "DoesNotExist"))
                )
            ).toBe(1)
            expect(
                KJestCliMain.resolveExitCode(
                    emptyReport,
                    KJestCliOptionsParser.parse(arrayOf("--testPathPattern", "DoesNotExist", "--passWithNoTests"))
                )
            ).toBe(0)
            expect(
                KJestCliMain.resolveExitCode(
                    emptyReport,
                    KJestCliOptionsParser.parse(emptyArray())
                )
            ).toBe(0)

            val failedReport = JestRunReport(
                outcomes = listOf(
                    JestTestOutcome("s", "t", "s > t", listOf("s"), JestTestStatus.FAILED, 1.0)
                ),
                durationMs = 1.0,
                startTimeMs = 0L
            )
            expect(
                KJestCliMain.resolveExitCode(failedReport, KJestCliOptionsParser.parse(arrayOf("--passWithNoTests")))
            ).toBe(1)

            // Invoke run() with exitOnComplete = false for non-exiting CLI execution
            KJestCliMain.run(args = arrayOf("--version"), suites = emptyList(), exitOnComplete = false)
        }
    }
}
