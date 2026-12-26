package com.nexustools.knode.ast.shell

import com.nexustools.knode.ast.model.AstParseMode
import com.nexustools.knode.ast.model.AstParseOptions
import com.nexustools.knode.ast.source.SourceDocument
import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.JestSuiteNode
import com.nexustools.knode.jest.dsl.jestSuite
import com.nexustools.knode.nulllogger.NullLogger
import kotlin.time.TimeSource

@JestSuite
val shellThroughputSuite: JestSuiteNode = jestSuite("ShellThroughput") {
    it("meets >= 50 MB/s warm JVM tokenize throughput on a 100KB+ realistic Shell corpus") {
        val largeText = buildString(110_000) {
            append("#!/usr/bin/env bash\nexport APP_MODE=release\n")
            var idx = 0
            while (length < 105_000) {
                append("fn_").append(idx).append("() {\n")
                append("  local v=${'$'}{1:-ok}\n")
                append("  if [ -n \"${'$'}v\" ]; then\n")
                append("    echo \"step ").append(idx).append(" ${'$'}v\" 2>&1 | cat\n")
                append("  fi\n}\n")
                idx++
            }
        }
        expect(largeText.length).toBeGreaterThan(100_000)

        val doc = SourceDocument("large-jvm.sh", largeText)
        val utf8Bytes = largeText.encodeToByteArray().size
        val batchMb = (10.0 * utf8Bytes.toDouble()) / (1024.0 * 1024.0)

        repeat(100) {
            ShellAstLanguagePlugin.tokenize(doc)
        }
        val tokBatchMbPerSec = DoubleArray(5)
        var tokCount = 0
        for (batch in 0 until 5) {
            val mark = TimeSource.Monotonic.markNow()
            repeat(10) {
                tokCount = ShellAstLanguagePlugin.tokenize(doc).size
            }
            val nanos = mark.elapsedNow().inWholeNanoseconds.coerceAtLeast(1L)
            tokBatchMbPerSec[batch] = batchMb / (nanos.toDouble() / 1_000_000_000.0)
        }

        repeat(20) {
            ShellAstLanguagePlugin.parse(doc)
        }
        val parseMark = TimeSource.Monotonic.markNow()
        val result = ShellAstLanguagePlugin.parse(doc)
        val parseNanos = parseMark.elapsedNow().inWholeNanoseconds.coerceAtLeast(1L)
        val parseMbPerSec = (utf8Bytes.toDouble() / (1024.0 * 1024.0)) / (parseNanos.toDouble() / 1_000_000_000.0)

        val sorted = tokBatchMbPerSec.sortedArray()
        val medianTok = sorted[2]
        val tokBatchesFormatted = tokBatchMbPerSec.joinToString(", ") { "${(it * 100.0).toLong() / 100.0}" }
        NullLogger("ast", "shell", "jvm-bench").info(
            "Shell JVM 100KB+ throughput:",
            "bytes=", utf8Bytes,
            "tokens=", tokCount,
            "tokBatches=[", tokBatchesFormatted, "]",
            "medianTokMbPerSec=", (medianTok * 100.0).toLong() / 100.0,
            "parseMbPerSec=", (parseMbPerSec * 100.0).toLong() / 100.0
        )

        expect(tokCount).toBeGreaterThan(0)
        expect(result.hasErrors).toBe(false)
        expect(medianTok).toBeGreaterThanOrEqual(50.0)
    }

    it("tokenizes and parses Unicode shell comments, strings, and functions accurately") {
        val uniSh = """
            #!/usr/bin/env bash
            # 日本語コメント 🚀
            greet_user() {
              local msg="こんにちは 🌍 αβγ"
              echo "${'$'}msg"
            }
        """.trimIndent()
        val doc = SourceDocument("unicode.sh", uniSh)
        val tokens = ShellAstLanguagePlugin.tokenize(doc)
        val kinds = tokens.rawKinds()
        val hasFn = (0 until tokens.size).any {
            kinds[it] == ShellTokenKind.WORD && tokens.sliceAt(it, doc) == "greet_user"
        }
        val hasMsg = (0 until tokens.size).any {
            kinds[it] == ShellTokenKind.STRING_DOUBLE && tokens.sliceAt(it, doc).contains("🌍")
        }
        expect(hasFn).toBe(true)
        expect(hasMsg).toBe(true)
        val res = ShellAstLanguagePlugin.parse(doc, AstParseOptions(mode = AstParseMode.COMPACT_AST))
        expect(res.hasErrors).toBe(false)
        expect(res.structuralInfo.outlineSymbols).toHaveLength(1)
    }
}
