package com.nexustools.knode.ast.kotlin

import com.nexustools.knode.ast.source.SourceDocument
import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.JestSuiteNode
import com.nexustools.knode.jest.dsl.jestSuite
import com.nexustools.knode.nulllogger.NullLogger
import kotlin.time.TimeSource

@JestSuite
val kotlinThroughputSuite: JestSuiteNode = jestSuite("KotlinThroughput") {
    it("meets >= 100 MB/s tokenize and >= 50 MB/s parse warm JVM throughput on a 100KB+ realistic Kotlin corpus") {
        val chunk = """
            @Composable
            data class UiRowModel(val id: Int, val label: String) {
                fun renderSummary(): String {
                    val s = "Item #${'$'}id: ${'$'}{label.uppercase()}"
                    return s
                }
            }
        """.trimIndent() + "\n"
        val repeats = (105_000 / chunk.length) + 1
        val largeText = buildString(repeats * chunk.length) {
            repeat(repeats) { append(chunk) }
        }
        expect(largeText.length).toBeGreaterThan(100_000)

        val doc = SourceDocument("LargeJvm.kt", largeText)
        val utf8Bytes = largeText.encodeToByteArray().size
        val batchBytes = 10.0 * utf8Bytes.toDouble()
        val batchMb = batchBytes / (1024.0 * 1024.0)

        repeat(100) {
            KotlinAstLanguagePlugin.tokenize(doc)
        }
        val tokBatchMbPerSec = DoubleArray(5)
        var tokCount = 0
        for (batch in 0 until 5) {
            val tokMark = TimeSource.Monotonic.markNow()
            repeat(10) {
                tokCount = KotlinAstLanguagePlugin.tokenize(doc).size
            }
            val tokNanos = tokMark.elapsedNow().inWholeNanoseconds.coerceAtLeast(1L)
            tokBatchMbPerSec[batch] = batchMb / (tokNanos.toDouble() / 1_000_000_000.0)
        }

        repeat(100) {
            KotlinAstLanguagePlugin.parse(doc)
        }
        val parseBatchMbPerSec = DoubleArray(5)
        var result = KotlinAstLanguagePlugin.parse(doc)
        for (batch in 0 until 5) {
            val parseMark = TimeSource.Monotonic.markNow()
            repeat(10) {
                result = KotlinAstLanguagePlugin.parse(doc)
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
        NullLogger("ast", "kotlin", "jvm-bench").info(
            "Kotlin JVM 100KB+ throughput:",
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

    it("tokenizes and parses Unicode-heavy Kotlin identifiers, strings, and comments accurately") {
        val uniChunk = """
            // 日本語コメント 🚀
            data class 項目データ(val αβγ: String) {
                fun 計算_Δ(値: Int): String {
                    return "結果: ${'$'}αβγ 🌟 (${'$'}値)"
                }
            }
        """.trimIndent() + "\n"
        val smallDoc = SourceDocument("UnicodeCheck.kt", uniChunk)
        val smallTokens = KotlinAstLanguagePlugin.tokenize(smallDoc)
        val kinds = smallTokens.rawKinds()
        val hasClassIdent = (0 until smallTokens.size).any {
            kinds[it] == KotlinTokenKind.IDENT && smallTokens.sliceAt(it, smallDoc) == "項目データ"
        }
        val hasParamIdent = (0 until smallTokens.size).any {
            kinds[it] == KotlinTokenKind.IDENT && smallTokens.sliceAt(it, smallDoc) == "αβγ"
        }
        val hasFnIdent = (0 until smallTokens.size).any {
            kinds[it] == KotlinTokenKind.IDENT && smallTokens.sliceAt(it, smallDoc) == "計算_Δ"
        }
        val hasStrPart = (0 until smallTokens.size).any {
            kinds[it] == KotlinTokenKind.STRING_PART && smallTokens.sliceAt(it, smallDoc).contains("🌟")
        }
        expect(hasClassIdent).toBe(true)
        expect(hasParamIdent).toBe(true)
        expect(hasFnIdent).toBe(true)
        expect(hasStrPart).toBe(true)

        val repeats = (60_000 / uniChunk.length) + 1
        val uniText = buildString(repeats * uniChunk.length) {
            repeat(repeats) { append(uniChunk) }
        }
        val uniDoc = SourceDocument("UnicodeBench.kt", uniText)
        val utf8Bytes = uniText.encodeToByteArray().size
        repeat(10) {
            KotlinAstLanguagePlugin.tokenize(uniDoc)
            KotlinAstLanguagePlugin.parse(uniDoc)
        }
        val tokMark = TimeSource.Monotonic.markNow()
        repeat(10) { KotlinAstLanguagePlugin.tokenize(uniDoc) }
        val tokNanos = tokMark.elapsedNow().inWholeNanoseconds.coerceAtLeast(1L)
        val res = KotlinAstLanguagePlugin.parse(uniDoc)
        val tokMbPerSec = ((10.0 * utf8Bytes) / (1024.0 * 1024.0)) / (tokNanos.toDouble() / 1_000_000_000.0)
        val tokRounded = (tokMbPerSec * 100.0).toLong() / 100.0
        NullLogger("ast", "kotlin", "jvm-unicode-bench").info(
            "Kotlin Unicode corpus throughput:",
            "bytes=", utf8Bytes,
            "tokMbPerSec=", tokRounded
        )
        expect(res.hasErrors).toBe(false)
        expect(res.structuralInfo.outlineSymbols.size).toBeGreaterThan(repeats - 1)
    }
}
