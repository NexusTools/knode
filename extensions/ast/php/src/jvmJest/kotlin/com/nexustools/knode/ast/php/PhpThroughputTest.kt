package com.nexustools.knode.ast.php

import com.nexustools.knode.ast.source.SourceDocument
import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.JestSuiteNode
import com.nexustools.knode.jest.dsl.jestSuite
import com.nexustools.knode.nulllogger.NullLogger
import kotlin.time.TimeSource

@JestSuite
val phpThroughputSuite: JestSuiteNode = jestSuite("PhpThroughput") {
    it("meets >= 100 MB/s tokenize and >= 50 MB/s parse warm JVM throughput on a 100KB+ realistic PHP corpus") {
        val chunk = """
            #[Route('/item')]
            class ItemHandler {
                public readonly int ${'$'}id;
                public function handle(string ${'$'}input): string {
                    return match (${'$'}input) {
                        'a' => "hit:${'$'}this->id",
                        default => ${'$'}input,
                    };
                }
            }
        """.trimIndent() + "\n"
        val repeats = (105_000 / chunk.length) + 1
        val largeText = buildString(repeats * chunk.length + 16) {
            append("<?php\n")
            repeat(repeats) { append(chunk) }
        }
        expect(largeText.length).toBeGreaterThan(100_000)

        val doc = SourceDocument("large-jvm.php", largeText)
        val utf8Bytes = largeText.encodeToByteArray().size
        val batchBytes = 10.0 * utf8Bytes.toDouble()
        val batchMb = batchBytes / (1024.0 * 1024.0)

        repeat(100) {
            PhpAstLanguagePlugin.tokenize(doc)
        }
        val tokBatchMbPerSec = DoubleArray(5)
        var tokCount = 0
        for (batch in 0 until 5) {
            val tokMark = TimeSource.Monotonic.markNow()
            repeat(10) {
                tokCount = PhpAstLanguagePlugin.tokenize(doc).size
            }
            val tokNanos = tokMark.elapsedNow().inWholeNanoseconds.coerceAtLeast(1L)
            tokBatchMbPerSec[batch] = batchMb / (tokNanos.toDouble() / 1_000_000_000.0)
        }

        repeat(100) {
            PhpAstLanguagePlugin.parse(doc)
        }
        val parseBatchMbPerSec = DoubleArray(5)
        var result = PhpAstLanguagePlugin.parse(doc)
        for (batch in 0 until 5) {
            val parseMark = TimeSource.Monotonic.markNow()
            repeat(10) {
                result = PhpAstLanguagePlugin.parse(doc)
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
        NullLogger("ast", "php", "jvm-bench").info(
            "PHP JVM 100KB+ throughput:",
            "bytes=", utf8Bytes,
            "tokens=", tokCount,
            "tokBatches=[", tokBatchesFormatted, "]",
            "medianTokMbPerSec=", (medianTok * 100.0).toLong() / 100.0,
            "parseBatches=[", parseBatchesFormatted, "]",
            "medianParseMbPerSec=", (medianParse * 100.0).toLong() / 100.0
        )

        expect(tokCount).toBeGreaterThan(0)
        expect(result.hasErrors).toBe(false)
        expect(result.structuralInfo.outlineSymbols.size).toBeGreaterThan(repeats - 1)
        expect(medianTok).toBeGreaterThanOrEqual(100.0)
        expect(medianParse).toBeGreaterThanOrEqual(50.0)
    }

    it("tokenizes and parses Unicode-heavy PHP identifiers, strings, and comments accurately") {
        val uniChunk = """
            // 日本語コメント 🚀
            class ハンドラ_αβγ {
                public function compute_Δ(string ${'$'}値): string {
                    return "結果:${'$'}値 🌟";
                }
            }
        """.trimIndent() + "\n"
        val smallSrc = "<?php\n$uniChunk"
        val smallDoc = SourceDocument("unicode-check.php", smallSrc)
        val smallTokens = PhpAstLanguagePlugin.tokenize(smallDoc)
        val kinds = smallTokens.rawKinds()
        val hasClassIdent = (0 until smallTokens.size).any {
            kinds[it] == PhpTokenKind.IDENT && smallTokens.sliceAt(it, smallDoc) == "ハンドラ_αβγ"
        }
        val hasFnIdent = (0 until smallTokens.size).any {
            kinds[it] == PhpTokenKind.IDENT && smallTokens.sliceAt(it, smallDoc) == "compute_Δ"
        }
        val hasVar = (0 until smallTokens.size).any {
            kinds[it] == PhpTokenKind.VARIABLE && smallTokens.sliceAt(it, smallDoc) == "\$値"
        }
        val hasStrPart = (0 until smallTokens.size).any {
            kinds[it] == PhpTokenKind.STRING_PART && smallTokens.sliceAt(it, smallDoc).contains("🌟")
        }
        expect(hasClassIdent).toBe(true)
        expect(hasFnIdent).toBe(true)
        expect(hasVar).toBe(true)
        expect(hasStrPart).toBe(true)

        val repeats = (60_000 / uniChunk.length) + 1
        val uniText = buildString(repeats * uniChunk.length + 16) {
            append("<?php\n")
            repeat(repeats) { append(uniChunk) }
        }
        val uniDoc = SourceDocument("unicode-bench.php", uniText)
        val utf8Bytes = uniText.encodeToByteArray().size
        repeat(10) {
            PhpAstLanguagePlugin.tokenize(uniDoc)
            PhpAstLanguagePlugin.parse(uniDoc)
        }
        val tokMark = TimeSource.Monotonic.markNow()
        repeat(10) { PhpAstLanguagePlugin.tokenize(uniDoc) }
        val tokNanos = tokMark.elapsedNow().inWholeNanoseconds.coerceAtLeast(1L)
        val res = PhpAstLanguagePlugin.parse(uniDoc)
        val tokMbPerSec = ((10.0 * utf8Bytes) / (1024.0 * 1024.0)) / (tokNanos.toDouble() / 1_000_000_000.0)
        val tokRounded = (tokMbPerSec * 100.0).toLong() / 100.0
        NullLogger("ast", "php", "jvm-unicode-bench").info(
            "PHP Unicode corpus throughput:",
            "bytes=", utf8Bytes,
            "tokMbPerSec=", tokRounded
        )
        expect(res.hasErrors).toBe(false)
        expect(res.structuralInfo.outlineSymbols.size).toBeGreaterThan(repeats - 1)
    }
}
