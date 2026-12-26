package com.nexustools.knode.ast.dart

import com.nexustools.knode.ast.source.SourceDocument
import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.JestSuiteNode
import com.nexustools.knode.jest.dsl.jestSuite
import com.nexustools.knode.nulllogger.NullLogger
import kotlin.time.TimeSource

@JestSuite
val dartThroughputSuite: JestSuiteNode = jestSuite("DartThroughput") {
    it("meets >= 50 MB/s warm JVM tokenize throughput on a 100KB+ realistic Dart corpus") {
        val chunk = """
            class ServiceItem {
              final int id;
              final String? label;
              const ServiceItem(this.id, {this.label});
              int compute(int a, int b) {
                final res = a * 2 + b + (label?.length ?? 0);
                return res;
              }
            }
        """.trimIndent() + "\n"
        val repeats = (105_000 / chunk.length) + 1
        val largeText = buildString(repeats * chunk.length) {
            repeat(repeats) { append(chunk) }
        }
        expect(largeText.length).toBeGreaterThan(100_000)

        val doc = SourceDocument("large-jvm.dart", largeText)
        val utf8Bytes = largeText.encodeToByteArray().size
        val batchBytes = 10.0 * utf8Bytes.toDouble()
        val batchMb = batchBytes / (1024.0 * 1024.0)

        repeat(100) {
            DartAstLanguagePlugin.tokenize(doc)
        }
        val tokBatchMbPerSec = DoubleArray(5)
        var tokCount = 0
        for (batch in 0 until 5) {
            val tokMark = TimeSource.Monotonic.markNow()
            repeat(10) {
                tokCount = DartAstLanguagePlugin.tokenize(doc).size
            }
            val tokNanos = tokMark.elapsedNow().inWholeNanoseconds.coerceAtLeast(1L)
            tokBatchMbPerSec[batch] = batchMb / (tokNanos.toDouble() / 1_000_000_000.0)
        }

        repeat(100) {
            DartAstLanguagePlugin.parse(doc)
        }
        val parseBatchMbPerSec = DoubleArray(5)
        var result = DartAstLanguagePlugin.parse(doc)
        for (batch in 0 until 5) {
            val parseMark = TimeSource.Monotonic.markNow()
            repeat(10) {
                result = DartAstLanguagePlugin.parse(doc)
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
        NullLogger("ast", "dart", "jvm-bench").info(
            "Dart JVM 100KB+ throughput:",
            "bytes=", utf8Bytes,
            "tokens=", tokCount,
            "tokBatches=[", tokBatchesFormatted, "]",
            "medianTokMbPerSec=", (medianTok * 100.0).toLong() / 100.0,
            "parseBatches=[", parseBatchesFormatted, "]",
            "medianParseMbPerSec=", (medianParse * 100.0).toLong() / 100.0
        )

        expect(tokCount).toBeGreaterThan(0)
        expect(result.hasErrors).toBe(false)
        expect(result.structuralInfo.outlineSymbols.size).toBe(repeats)
        expect(medianTok).toBeGreaterThanOrEqual(50.0)
    }

    it("tokenizes and parses strings, interpolation, comments, and null-safety accurately") {
        val uniChunk = """
            // 日本語コメント 🚀
            String greet(String name, {int count = 1}) {
              final msg = 'こんにちは 🌍 ${'$'}name';
              return '${'$'}msg (${'$'}{count + 1})';
            }
        """.trimIndent() + "\n"
        val doc = SourceDocument("unicode-check.dart", uniChunk)
        val tokens = DartAstLanguagePlugin.tokenize(doc)
        val kinds = tokens.rawKinds()
        val hasInterp = (0 until tokens.size).any { kinds[it] == DartTokenKind.INTERP_START }
        val hasStr = (0 until tokens.size).any {
            kinds[it] == DartTokenKind.STRING_PART && tokens.sliceAt(it, doc).contains("🌍")
        }
        expect(hasInterp).toBe(true)
        expect(hasStr).toBe(true)

        val res = DartAstLanguagePlugin.parse(doc)
        expect(res.hasErrors).toBe(false)
        expect(res.structuralInfo.outlineSymbols.any { it.name == "greet" }).toBe(true)
    }
}
