package com.nexustools.knode.conformance.nodejs

import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.jestSuite
import java.io.File
import java.nio.file.Files

/**
 * Official Node.js Self-Test Suite conformance verification spec using `knode:jest`.
 *
 * Always validates complete discovery of all 3,915 scripts across 21 upstream suites,
 * `.status` predicate parsing, `// Flags:` header extraction, `MessageTestVerifier`,
 * manifest/ratchet reporting, and `NodeOfficialTestSuiteRunner` process isolation/watchdog.
 *
 * When `-Pknode.nodejs.tier=tier1` or `all` is requested (or when `njsNodeExecutable` is built
 * in `sample` mode), executes upstream scripts against the configured NJS `:app` launcher and
 * writes `build/reports/nodejs-conformance/manifest.json`.
 */
@JestSuite("NodeOfficialTestSuite")
val nodeOfficialSuiteJestSpec = jestSuite("NodeOfficialTestSuite") {
    describe("Upstream extern/node/test discovery and metadata parsers") {
        it("discovers all 3915 scripts across all 21 executable directories with zero silent drops") {
            val testRoot = NodeTestDiscovery.resolveDefaultTestRoot()
            val discovery = NodeTestDiscovery.discover(testRoot)

            expect(discovery.countsBySuite.keys.toList()).toEqual(NodeTestDiscovery.ALL_EXECUTABLE_SUITES)
            expect(discovery.countsBySuite.size).toBe(21)
            expect(discovery.countsBySuite["parallel"]).toBe(3091)
            expect(discovery.countsBySuite["sequential"]).toBe(160)
            expect(discovery.countsBySuite["es-module"]).toBe(109)
            expect(discovery.countsBySuite["async-hooks"]).toBe(91)
            expect(discovery.countsBySuite["message"]).toBe(70)
            expect(discovery.countsBySuite["pummel"]).toBe(58)
            expect(discovery.countsBySuite["pseudo-tty"]).toBe(36)
            expect(discovery.countsBySuite["internet"]).toBe(31)
            expect(discovery.countsBySuite["wpt"]).toBe(20)
            expect(discovery.countsBySuite["report"]).toBe(17)
            expect(discovery.countsBySuite["known_issues"]).toBe(16)
            expect(discovery.countsBySuite["abort"]).toBe(10)
            expect(discovery.countsBySuite["wasi"]).toBe(10)
            expect(discovery.countsBySuite["benchmark"]).toBe(36)
            expect(discovery.countsBySuite["doctool"]).toBe(7)
            expect(discovery.countsBySuite["tick-processor"]).toBe(7)
            expect(discovery.countsBySuite["v8-updates"]).toBe(2)
            expect(discovery.countsBySuite["embedding"]).toBe(1)
            expect(discovery.countsBySuite["addons"]).toBe(61)
            expect(discovery.countsBySuite["node-api"]).toBe(39)
            expect(discovery.countsBySuite["js-native-api"]).toBe(43)
            expect(discovery.tests.size).toBe(3915)
            expect(discovery.countsByTier[NodeTestTier.TIER_1_CORE]).toBe(3630)
            expect(discovery.countsByTier[NodeTestTier.TIER_2_AUXILIARY]).toBe(132)
            expect(discovery.countsByTier[NodeTestTier.TIER_3_ABI_EXTERNAL]).toBe(153)

            val messageTests = discovery.tests.filter { it.suite == "message" }
            expect(messageTests.all { it.expectedOutFile != null }).toBe(true)
        }

        it("parses upstream root.status and suite .status predicates accurately") {
            val testRoot = NodeTestDiscovery.resolveDefaultTestRoot()
            val parser = NodeTestStatusParser.loadFromTestRoot(testRoot)

            val winX64 = NodeHostEnvironment(system = "win32", arch = "x64", mode = "debug")
            val armLinux = NodeHostEnvironment(system = "linux", arch = "arm64", mode = "release")
            val macOs = NodeHostEnvironment(system = "darwin", arch = "arm64", mode = "release")

            val slowEntry = parser.classify("parallel", "test-buffer-indexof", winX64)
            expect(slowEntry.isSlow).toBe(true)
            expect(slowEntry.allowsPass).toBe(true)

            val winFlaky = parser.classify("parallel", "test-crypto-keygen", winX64)
            expect(winFlaky.isFlaky).toBe(true)
            expect(winFlaky.allowsPass).toBe(true)

            val armSkip = parser.classify("parallel", "test-crypto-dh-stateless", armLinux)
            expect(armSkip.isSkip).toBe(true)

            val macFlaky = parser.classify("parallel", "test-http-server-headers-timeout-keepalive", macOs)
            expect(macFlaky.isFlaky).toBe(true)

            val knownIssueSkip = parser.classify("known_issues", "test-vm-timeout-escape-queuemicrotask", winX64)
            expect(knownIssueSkip.isSkip).toBe(true)
        }

        it("extracts // Flags: from first 2048 bytes and normalizes underscores to hyphens") {
            val header = """
                'use strict';
                // Flags: --expose_gc --use_strict --max-old-space-size=512
                const common = require('../common');
            """.trimIndent()
            val parsed = NodeTestHeaderFlagParser.parseFlagsFromSource(header)
            expect(parsed).toEqual(listOf("--expose-gc", "--use-strict", "--max-old-space-size=512"))

            val testRoot = NodeTestDiscovery.resolveDefaultTestRoot()
            val discovery = NodeTestDiscovery.discover(testRoot)
            val flaggedCount = discovery.tests.count { it.flags.isNotEmpty() }
            expect(flaggedCount).toBeGreaterThanOrEqual(450)
        }

        it("matches message and pseudo-tty golden .out files with CRLF normalization and * wildcards") {
            val testRoot = NodeTestDiscovery.resolveDefaultTestRoot()
            val outFile = File(testRoot, "message/hello_world.out")
            val scriptFile = File(testRoot, "message/hello_world.js")
            val ok = MessageTestVerifier.verify(scriptFile, outFile, "hello world\r\n", "")
            expect(ok.matched).toBe(true)

            val wildcard = MessageTestVerifier.verifyText(
                basename = "eval_messages.js",
                expectedOutContent = "Error: boom\n    at new Script (node:vm:*:*)\nNode.js *\n",
                combinedOutput = "==123== ignored\r\n\r\nError: boom\r\n    at new Script (node:vm:42:9)\r\nNode.js v20.0.0\r\n"
            )
            expect(wildcard.matched).toBe(true)

            val mismatch = MessageTestVerifier.verifyText(
                basename = "sample.js",
                expectedOutContent = "expected line\n",
                combinedOutput = "different line\n"
            )
            expect(mismatch.matched).toBe(false)
            expect(mismatch.mismatchDetail).toBeNotNull()
        }
    }

    describe("NodeOfficialTestSuiteRunner process isolation, watchdogs, and ratchet") {
        it("rejects host node or node.exe strictly and builds NJS launcher commands cleanly") {
            expect {
                NodeSuiteConfig.validateNotHostNode(File("C:/Program Files/nodejs/node.exe"))
            }.toThrow("Anti-cheating violation")

            expect {
                NodeSuiteConfig.validateNotHostNode(File("/usr/local/bin/node"))
            }.toThrow("Anti-cheating violation")

            val fakeJarCfg = NodeSuiteConfig(
                testRoot = NodeTestDiscovery.resolveDefaultTestRoot(),
                njsNodeExecutable = File("D:/IdeaProjects/GenericUI/lib/NJS/app/build/libs/app-1.0-standalone.jar")
            )
            val cmd = fakeJarCfg.buildCommand(listOf("--expose-gc", "test.js"))
            expect(cmd.contains("com.nexustools.njs.NodeJS")).toBe(true)
            expect(cmd.takeLast(2)).toEqual(listOf("--expose-gc", "test.js"))
        }

        it("executes isolated workers, clears NODE_OPTIONS, detects # SKIP, and kills timed-out trees") {
            val tmpRoot = Files.createTempDirectory("knode-runner-selftest-").toFile()
            try {
                val javaExe = resolveCurrentJavaExecutable()
                val classpath = System.getProperty("java.class.path")
                val testRoot = NodeTestDiscovery.resolveDefaultTestRoot()
                val cfg = NodeSuiteConfig(
                    testRoot = testRoot,
                    njsNodeExecutable = null,
                    maxWorkers = 2,
                    normalTimeoutMs = 3_000L,
                    slowTimeoutMs = 5_000L,
                    tempRootDir = File(tmpRoot, "work"),
                    reportDir = File(tmpRoot, "reports")
                )
                val runner = NodeOfficialTestSuiteRunner(cfg)

                fun syntheticTest(
                    id: String,
                    parallel: Boolean,
                    tier: NodeTestTier = NodeTestTier.TIER_1_CORE
                ): NodeDiscoveredTest = NodeDiscoveredTest(
                    id = id,
                    suite = if (tier == NodeTestTier.TIER_3_ABI_EXTERNAL) "addons" else if (parallel) "parallel" else "sequential",
                    tier = tier,
                    moduleFamily = "assert",
                    relativePath = "$id.js",
                    scriptFile = File(tmpRoot, "$id.js").apply { parentFile.mkdirs(); writeText("// probe") },
                    expectedOutFile = null,
                    stdinFile = null,
                    flags = listOf("--probe-flag"),
                    parallel = parallel,
                    isKnownIssue = false,
                    isHelperModule = false,
                    statusClassification = NodeStatusClassification(
                        outcomes = setOf(NodeStatusOutcome.PASS),
                        isSlow = false,
                        isSkip = false,
                        isFlaky = false,
                        allowsPass = true,
                        allowsFail = false
                    )
                )

                val tPass = syntheticTest("parallel/test-probe-pass", parallel = true)
                val tSkip = syntheticTest("parallel/test-probe-skip", parallel = true)
                val tTimeout = syntheticTest("sequential/test-probe-timeout", parallel = false)
                val tAbi = syntheticTest("addons/test-probe-abi/test", parallel = false, tier = NodeTestTier.TIER_3_ABI_EXTERNAL)

                val results = runner.runTests(listOf(tPass, tSkip, tTimeout, tAbi)) { test ->
                    val mode = when (test.id) {
                        "parallel/test-probe-pass" -> "pass"
                        "parallel/test-probe-skip" -> "skip"
                        else -> "sleep"
                    }
                    listOf(
                        javaExe,
                        "-cp",
                        classpath,
                        "com.nexustools.knode.conformance.nodejs.NodeRunnerProbeMain",
                        mode
                    ) + test.flags
                }

                val byId = results.associateBy { it.test.id }
                val passRes = byId.getValue("parallel/test-probe-pass")
                expect(passRes.outcome).toBe(NodeTestOutcomeKind.PASS)
                val normalizedOut = passRes.stdout.replace("\r\n", "\n")
                expect(normalizedOut).toContain("NODE_OPTIONS=\n")
                expect(normalizedOut).toContain("NODE_PATH_PRESENT=false")
                expect(normalizedOut).toContain("ARGS=--probe-flag")
                expect(normalizedOut).toContain("PARALLEL=1")

                val skipRes = byId.getValue("parallel/test-probe-skip")
                expect(skipRes.outcome).toBe(NodeTestOutcomeKind.UPSTREAM_PLATFORM_SKIP)
                expect(skipRes.skipReason).toContain("POSIX chmod semantics unavailable on host")

                val timeoutRes = byId.getValue("sequential/test-probe-timeout")
                expect(timeoutRes.outcome).toBe(NodeTestOutcomeKind.TIMEOUT)

                val abiRes = byId.getValue("addons/test-probe-abi/test")
                expect(abiRes.outcome).toBe(NodeTestOutcomeKind.ABI_EXTERNAL)

                val discovery = NodeTestDiscovery.discover(testRoot)
                val manifest = NodeTestManifestReporter.buildManifest(
                    discovery = discovery,
                    results = results,
                    njsExecutablePath = "probe-self-test",
                    executionMode = "self-test",
                    baseline = NodeConformanceBaseline(passingTestIds = setOf("parallel/test-probe-pass"))
                )
                NodeTestManifestReporter.checkRegressionRatchet(
                    manifest,
                    NodeConformanceBaseline(passingTestIds = setOf("parallel/test-probe-pass"))
                )
                val written = NodeTestManifestReporter.writeReports(manifest, cfg.reportDir)
                expect(written.isFile).toBe(true)
                expect(written.readText()).toContain("\"totalDiscoveredScripts\": 3915")

                expect {
                    val regressedManifest = NodeTestManifestReporter.buildManifest(
                        discovery = discovery,
                        results = results,
                        njsExecutablePath = "probe-self-test",
                        executionMode = "self-test",
                        baseline = NodeConformanceBaseline(passingTestIds = setOf("sequential/test-probe-timeout"))
                    )
                    NodeTestManifestReporter.checkRegressionRatchet(
                        regressedManifest,
                        NodeConformanceBaseline(passingTestIds = setOf("sequential/test-probe-timeout"))
                    )
                }.toThrow("regression ratchet failed")
            } finally {
                tmpRoot.deleteRecursively()
            }
        }
    }

    describe("Configured NJS + knode execution mode (sample | tier1 | all)") {
        it("runs upstream scripts according to -Pknode.nodejs.tier without hanging CI", timeoutMs = 3_600_000L) {
            val tierProp = (NodeSuiteConfig.resolveConfigProperty("knode.nodejs.tier") ?: "sample").lowercase()
            val config = NodeSuiteConfig()
            val runner = NodeOfficialTestSuiteRunner(config)
            val discovery = runner.discover()
            val exe = config.njsNodeExecutable

            if ((tierProp == "tier1" || tierProp == "all") && (exe == null || !exe.isFile)) {
                error(
                    "Requested -Pknode.nodejs.tier=$tierProp, but NJS :app executable/JAR was not found. " +
                        "Build GenericUI :lib:NJS:app:fatJar or pass -Pknode.njs.executable=..."
                )
            }

            if (exe == null || !exe.isFile) {
                val abiOnlyResults = discovery.tests
                    .filter { it.tier == NodeTestTier.TIER_3_ABI_EXTERNAL }
                    .map { test ->
                        NodeTestExecutionResult(
                            test = test,
                            outcome = NodeTestOutcomeKind.ABI_EXTERNAL,
                            exitCode = null,
                            durationMs = 0L,
                            stdout = "",
                            stderr = "",
                            skipReason = "Tier 3 native C++/V8/N-API ABI suite (${test.suite})"
                        )
                    }
                val manifest = NodeTestManifestReporter.buildManifest(
                    discovery = discovery,
                    results = abiOnlyResults,
                    njsExecutablePath = "<pending-njs-app-fatJar>",
                    executionMode = "discovery-sample"
                )
                val outFile = NodeTestManifestReporter.writeReports(manifest, config.reportDir)
                expect(outFile.isFile).toBe(true)
                expect(manifest.totalDiscoveredScripts).toBe(3915)
                return@it
            }

            val selectedTests = when (tierProp) {
                "tier1" -> discovery.tests.filter {
                    it.tier == NodeTestTier.TIER_1_CORE || it.tier == NodeTestTier.TIER_3_ABI_EXTERNAL
                }
                "all" -> discovery.tests
                else -> {
                    val sampleIds = setOf(
                        "message/hello_world",
                        "parallel/test-assert-fail",
                        "parallel/test-path-join",
                        "parallel/test-buffer-alloc",
                        "parallel/test-events-once"
                    )
                    val matched = discovery.tests.filter { it.id in sampleIds }
                    if (matched.isNotEmpty()) matched else discovery.tests.take(5)
                }
            }

            val baseline = NodeTestManifestReporter.loadBaseline(config.baselineFile)
            val results = runner.runTests(selectedTests, discovery.hostEnvironment)
            val manifest = NodeTestManifestReporter.buildManifest(
                discovery = discovery,
                results = results,
                njsExecutablePath = exe.absolutePath,
                executionMode = tierProp,
                baseline = baseline
            )
            val reportFile = NodeTestManifestReporter.writeReports(manifest, config.reportDir)
            expect(reportFile.isFile).toBe(true)
            NodeTestManifestReporter.checkRegressionRatchet(manifest, baseline)

            if (tierProp == "tier1" || tierProp == "all") {
                val unexpectedFailures = results.filter {
                    it.test.tier == NodeTestTier.TIER_1_CORE &&
                        (it.outcome == NodeTestOutcomeKind.FAIL || it.outcome == NodeTestOutcomeKind.TIMEOUT)
                }
                expect(unexpectedFailures).toHaveLength(0)
            }
        }
    }
}

private fun resolveCurrentJavaExecutable(): String {
    val home = System.getProperty("java.home") ?: return "java"
    val win = File(home, "bin/java.exe")
    if (win.isFile) return win.absolutePath
    val unix = File(home, "bin/java")
    if (unix.isFile) return unix.absolutePath
    return "java"
}
