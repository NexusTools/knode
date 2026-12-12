package com.nexustools.knode.conformance.nodejs

import java.io.File

/**
 * Discovers all upstream Node.js test scripts across all 21 executable suites in `extern/node/test`
 * (plus C++ `cctest` count) with zero silent drops and attaches `.status` expectations,
 * `// Flags:`, `.out`/`.in` golden companions, and module family classification.
 */
object NodeTestDiscovery {
    val TIER_1_SUITES: Set<String> = linkedSetOf(
        "parallel",
        "sequential",
        "es-module",
        "async-hooks",
        "message",
        "wpt",
        "report",
        "abort",
        "pseudo-tty",
        "wasi",
        "known_issues"
    )

    val TIER_2_SUITES: Set<String> = linkedSetOf(
        "pummel",
        "internet",
        "benchmark",
        "doctool"
    )

    val TIER_3_SUITES: Set<String> = linkedSetOf(
        "addons",
        "node-api",
        "js-native-api",
        "tick-processor",
        "v8-updates",
        "embedding"
    )

    val ALL_EXECUTABLE_SUITES: List<String> =
        (TIER_1_SUITES + TIER_2_SUITES + TIER_3_SUITES).toList()

    private val PARALLEL_SUITES: Set<String> = setOf(
        "parallel",
        "es-module",
        "async-hooks",
        "message",
        "pseudo-tty",
        "report",
        "wasi",
        "v8-updates"
    )

    private val SCRIPT_EXTENSIONS: Set<String> = setOf("js", "mjs", "cjs")

    fun resolveDefaultTestRoot(startDir: File = File(".")): File {
        val candidates = listOfNotNull(
            System.getProperty("knode.nodejs.testRoot")?.takeIf { it.isNotBlank() }?.let { File(it) },
            System.getenv("KNODE_NODEJS_TEST_ROOT")?.takeIf { it.isNotBlank() }?.let { File(it) },
            File(startDir, "../NJS/extern/node/test"),
            File(startDir, "../../NJS/extern/node/test"),
            File(startDir, "../../../NJS/extern/node/test"),
            File(startDir, "../../GenericUI/lib/NJS/extern/node/test"),
            File(startDir, "../GenericUI/lib/NJS/extern/node/test"),
            File("D:/Projects/NJS/extern/node/test")
        )
        for (candidate in candidates) {
            val normalized = candidate.canonicalFile
            if (normalized.isDirectory && File(normalized, "parallel").isDirectory) {
                return normalized
            }
        }
        error("Could not locate upstream extern/node/test directory. Set -Pknode.nodejs.testRoot=...")
    }

    fun discover(
        testRoot: File = resolveDefaultTestRoot(),
        hostEnvironment: NodeHostEnvironment = NodeHostEnvironment.detectCurrent()
    ): NodeTestDiscoveryResult {
        require(testRoot.isDirectory) { "Node.js test root directory does not exist: ${testRoot.absolutePath}" }
        val statusParser = NodeTestStatusParser.loadFromTestRoot(testRoot)
        val discovered = mutableListOf<NodeDiscoveredTest>()
        val countsBySuite = linkedMapOf<String, Int>()
        val countsByTier = linkedMapOf(
            NodeTestTier.TIER_1_CORE to 0,
            NodeTestTier.TIER_2_AUXILIARY to 0,
            NodeTestTier.TIER_3_ABI_EXTERNAL to 0
        )

        for (suite in ALL_EXECUTABLE_SUITES) {
            val suiteDir = File(testRoot, suite)
            if (!suiteDir.isDirectory) {
                countsBySuite[suite] = 0
                continue
            }
            val tier = classifyTier(suite)
            val scriptFiles = suiteDir.walkTopDown()
                .filter { it.isFile && it.extension.lowercase() in SCRIPT_EXTENSIONS }
                .sortedBy { it.relativeTo(suiteDir).invariantSeparatorsPath }
                .toList()

            countsBySuite[suite] = scriptFiles.size
            countsByTier[tier] = (countsByTier[tier] ?: 0) + scriptFiles.size

            for (script in scriptFiles) {
                val relPath = script.relativeTo(suiteDir).invariantSeparatorsPath
                val relWithoutExt = stripExtension(relPath)
                val statusClass = statusParser.classify(suite, relWithoutExt, hostEnvironment)
                val flags = NodeTestHeaderFlagParser.parseFlags(script)
                val pairedOut = if (suite == "message" || suite == "pseudo-tty") {
                    File(script.parentFile, "${stripExtension(script.name)}.out").takeIf { it.isFile }
                } else {
                    null
                }
                val pairedIn = if (suite == "pseudo-tty") {
                    File(script.parentFile, "${stripExtension(script.name)}.in").takeIf { it.isFile }
                } else {
                    null
                }
                val isHelper = suite !in setOf("message", "pseudo-tty", "addons", "node-api", "js-native-api") &&
                    !script.name.startsWith("test-")
                discovered.add(
                    NodeDiscoveredTest(
                        id = "$suite/$relWithoutExt",
                        suite = suite,
                        tier = tier,
                        moduleFamily = extractModuleFamily(suite, script.name),
                        relativePath = "$suite/$relPath",
                        scriptFile = script,
                        expectedOutFile = pairedOut,
                        stdinFile = pairedIn,
                        flags = flags,
                        parallel = suite in PARALLEL_SUITES,
                        isKnownIssue = suite == "known_issues",
                        isHelperModule = isHelper,
                        statusClassification = statusClass
                    )
                )
            }
        }

        val cctestDir = File(testRoot, "cctest")
        val cctestCount = if (cctestDir.isDirectory) {
            cctestDir.walkTopDown()
                .count { it.isFile && it.extension.lowercase() in setOf("cc", "cpp", "c", "h") }
        } else {
            0
        }

        return NodeTestDiscoveryResult(
            testRoot = testRoot,
            hostEnvironment = hostEnvironment,
            tests = discovered,
            countsBySuite = countsBySuite,
            countsByTier = countsByTier,
            cctestFileCount = cctestCount
        )
    }

    fun classifyTier(suite: String): NodeTestTier = when (suite) {
        in TIER_1_SUITES -> NodeTestTier.TIER_1_CORE
        in TIER_2_SUITES -> NodeTestTier.TIER_2_AUXILIARY
        in TIER_3_SUITES -> NodeTestTier.TIER_3_ABI_EXTERNAL
        else -> error("Unclassified upstream Node.js test suite: '$suite'")
    }

    private fun stripExtension(path: String): String {
        val dot = path.lastIndexOf('.')
        return if (dot > path.lastIndexOf('/')) path.substring(0, dot) else path
    }

    private fun extractModuleFamily(suite: String, fileName: String): String {
        if (!fileName.startsWith("test-")) return suite
        val withoutPrefix = fileName.removePrefix("test-")
        val base = stripExtension(withoutPrefix)
        val firstSeg = base.substringBefore('-')
        return if (firstSeg.isNotEmpty()) firstSeg else suite
    }
}
