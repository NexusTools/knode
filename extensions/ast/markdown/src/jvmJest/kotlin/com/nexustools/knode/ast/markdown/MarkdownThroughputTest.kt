package com.nexustools.knode.ast.markdown

import com.nexustools.knode.ast.model.AstParseMode
import com.nexustools.knode.ast.model.AstParseOptions
import com.nexustools.knode.ast.source.SourceDocument
import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.JestSuiteNode
import com.nexustools.knode.jest.dsl.jestSuite
import com.nexustools.knode.nulllogger.NullLogger
import kotlin.time.TimeSource

@JestSuite
val markdownThroughputSuite: JestSuiteNode = jestSuite("MarkdownThroughput") {
    it("meets >= 50 MB/s warm JVM tokenize throughput on a 100KB+ realistic Markdown corpus") {
        val chunk = """
            ## Section Header

            Paragraph with **bold text**, *italic emphasis*, `inline_code`, and a [reference link](https://example.org/docs).

            - [x] Completed benchmark task
            - [ ] Pending follow-up task

            ```kotlin
            fun compute(x: Int): Int = x * 2
            ```
        """.trimIndent() + "\n\n"
        val repeats = (105_000 / chunk.length) + 1
        val largeText = buildString(repeats * chunk.length + 32) {
            append("# Document Root\n\n")
            repeat(repeats) { append(chunk) }
        }
        expect(largeText.length).toBeGreaterThan(100_000)

        val doc = SourceDocument("large-jvm.md", largeText)
        val utf8Bytes = largeText.encodeToByteArray().size
        val batchMb = (10.0 * utf8Bytes.toDouble()) / (1024.0 * 1024.0)

        repeat(100) {
            MarkdownAstLanguagePlugin.tokenize(doc)
        }
        val tokBatchMbPerSec = DoubleArray(5)
        var tokCount = 0
        for (batch in 0 until 5) {
            val mark = TimeSource.Monotonic.markNow()
            repeat(10) {
                tokCount = MarkdownAstLanguagePlugin.tokenize(doc).size
            }
            val nanos = mark.elapsedNow().inWholeNanoseconds.coerceAtLeast(1L)
            tokBatchMbPerSec[batch] = batchMb / (nanos.toDouble() / 1_000_000_000.0)
        }

        repeat(20) {
            MarkdownAstLanguagePlugin.parse(doc)
        }
        val parseMark = TimeSource.Monotonic.markNow()
        val result = MarkdownAstLanguagePlugin.parse(doc)
        val parseNanos = parseMark.elapsedNow().inWholeNanoseconds.coerceAtLeast(1L)
        val parseMbPerSec = (utf8Bytes.toDouble() / (1024.0 * 1024.0)) / (parseNanos.toDouble() / 1_000_000_000.0)

        val sorted = tokBatchMbPerSec.sortedArray()
        val medianTok = sorted[2]
        val tokBatchesFormatted = tokBatchMbPerSec.joinToString(", ") { "${(it * 100.0).toLong() / 100.0}" }
        NullLogger("ast", "markdown", "jvm-bench").info(
            "Markdown JVM 100KB+ throughput:",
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

    it("tokenizes and parses Unicode headings, links, and fenced code blocks accurately") {
        val uniMd = """
            # 日本語タイトル 🚀

            本文 **強調 αβγ** と [リンク](https://example.org/日本語) の確認。

            ```kotlin
            val greeting = "こんにちは 🌍"
            ```
        """.trimIndent()
        val doc = SourceDocument("unicode.md", uniMd)
        val tokens = MarkdownAstLanguagePlugin.tokenize(doc)
        val kinds = tokens.rawKinds()
        val hasHeading = (0 until tokens.size).any { kinds[it] == MarkdownTokenKind.ATX_HEADING }
        val hasText = (0 until tokens.size).any {
            kinds[it] == MarkdownTokenKind.TEXT && tokens.sliceAt(it, doc).contains("日本語タイトル")
        }
        expect(hasHeading).toBe(true)
        expect(hasText).toBe(true)
        val res = MarkdownAstLanguagePlugin.parse(doc, AstParseOptions(mode = AstParseMode.COMPACT_AST))
        expect(res.hasErrors).toBe(false)
        expect(res.structuralInfo.outlineSymbols).toHaveLength(1)
        expect(res.structuralInfo.outlineSymbols[0].name).toBe("日本語タイトル 🚀")
    }
}
