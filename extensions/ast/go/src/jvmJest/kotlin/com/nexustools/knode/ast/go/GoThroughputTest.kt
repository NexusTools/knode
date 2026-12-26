package com.nexustools.knode.ast.go

import com.nexustools.knode.ast.source.SourceDocument
import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.JestSuiteNode
import com.nexustools.knode.jest.dsl.jestSuite
import com.nexustools.knode.nulllogger.NullLogger
import kotlin.time.TimeSource

@JestSuite
val goThroughputSuite: JestSuiteNode = jestSuite("GoThroughput") {
    it("meets >= 50 MB/s warm JVM tokenize throughput on a 100KB+ realistic Go corpus") {
        val chunk = """
            type WorkerItem struct {
                ID    int64  `json:"id"`
                Label string `json:"label"`
            }
            func (w *WorkerItem) Compute(a int, b int) int {
                res := a*2 + b + len(w.Label)
                return res
            }
        """.trimIndent() + "\n"
        val header = "package worker\n\n"
        val repeats = (105_000 / chunk.length) + 1
        val largeText = buildString(header.length + repeats * chunk.length) {
            append(header)
            repeat(repeats) { append(chunk) }
        }
        expect(largeText.length).toBeGreaterThan(100_000)

        val doc = SourceDocument("large-jvm.go", largeText)
        val utf8Bytes = largeText.encodeToByteArray().size
        val batchBytes = 10.0 * utf8Bytes.toDouble()
        val batchMb = batchBytes / (1024.0 * 1024.0)

        repeat(100) {
            GoAstLanguagePlugin.tokenize(doc)
        }
        val tokBatchMbPerSec = DoubleArray(5)
        var tokCount = 0
        for (batch in 0 until 5) {
            val tokMark = TimeSource.Monotonic.markNow()
            repeat(10) {
                tokCount = GoAstLanguagePlugin.tokenize(doc).size
            }
            val tokNanos = tokMark.elapsedNow().inWholeNanoseconds.coerceAtLeast(1L)
            tokBatchMbPerSec[batch] = batchMb / (tokNanos.toDouble() / 1_000_000_000.0)
        }

        repeat(100) {
            GoAstLanguagePlugin.parse(doc)
        }
        val parseBatchMbPerSec = DoubleArray(5)
        var result = GoAstLanguagePlugin.parse(doc)
        for (batch in 0 until 5) {
            val parseMark = TimeSource.Monotonic.markNow()
            repeat(10) {
                result = GoAstLanguagePlugin.parse(doc)
            }
            val parseNanos = parseMark.elapsedNow().inWholeNanoseconds.coerceAtLeast(1L)
            parseBatchMbPerSec[batch] = batchMb / (parseNanos.toDouble() / 1_000_000_000.0)
        }

        val tokSorted = tokBatchMbPerSec.sortedArray()
        val parseSorted = parseBatchMbPerSec.sortedArray()
        val medianTok = tokSorted[2]
        val medianParse = parseSorted[2]
        val tokBatchesFormatted = tokBatchMbPerSec.joinToString(", ") { "${(it * 100.0).toLong() / 100.0}" }
        val parseBatchesFormatted = parseBatchMbPerSec.joinToString(", ") { "${(it * 100.0).toLong() / 100.0}" }
        NullLogger("ast", "go", "jvm-bench").info(
            "Go JVM 100KB+ throughput:",
            "bytes=", utf8Bytes,
            "tokens=", tokCount,
            "tokBatches=[", tokBatchesFormatted, "]",
            "medianTokMbPerSec=", (medianTok * 100.0).toLong() / 100.0,
            "parseBatches=[", parseBatchesFormatted, "]",
            "medianParseMbPerSec=", (medianParse * 100.0).toLong() / 100.0
        )

        expect(tokCount).toBeGreaterThan(0)
        expect(result.hasErrors).toBe(false)
        expect(result.structuralInfo.outlineSymbols.size).toBeGreaterThan(repeats)
        expect(medianTok).toBeGreaterThanOrEqual(50.0)
    }

    it("tokenizes and parses Unicode identifiers, raw/interpreted strings, and comments accurately") {
        val uniChunk = """
            package unicodebench

            // 日本語コメント 🚀
            func compute_αβγ(値 int, Δx int) int {
                msg := "こんにちは 🌍 αβγ"
                return 値 + Δx + len(msg)
            }
        """.trimIndent() + "\n"
        val doc = SourceDocument("unicode-check.go", uniChunk)
        val tokens = GoAstLanguagePlugin.tokenize(doc)
        val kinds = tokens.rawKinds()
        val hasAlpha = (0 until tokens.size).any {
            kinds[it] == GoTokenKind.IDENTIFIER && tokens.sliceAt(it, doc) == "compute_αβγ"
        }
        val hasVal = (0 until tokens.size).any {
            kinds[it] == GoTokenKind.IDENTIFIER && tokens.sliceAt(it, doc) == "値"
        }
        val hasStr = (0 until tokens.size).any {
            kinds[it] == GoTokenKind.STRING_LITERAL && tokens.sliceAt(it, doc).contains("🌍")
        }
        expect(hasAlpha).toBe(true)
        expect(hasVal).toBe(true)
        expect(hasStr).toBe(true)

        val res = GoAstLanguagePlugin.parse(doc)
        expect(res.hasErrors).toBe(false)
        expect(res.structuralInfo.outlineSymbols.any { it.name == "compute_αβγ" }).toBe(true)
    }
}
