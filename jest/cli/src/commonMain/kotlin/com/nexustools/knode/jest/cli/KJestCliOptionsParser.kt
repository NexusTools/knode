package com.nexustools.knode.jest.cli

import com.nexustools.knode.jest.runner.JestRunConfig

/**
 * Parses `kjest` CLI flags (`--testPathPattern`, `-t`/`--testNamePattern`, `-u`/`--updateSnapshot`,
 * `--bail`, `--verbose`, `--json`, `--outputFile`, `--teamcity`, `--html`, `--runInBand`,
 * `--maxWorkers`, `--watch`, `--listTests`, `--passWithNoTests`, `--help`, `--version`).
 */
object KJestCliOptionsParser {
    fun parse(args: Array<String>): KJestCliOptions = parse(args.toList())

    fun parse(args: List<String>): KJestCliOptions {
        val baseConfig = JestRunConfig.fromArgs(args)
        var showHelp = false
        var showVersion = false
        var listTests = false
        var passWithNoTests = false
        var watch = false

        var i = 0
        while (i < args.size) {
            when (val arg = args[i]) {
                "-h", "--help" -> showHelp = true
                "-v", "--version" -> showVersion = true
                "--listTests" -> listTests = true
                "--passWithNoTests" -> passWithNoTests = true
                "--watch", "--watchAll" -> watch = true
                "-t", "--testNamePattern",
                "--testPathPattern",
                "--outputFile",
                "--snapshotDir",
                "--junitXml",
                "--junitXmlDir",
                "--testTimeout",
                "--maxWorkers", "-w",
                "--seed" -> {
                    // Skip the flag's value argument so it is not misclassified.
                    if (i + 1 < args.size) i++
                }
            }
            i++
        }

        return KJestCliOptions(
            config = baseConfig,
            showHelp = showHelp,
            showVersion = showVersion,
            listTests = listTests,
            passWithNoTests = passWithNoTests,
            watch = watch
        )
    }

    fun helpText(): String = """
        kjest — knode:jest Multiplatform Test Runner

        Usage:
          kjest [options] [testPathPattern]

        Options:
          -t, --testNamePattern <regex>   Run only tests matching regex
              --testPathPattern <regex>   Run only suites matching file/name regex
          -u, --updateSnapshot            Update stored snapshots
          -b, --bail[=n]                  Stop after n failing tests (default: 1)
              --verbose                   Print individual test results for passing suites
              --json                      Output test results as JSON
              --outputFile <path>         Write JSON or HTML report to file
              --teamcity                  Emit IntelliJ TeamCity service messages
              --html                      Write self-contained HTML report
          -i, --runInBand                 Run all tests sequentially in-band
          -w, --maxWorkers <n>            Maximum concurrent test workers
              --testTimeout <ms>          Default timeout per test in milliseconds
              --snapshotDir <path>        Override snapshot output directory
              --junitXml <path>           Write combined JUnit XML report to file
              --junitXmlDir <dir>         Write per-suite JUnit XML files (TEST-*.xml) to directory
              --randomize                 Randomize suite and test execution order
              --seed <long>               Seed for randomized execution order
              --colors / --no-color       Enable or disable ANSI color output
              --listTests                 List matching tests without running them
              --passWithNoTests           Exit 0 when no tests match filters
              --watch                     Re-run suites when triggered in watch mode
          -v, --version                   Print version
          -h, --help                      Print this help message
    """.trimIndent()
}
