package com.nexustools.knode.jest.gradle

import com.nexustools.knode.jest.gradle.KJestPluginTestHarness.assertContains
import com.nexustools.knode.jest.gradle.KJestPluginTestHarness.assertNotContains
import com.nexustools.knode.jest.gradle.KJestPluginTestHarness.assertTrue
import com.nexustools.knode.jest.gradle.KJestPluginTestHarness.test
import com.nexustools.knode.jest.gradle.KJestPluginTestHarness.withTempDir
import java.io.File

object KJestV8CoverageConverterTest {
    fun runAll() {
        println("[KJestV8CoverageConverterTest]")

        test("converts raw V8 JSON coverage to lcov.info and coverage.csv with nested uncovered ranges") {
            withTempDir { dir ->
                val jsCode = listOf(
                    "function hitFn() {",
                    "  return 42;",
                    "}",
                    "function missedFn() {",
                    "  return 99;",
                    "}",
                    "hitFn();"
                ).joinToString("\n")
                val jsFile = File(dir, "bundle.js").apply { writeText(jsCode, Charsets.UTF_8) }

                val missedStart = jsCode.indexOf("function missedFn()")
                val missedEnd = jsCode.indexOf("hitFn();")
                val rawDir = File(dir, "v8-raw").apply { mkdirs() }
                File(rawDir, "coverage-0.json").writeText(
                    """
                    {
                      "result": [
                        {
                          "scriptId": "1",
                          "url": "${jsFile.toURI()}",
                          "functions": [
                            {
                              "functionName": "",
                              "ranges": [
                                { "startOffset": 0, "endOffset": ${jsCode.length}, "count": 1 }
                              ]
                            },
                            {
                              "functionName": "missedFn",
                              "ranges": [
                                { "startOffset": $missedStart, "endOffset": $missedEnd, "count": 0 }
                              ]
                            }
                          ]
                        }
                      ]
                    }
                    """.trimIndent(),
                    Charsets.UTF_8
                )

                val outDir = File(dir, "cov-out")
                KJestV8CoverageConverter.convertV8DirectoryToLcovAndCsv(rawDir, outDir, dir)

                val lcov = File(outDir, "lcov.info").readText(Charsets.UTF_8)
                val csv = File(outDir, "coverage.csv").readText(Charsets.UTF_8)

                assertContains(lcov, "SF:bundle.js")
                assertContains(lcov, "DA:2,1")
                assertContains(lcov, "DA:5,0")
                assertContains(lcov, "LF:7")
                assertContains(lcov, "LH:4")
                assertContains(lcov, "end_of_record")

                assertContains(csv, "file,lines_total,lines_covered,line_pct")
                assertContains(csv, "bundle.js,7,4,57.14")
            }
        }

        test("maps V8 coverage through SourceMap v3 VLQ mappings to original Kotlin source lines") {
            withTempDir { dir ->
                val jsCode = listOf(
                    "function add(a, b) {",
                    "  return a + b;",
                    "}",
                    "//# sourceMappingURL=math.js.map"
                ).joinToString("\n")
                val jsFile = File(dir, "build/dist/math.js").apply {
                    parentFile.mkdirs()
                    writeText(jsCode, Charsets.UTF_8)
                }
                // Line 0 -> origLine 9 (1-based 10), Line 1 -> origLine 10 (1-based 11), Line 2 -> origLine 11 (1-based 12)
                // VLQ: (0, 0, 9, 0) = A, A, S, A -> "AASA"; next line (0, 0, +1, 0) = "AACA"; next line (0, 0, +1, 0) = "AACA"
                File(dir, "build/dist/math.js.map").writeText(
                    """
                    {
                      "version": 3,
                      "file": "math.js",
                      "sources": ["../../src/commonMain/kotlin/Math.kt"],
                      "mappings": "AASA;AACA;AACA"
                    }
                    """.trimIndent(),
                    Charsets.UTF_8
                )

                val rawDir = File(dir, "v8-raw").apply { mkdirs() }
                File(rawDir, "cdp-coverage.json").writeText(
                    """
                    {
                      "result": [
                        {
                          "url": "http://127.0.0.1:12345/math.js",
                          "functions": [
                            {
                              "functionName": "add",
                              "ranges": [
                                { "startOffset": 0, "endOffset": ${jsCode.indexOf("//#")}, "count": 3 }
                              ]
                            }
                          ]
                        }
                      ]
                    }
                    """.trimIndent(),
                    Charsets.UTF_8
                )

                val outDir = File(dir, "cov-mapped")
                KJestV8CoverageConverter.convertV8DirectoryToLcovAndCsv(rawDir, outDir, jsFile.parentFile)

                val lcov = File(outDir, "lcov.info").readText(Charsets.UTF_8)
                val csv = File(outDir, "coverage.csv").readText(Charsets.UTF_8)

                assertTrue(lcov.contains("Math.kt"), "LCOV should reference original Math.kt source")
                assertContains(lcov, "DA:10,3")
                assertContains(lcov, "DA:11,3")
                assertContains(lcov, "DA:12,3")
                assertContains(lcov, "LF:3")
                assertContains(lcov, "LH:3")
                assertNotContains(lcov, "SF:math.js")
                assertContains(csv, "Math.kt,3,3,100.00")
            }
        }
    }
}
