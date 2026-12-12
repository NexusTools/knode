package com.nexustools.knode.jest.runner

/**
 * Configuration parameters controlling Jest test filtering, timeouts, concurrency,
 * snapshots, and reporting.
 */
data class JestRunConfig(
    val testNamePattern: String? = null,
    val testPathPattern: String? = null,
    val updateSnapshots: Boolean = false,
    val bail: Int = 0,
    val timeoutMs: Long = 5000L,
    val maxWorkers: Int = 4,
    val runInBand: Boolean = false,
    val verbose: Boolean = false,
    val colors: Boolean = JestPlatformRuntime.supportsAnsiColors(),
    val randomize: Boolean = false,
    val seed: Long? = null,
    val json: Boolean = false,
    val teamcity: Boolean = false,
    val html: Boolean = false,
    val outputFile: String? = null,
    val snapshotDir: String? = null,
    val junitXmlOutputPath: String? = null,
    val junitXmlPerSuiteDir: String? = null
) {
    val isBailEnabled: Boolean
        get() = bail > 0

    companion object {
        fun fromArgs(args: List<String>): JestRunConfig {
            var testNamePattern: String? = null
            var testPathPattern: String? = null
            var updateSnapshots = false
            var bail = 0
            var timeoutMs = 5000L
            var maxWorkers = 4
            var runInBand = false
            var verbose = false
            var colors = JestPlatformRuntime.supportsAnsiColors()
            var randomize = false
            var seed: Long? = null
            var json = false
            var teamcity = false
            var html = false
            var outputFile: String? = null
            var snapshotDir: String? = null
            var junitXmlOutputPath: String? = null
            var junitXmlPerSuiteDir: String? = null

            var i = 0
            while (i < args.size) {
                val arg = args[i]
                when {
                    arg == "-t" || arg == "--testNamePattern" -> {
                        if (i + 1 < args.size) {
                            testNamePattern = args[++i]
                        }
                    }
                    arg.startsWith("--testNamePattern=") -> {
                        testNamePattern = arg.substringAfter('=')
                    }
                    arg == "--testPathPattern" -> {
                        if (i + 1 < args.size) {
                            testPathPattern = args[++i]
                        }
                    }
                    arg.startsWith("--testPathPattern=") -> {
                        testPathPattern = arg.substringAfter('=')
                    }
                    arg == "-u" || arg == "--updateSnapshot" -> {
                        updateSnapshots = true
                    }
                    arg == "--bail" || arg == "-b" -> {
                        bail = 1
                    }
                    arg.startsWith("--bail=") -> {
                        bail = arg.substringAfter('=').toIntOrNull() ?: 1
                    }
                    arg == "--testTimeout" || arg == "--timeout" -> {
                        if (i + 1 < args.size) {
                            timeoutMs = arg.let { args[++i].toLongOrNull() ?: timeoutMs }
                        }
                    }
                    arg.startsWith("--testTimeout=") || arg.startsWith("--timeout=") -> {
                        timeoutMs = arg.substringAfter('=').toLongOrNull() ?: timeoutMs
                    }
                    arg == "--maxWorkers" || arg == "-w" -> {
                        if (i + 1 < args.size) {
                            maxWorkers = args[++i].toIntOrNull()?.coerceAtLeast(1) ?: maxWorkers
                        }
                    }
                    arg.startsWith("--maxWorkers=") -> {
                        maxWorkers = arg.substringAfter('=').toIntOrNull()?.coerceAtLeast(1) ?: maxWorkers
                    }
                    arg == "--runInBand" || arg == "-i" -> {
                        runInBand = true
                    }
                    arg == "--verbose" -> {
                        verbose = true
                    }
                    arg == "--no-color" -> {
                        colors = false
                    }
                    arg == "--colors" || arg == "--color" -> {
                        colors = true
                    }
                    arg == "--randomize" -> {
                        randomize = true
                    }
                    arg == "--seed" -> {
                        if (i + 1 < args.size) {
                            seed = args[++i].toLongOrNull()
                        }
                    }
                    arg.startsWith("--seed=") -> {
                        seed = arg.substringAfter('=').toLongOrNull()
                    }
                    arg == "--json" -> {
                        json = true
                    }
                    arg == "--teamcity" -> {
                        teamcity = true
                    }
                    arg == "--html" -> {
                        html = true
                    }
                    arg == "--outputFile" -> {
                        if (i + 1 < args.size) {
                            outputFile = args[++i]
                        }
                    }
                    arg.startsWith("--outputFile=") -> {
                        outputFile = arg.substringAfter('=')
                    }
                    arg == "--snapshotDir" -> {
                        if (i + 1 < args.size) {
                            snapshotDir = args[++i]
                        }
                    }
                    arg.startsWith("--snapshotDir=") -> {
                        snapshotDir = arg.substringAfter('=')
                    }
                    arg == "--junitXml" -> {
                        if (i + 1 < args.size) {
                            junitXmlOutputPath = args[++i]
                        }
                    }
                    arg.startsWith("--junitXml=") -> {
                        junitXmlOutputPath = arg.substringAfter('=')
                    }
                    arg == "--junitXmlDir" -> {
                        if (i + 1 < args.size) {
                            junitXmlPerSuiteDir = args[++i]
                        }
                    }
                    arg.startsWith("--junitXmlDir=") -> {
                        junitXmlPerSuiteDir = arg.substringAfter('=')
                    }
                    !arg.startsWith("-") && testPathPattern == null -> {
                        testPathPattern = arg
                    }
                }
                i++
            }
            if (!teamcity && !JestPlatformRuntime.getEnv("TEAMCITY_VERSION").isNullOrBlank()) {
                teamcity = true
            }
            if (teamcity) {
                colors = false
            }
            return JestRunConfig(
                testNamePattern = testNamePattern,
                testPathPattern = testPathPattern,
                updateSnapshots = updateSnapshots,
                bail = bail,
                timeoutMs = timeoutMs,
                maxWorkers = maxWorkers,
                runInBand = runInBand,
                verbose = verbose,
                colors = colors,
                randomize = randomize,
                seed = seed,
                json = json,
                teamcity = teamcity,
                html = html,
                outputFile = outputFile,
                snapshotDir = snapshotDir,
                junitXmlOutputPath = junitXmlOutputPath,
                junitXmlPerSuiteDir = junitXmlPerSuiteDir
            )
        }
    }
}
