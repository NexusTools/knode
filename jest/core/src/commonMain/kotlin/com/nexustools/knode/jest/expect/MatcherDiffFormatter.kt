package com.nexustools.knode.jest.expect

import com.nexustools.knode.jest.snapshot.PrettyFormat

/**
 * Formats Jest-style expected/received unified diffs with optional ANSI color codes.
 */
object MatcherDiffFormatter {
    private const val GREEN = "\u001B[32m"
    private const val RED = "\u001B[31m"
    private const val DIM = "\u001B[2m"
    private const val RESET = "\u001B[0m"

    fun formatValue(value: Any?): String = PrettyFormat.format(value)

    fun formatExpectedReceived(
        matcherName: String,
        expected: Any?,
        actual: Any?,
        isNot: Boolean = false,
        colors: Boolean = true,
        includeDiff: Boolean = true
    ): String {
        val expText = PrettyFormat.format(expected)
        val actText = PrettyFormat.format(actual)
        val prefix = if (isNot) "expect(received).not.$matcherName(expected)" else "expect(received).$matcherName(expected)"
        return buildString {
            append(prefix).append('\n')
            if (isNot) {
                append("Expected: not ").append(colorize(expText, GREEN, colors)).append('\n')
                append("Received:     ").append(colorize(actText, RED, colors))
            } else if (includeDiff && (expText.contains('\n') || actText.contains('\n'))) {
                append(formatDiff(expText, actText, colors))
            } else {
                append("Expected: ").append(colorize(expText, GREEN, colors)).append('\n')
                append("Received: ").append(colorize(actText, RED, colors))
            }
        }
    }

    fun formatDiff(expectedText: String, actualText: String, colors: Boolean = true): String {
        val expLines = expectedText.replace("\r\n", "\n").split('\n')
        val actLines = actualText.replace("\r\n", "\n").split('\n')
        val n = expLines.size
        val m = actLines.size

        // Guard against quadratic DP explosion on gigantic multi-thousand-line payloads.
        if (n * m > 40_000) {
            return buildString {
                append(colorize("- Expected", GREEN, colors)).append('\n')
                for (line in expLines) append(colorize("- $line", GREEN, colors)).append('\n')
                append(colorize("+ Received", RED, colors)).append('\n')
                for (line in actLines) append(colorize("+ $line", RED, colors)).append('\n')
            }.trimEnd()
        }

        val lcs = Array(n + 1) { IntArray(m + 1) }
        for (i in n - 1 downTo 0) {
            for (j in m - 1 downTo 0) {
                lcs[i][j] = if (expLines[i] == actLines[j]) {
                    lcs[i + 1][j + 1] + 1
                } else {
                    maxOf(lcs[i + 1][j], lcs[i][j + 1])
                }
            }
        }

        val out = StringBuilder()
        out.append(colorize("- Expected", GREEN, colors)).append('\n')
        out.append(colorize("+ Received", RED, colors)).append("\n\n")

        var i = 0
        var j = 0
        while (i < n && j < m) {
            if (expLines[i] == actLines[j]) {
                out.append(colorize("  ${expLines[i]}", DIM, colors)).append('\n')
                i++
                j++
            } else if (lcs[i + 1][j] >= lcs[i][j + 1]) {
                out.append(colorize("- ${expLines[i]}", GREEN, colors)).append('\n')
                i++
            } else {
                out.append(colorize("+ ${actLines[j]}", RED, colors)).append('\n')
                j++
            }
        }
        while (i < n) {
            out.append(colorize("- ${expLines[i]}", GREEN, colors)).append('\n')
            i++
        }
        while (j < m) {
            out.append(colorize("+ ${actLines[j]}", RED, colors)).append('\n')
            j++
        }
        return out.toString().trimEnd()
    }

    private fun colorize(text: String, ansi: String, enabled: Boolean): String =
        if (enabled) "$ansi$text$RESET" else text
}
