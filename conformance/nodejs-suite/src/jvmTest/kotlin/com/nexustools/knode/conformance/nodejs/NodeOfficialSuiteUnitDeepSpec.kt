package com.nexustools.knode.conformance.nodejs

import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.jestSuite
import java.io.File
import java.nio.file.Files

@JestSuite("NodeOfficialSuiteUnitDeep")
val nodeOfficialSuiteUnitDeepSpec = jestSuite("NodeOfficialSuiteUnitDeep") {
    describe("NodeTestStatusParser and NodeHostEnvironment") {
        it("evaluates def aliases, prefix rules, boolean operators, wildcards, and all outcome kinds") {
            val statusContent = """
                def custom_fail = FAIL, FLAKY # inline comment
                prefix parallel
                [true]
                test-wild-*: SLOW
                test-okay: OKAY
                test-dontcare: DONTCARE
                test-custom: custom_fail
                [false]
                test-never: SKIP
                [${'$'}system == darwin && (${'$'}arch == aarch64 || ${'$'}mode == debug)]
                test-mac-arm: PASS if ${'$'}type == normal, SKIP
                [${'$'}arch == x86]
                test-ia32: CRASH, TIMEOUT
            """.trimIndent()

            val parser = NodeTestStatusParser.parseText(statusContent)
            val macArm = NodeHostEnvironment(system = "macos", arch = "arm64", mode = "release", type = "normal")
            val win32Ia32 = NodeHostEnvironment(system = "win32", arch = "ia32", mode = "release")

            expect(macArm.matchesSystem("darwin")).toBe(true)
            expect(macArm.matchesArch("aarch64")).toBe(true)
            expect(win32Ia32.matchesArch("x86")).toBe(true)
            expect(NodeHostEnvironment.detectCurrent().system.isNotEmpty()).toBe(true)

            val wild = parser.classify("parallel", "test-wild-anything.mjs", macArm)
            expect(wild.isSlow).toBe(true)
            expect(wild.allowsPass).toBe(true)

            val okay = parser.classify("parallel", "test-okay", macArm)
            expect(okay.allowsPass).toBe(true)
            expect(okay.allowsFail).toBe(false)

            val dontCare = parser.classify("parallel", "test-dontcare", macArm)
            expect(dontCare.allowsPass).toBe(true)
            expect(dontCare.allowsFail).toBe(true)

            val custom = parser.classify("parallel", "test-custom", macArm)
            expect(custom.isFlaky).toBe(true)
            expect(custom.allowsFail).toBe(true)

            val never = parser.classify("parallel", "test-never", macArm)
            expect(never.isSkip).toBe(false)
            expect(never.outcomes).toEqual(setOf(NodeStatusOutcome.PASS))

            val macConditional = parser.classify("parallel", "test-mac-arm", macArm)
            expect(macConditional.isSkip).toBe(true)
            expect(macConditional.allowsPass).toBe(true)

            val ia32Crash = parser.classify("parallel", "test-ia32", win32Ia32)
            expect(ia32Crash.outcomes).toContain(NodeStatusOutcome.CRASH)
            expect(ia32Crash.outcomes).toContain(NodeStatusOutcome.TIMEOUT)

            expect { NodeTestStatusParser.parseText("[(\$system ==]\nfoo: PASS") }.toThrow(IllegalArgumentException::class)
            expect { NodeTestStatusParser.parseText("[@bad]\nfoo: PASS") }.toThrow(IllegalArgumentException::class)
        }
    }

    describe("NodeTestHeaderFlagParser, MessageTestVerifier, and NodeTestDiscovery") {
        it("reads flags only from first 2048 bytes and preserves underscores in flag values") {
            val tmpDir = Files.createTempDirectory("knode-node-hdr-").toFile()
            try {
                val missing = File(tmpDir, "missing.js")
                expect(NodeTestHeaderFlagParser.parseFlags(missing)).toEqual(emptyList<String>())

                val withVal = File(tmpDir, "test-flags.js").apply {
                    writeText("// Flags: --icu_data_dir=my_dir --expose_gc\nconsole.log(1);")
                }
                expect(NodeTestHeaderFlagParser.parseFlags(withVal))
                    .toEqual(listOf("--icu-data-dir=my_dir", "--expose-gc"))

                val beyondHeader = File(tmpDir, "test-late.js").apply {
                    writeText(" ".repeat(2100) + "\n// Flags: --expose_gc\n")
                }
                expect(NodeTestHeaderFlagParser.parseFlags(beyondHeader)).toEqual(emptyList<String>())
                expect(NodeTestHeaderFlagParser.parseFlagsFromSource("// Flags:   ")).toEqual(emptyList<String>())
            } finally {
                tmpDir.deleteRecursively()
            }
        }

        it("substitutes basename tokens and reports line-count and pattern mismatches in MessageTestVerifier") {
            val ok = MessageTestVerifier.verifyText(
                basename = "hello_err.js",
                expectedOutContent = "File: %(basename)s\nAlt: {basename}\nCode: *\n",
                combinedOutput = "** debug noise\n==999== valgrind\nFile: hello_err.js\nAlt: hello_err.js\nCode: 42\n"
            )
            expect(ok.matched).toBe(true)
            expect(ok.expectedLineCount).toBe(3)

            val countMismatch = MessageTestVerifier.verifyText("a.js", "one\ntwo\n", "one\n")
            expect(countMismatch.matched).toBe(false)
            expect(countMismatch.mismatchDetail).toContain("line count mismatch")

            val lineMismatch = MessageTestVerifier.verifyText("a.js", "one\ntwo\n", "one\nthree\n")
            expect(lineMismatch.matched).toBe(false)
            expect(lineMismatch.mismatchDetail).toContain("mismatch at line 2")
        }

        it("discovers synthetic suites, helper modules, pseudo-tty companions, and cctest files") {
            val tmpRoot = Files.createTempDirectory("knode-node-disc-").toFile()
            try {
                File(tmpRoot, "root.status").writeText("test-ignored: PASS\n")
                File(tmpRoot, "parallel/parallel.status").apply {
                    parentFile.mkdirs()
                    writeText("prefix parallel\ntest-slow-fs: SLOW\n")
                }
                File(tmpRoot, "parallel/test-slow-fs.cjs").writeText("// Flags: --use_strict\n")
                File(tmpRoot, "parallel/helper_util.js").writeText("// helper")
                File(tmpRoot, "pseudo-tty/sample.js").apply {
                    parentFile.mkdirs()
                    writeText("// tty")
                }
                File(tmpRoot, "pseudo-tty/sample.out").writeText("ok\n")
                File(tmpRoot, "pseudo-tty/sample.in").writeText("input\n")
                File(tmpRoot, "cctest/test_core.cc").apply {
                    parentFile.mkdirs()
                    writeText("int main() { return 0; }")
                }

                val discovery = NodeTestDiscovery.discover(tmpRoot)
                expect(discovery.cctestFileCount).toBe(1)
                expect(discovery.tests).toHaveLength(3)

                val slowTest = discovery.tests.first { it.id == "parallel/test-slow-fs" }
                expect(slowTest.statusClassification.isSlow).toBe(true)
                expect(slowTest.flags).toEqual(listOf("--use-strict"))
                expect(slowTest.moduleFamily).toBe("slow")
                expect(slowTest.isHelperModule).toBe(false)

                val helperTest = discovery.tests.first { it.id == "parallel/helper_util" }
                expect(helperTest.isHelperModule).toBe(true)

                val ttyTest = discovery.tests.first { it.id == "pseudo-tty/sample" }
                expect(ttyTest.expectedOutFile?.name).toBe("sample.out")
                expect(ttyTest.stdinFile?.name).toBe("sample.in")

                expect { NodeTestDiscovery.classifyTier("nonexistent-suite") }.toThrow(IllegalStateException::class)
            } finally {
                tmpRoot.deleteRecursively()
            }
        }
    }

    describe("NodeSuiteConfig, NodeTestManifestReporter, and NodeOfficialTestSuiteRunner outcomes") {
        it("builds bat/exe/jar commands, loads config properties, baselines, and checks tier1 ratchet") {
            val tmpDir = Files.createTempDirectory("knode-node-cfg-").toFile()
            try {
                val cfgFile = File(tmpDir, "build/nodejs-conformance-config.properties").apply {
                    parentFile.mkdirs()
                    writeText("knode.custom.prop=hello-prop\n")
                }
                expect(cfgFile.isFile).toBe(true)
                expect(NodeSuiteConfig.resolveConfigProperty("knode.custom.prop", tmpDir)).toBe("hello-prop")

                val batCfg = NodeSuiteConfig(
                    testRoot = tmpDir,
                    njsNodeExecutable = File(tmpDir, "njs-node.bat")
                )
                expect(batCfg.buildCommand(listOf("a.js")).take(3))
                    .toEqual(listOf("cmd.exe", "/c", File(tmpDir, "njs-node.bat").absolutePath))

                val exeCfg = NodeSuiteConfig(
                    testRoot = tmpDir,
                    njsNodeExecutable = File(tmpDir, "njs-runner")
                )
                expect(exeCfg.buildCommand(listOf("a.js")))
                    .toEqual(listOf(File(tmpDir, "njs-runner").absolutePath, "a.js"))

                val missingCfg = NodeSuiteConfig(testRoot = tmpDir, njsNodeExecutable = null)
                expect { missingCfg.buildCommand(listOf("a.js")) }.toThrow(IllegalStateException::class)

                val baselineFile = File(tmpDir, "baseline.json").apply {
                    writeText(
                        """
                        {
                          "passingTestIds": ["parallel/a", "parallel/b"],
                          "minTier1PassCount": 5
                        }
                        """.trimIndent()
                    )
                }
                val baseline = NodeTestManifestReporter.loadBaseline(baselineFile)
                expect(baseline.passingTestIds).toEqual(setOf("parallel/a", "parallel/b"))
                expect(baseline.minTier1PassCount).toBe(5)
                expect(NodeTestManifestReporter.loadBaseline(File(tmpDir, "absent.json")).minTier1PassCount).toBe(0)

                val discovery = NodeTestDiscovery.discover(tmpDir)
                val emptyManifest = NodeTestManifestReporter.buildManifest(
                    discovery = discovery,
                    results = emptyList(),
                    njsExecutablePath = "njs",
                    executionMode = "tier1",
                    baseline = baseline
                )
                expect {
                    NodeTestManifestReporter.checkRegressionRatchet(emptyManifest, baseline)
                }.toThrow("fell below baseline minimum")
            } finally {
                tmpDir.deleteRecursively()
            }
        }

        it("classifies pseudo-tty win32 skips, status skips, known_issues, golden failures, and process failures") {
            val tmpRoot = Files.createTempDirectory("knode-node-runner-").toFile()
            try {
                val javaExe = resolveJavaExe()
                val cp = System.getProperty("java.class.path")
                val cfg = NodeSuiteConfig(
                    testRoot = tmpRoot,
                    njsNodeExecutable = null,
                    normalTimeoutMs = 5000L,
                    tempRootDir = File(tmpRoot, "work"),
                    reportDir = File(tmpRoot, "reports")
                )
                val runner = NodeOfficialTestSuiteRunner(cfg)

                fun mkTest(
                    id: String,
                    suite: String,
                    isKnownIssue: Boolean = false,
                    isSkip: Boolean = false,
                    allowsPass: Boolean = true,
                    allowsFail: Boolean = false,
                    outFile: File? = null
                ) = NodeDiscoveredTest(
                    id = id,
                    suite = suite,
                    tier = NodeTestTier.TIER_1_CORE,
                    moduleFamily = "assert",
                    relativePath = "$id.js",
                    scriptFile = File(tmpRoot, "$id.js").apply { parentFile.mkdirs(); writeText("// t") },
                    expectedOutFile = outFile,
                    stdinFile = null,
                    flags = emptyList(),
                    parallel = false,
                    isKnownIssue = isKnownIssue,
                    isHelperModule = false,
                    statusClassification = NodeStatusClassification(
                        outcomes = emptySet(),
                        isSlow = false,
                        isSkip = isSkip,
                        isFlaky = false,
                        allowsPass = allowsPass,
                        allowsFail = allowsFail
                    )
                )

                val win32 = NodeHostEnvironment("win32", "x64")
                val ttyRes = runner.executeSingle(mkTest("pseudo-tty/t1", "pseudo-tty"), win32)
                expect(ttyRes.outcome).toBe(NodeTestOutcomeKind.UPSTREAM_PLATFORM_SKIP)

                val statusSkipRes = runner.executeSingle(mkTest("parallel/t2", "parallel", isSkip = true), win32)
                expect(statusSkipRes.outcome).toBe(NodeTestOutcomeKind.UPSTREAM_PLATFORM_SKIP)

                fun probeCmd(mode: String): (NodeDiscoveredTest) -> List<String> = {
                    listOf(javaExe, "-cp", cp, "com.nexustools.knode.conformance.nodejs.NodeRunnerProbeMain", mode)
                }

                val knownFail = runner.executeSingle(
                    mkTest("known_issues/k1", "known_issues", isKnownIssue = true),
                    win32,
                    overrideCommandBuilder = probeCmd("fail")
                )
                expect(knownFail.outcome).toBe(NodeTestOutcomeKind.EXPECTED_KNOWN_ISSUE)

                val knownUnexpectedPass = runner.executeSingle(
                    mkTest("known_issues/k2", "known_issues", isKnownIssue = true),
                    win32,
                    overrideCommandBuilder = probeCmd("pass")
                )
                expect(knownUnexpectedPass.outcome).toBe(NodeTestOutcomeKind.FAIL)
                expect(knownUnexpectedPass.failureMessage).toContain("unexpectedly exited with 0")

                val statusExpectedFail = runner.executeSingle(
                    mkTest("parallel/t3", "parallel", allowsPass = false, allowsFail = true),
                    win32,
                    overrideCommandBuilder = probeCmd("fail")
                )
                expect(statusExpectedFail.outcome).toBe(NodeTestOutcomeKind.EXPECTED_KNOWN_ISSUE)

                val regularFail = runner.executeSingle(
                    mkTest("parallel/t4", "parallel"),
                    win32,
                    overrideCommandBuilder = probeCmd("fail")
                )
                expect(regularFail.outcome).toBe(NodeTestOutcomeKind.FAIL)
                expect(regularFail.failureMessage).toContain("Process exited with code 1")

                val expectedGolden = File(tmpRoot, "golden.out").apply { writeText("different\n") }
                val goldenMismatch = runner.executeSingle(
                    mkTest("message/m1", "message", outFile = expectedGolden),
                    win32,
                    overrideCommandBuilder = probeCmd("golden")
                )
                expect(goldenMismatch.outcome).toBe(NodeTestOutcomeKind.FAIL)
                expect(goldenMismatch.failureMessage).toContain("Golden output")
            } finally {
                tmpRoot.deleteRecursively()
            }
        }
    }
}

private fun resolveJavaExe(): String {
    val home = System.getProperty("java.home") ?: return "java"
    val win = File(home, "bin/java.exe")
    if (win.isFile) return win.absolutePath
    val unix = File(home, "bin/java")
    if (unix.isFile) return unix.absolutePath
    return "java"
}
