package com.nexustools.knode.jest.cli

import com.nexustools.knode.jest.dsl.JestSuiteNode
import com.nexustools.knode.jest.dsl.JestSuiteRegistry
import com.nexustools.knode.jest.dsl.jestSuite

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
            expect(opts.passWithNoTests).toBe(true)
        }

        it("handles help, version, and listTests execution cleanly") {
            val buf = StringBuilder()
            KJestCliMain.execute(
                KJestCliOptionsParser.parse(arrayOf("--help")),
                emptyList()
            ) { buf.append(it) }
            expect(buf.toString()).toContain("--testNamePattern")

            buf.clear()
            KJestCliMain.execute(
                KJestCliOptionsParser.parse(arrayOf("-v")),
                emptyList()
            ) { buf.append(it) }
            expect(buf.toString()).toContain("kjest v")

            val sampleSuite = jestSuite("cli-sample") {
                it("alpha test") { expect(1).toBe(1) }
                it("beta test") { expect(2).toBe(2) }
            }
            JestSuiteRegistry.remove(sampleSuite)

            buf.clear()
            KJestCliMain.execute(
                KJestCliOptionsParser.parse(arrayOf("--listTests", "-t", "beta")),
                listOf(sampleSuite)
            ) { buf.append(it) }
            expect(buf.toString()).toContain("cli-sample > beta test")
            expect(buf.toString()).not.toContain("alpha test")
        }
    }
}
