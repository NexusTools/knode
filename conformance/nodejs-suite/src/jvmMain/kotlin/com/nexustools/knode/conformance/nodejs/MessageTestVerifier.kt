package com.nexustools.knode.conformance.nodejs

import java.io.File

/**
 * Golden-file verifier for upstream `message/` and `pseudo-tty/` tests.
 * Normalizes CRLF to LF, ignores empty lines and valgrind prefixes (`==` or `**`),
 * substitutes `%(basename)s`, and matches line-by-line against `*` wildcards.
 */
object MessageTestVerifier {
    fun verify(
        scriptFile: File,
        expectedOutFile: File,
        stdout: String,
        stderr: String
    ): MessageTestResult {
        val expectedText = expectedOutFile.readText(Charsets.UTF_8)
        return verifyText(
            basename = scriptFile.name,
            expectedOutContent = expectedText,
            combinedOutput = stdout + stderr
        )
    }

    fun verifyText(
        basename: String,
        expectedOutContent: String,
        combinedOutput: String
    ): MessageTestResult {
        val normalizedExpected = expectedOutContent.replace("\r\n", "\n").replace('\r', '\n')
        val normalizedActual = combinedOutput.replace("\r\n", "\n").replace('\r', '\n')

        val patterns = normalizedExpected
            .split('\n')
            .filter { it.trim().isNotEmpty() }
            .map { rawLine ->
                val substituted = rawLine
                    .trimEnd()
                    .replace("%(basename)s", basename)
                    .replace("{basename}", basename)
                compileWildcardLinePattern(substituted)
            }

        val outlines = normalizedActual
            .split('\n')
            .filter { !shouldIgnoreLine(it) }
            .map { it.trimEnd() }

        if (outlines.size != patterns.size) {
            return MessageTestResult(
                matched = false,
                expectedLineCount = patterns.size,
                actualLineCount = outlines.size,
                mismatchDetail = "Golden output line count mismatch: expected ${patterns.size}, actual ${outlines.size}\n" +
                    "Actual lines:\n${outlines.joinToString("\n")}"
            )
        }

        for (i in patterns.indices) {
            val regex = patterns[i]
            val actualLine = outlines[i]
            if (!regex.matches(actualLine)) {
                return MessageTestResult(
                    matched = false,
                    expectedLineCount = patterns.size,
                    actualLineCount = outlines.size,
                    mismatchDetail = "Golden output mismatch at line ${i + 1}:\n" +
                        "  expected pattern: ${regex.pattern}\n" +
                        "  actual line     : $actualLine"
                )
            }
        }

        return MessageTestResult(
            matched = true,
            expectedLineCount = patterns.size,
            actualLineCount = outlines.size
        )
    }

    private fun shouldIgnoreLine(line: String): Boolean {
        val trimmed = line.trim()
        if (trimmed.isEmpty()) return true
        return line.startsWith("==") || line.startsWith("**")
    }

    private fun compileWildcardLinePattern(line: String): Regex {
        val sb = StringBuilder("^")
        var i = 0
        while (i < line.length) {
            val ch = line[i]
            if (ch == '*') {
                sb.append(".*")
            } else {
                sb.append(Regex.escape(ch.toString()))
            }
            i++
        }
        sb.append('$')
        return Regex(sb.toString())
    }
}
