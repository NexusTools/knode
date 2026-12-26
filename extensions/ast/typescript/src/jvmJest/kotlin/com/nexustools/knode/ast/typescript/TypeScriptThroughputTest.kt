package com.nexustools.knode.ast.typescript

import com.nexustools.knode.ast.javascript.JavaScriptTokenKind
import com.nexustools.knode.ast.source.SourceDocument
import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.JestSuiteNode
import com.nexustools.knode.jest.dsl.jestSuite
import com.nexustools.knode.nulllogger.NullLogger
import kotlin.time.TimeSource

@JestSuite
val typeScriptThroughputSuite: JestSuiteNode = jestSuite("TypeScriptThroughput") {
    it("meets >= 100 MB/s tokenize and >= 50 MB/s parse warm JVM throughput on a 100KB+ realistic TypeScript corpus") {
        val chunk = """
            export interface RecordItem<T> {
                readonly id: string;
                payload: T;
            }
            export function transform<T>(item: RecordItem<T>): T {
                return item.payload satisfies T;
            }
        """.trimIndent() + "\n"
        val repeats = (105_000 / chunk.length) + 1
        val largeText = buildString(repeats * chunk.length) {
            repeat(repeats) { append(chunk) }
        }
        expect(largeText.length).toBeGreaterThan(100_000)

        val doc = SourceDocument("large-jvm.ts", largeText)
        val utf8Bytes = largeText.encodeToByteArray().size
        val batchBytes = 10.0 * utf8Bytes.toDouble()
        val batchMb = batchBytes / (1024.0 * 1024.0)

        repeat(100) {
            TypeScriptAstLanguagePlugin.tokenize(doc)
        }
        val tokBatchMbPerSec = DoubleArray(5)
        var tokCount = 0
        for (batch in 0 until 5) {
            val tokMark = TimeSource.Monotonic.markNow()
            repeat(10) {
                tokCount = TypeScriptAstLanguagePlugin.tokenize(doc).size
            }
            val tokNanos = tokMark.elapsedNow().inWholeNanoseconds.coerceAtLeast(1L)
            tokBatchMbPerSec[batch] = batchMb / (tokNanos.toDouble() / 1_000_000_000.0)
        }

        repeat(100) {
            TypeScriptAstLanguagePlugin.parse(doc)
        }
        val parseBatchMbPerSec = DoubleArray(5)
        var result = TypeScriptAstLanguagePlugin.parse(doc)
        for (batch in 0 until 5) {
            val parseMark = TimeSource.Monotonic.markNow()
            repeat(10) {
                result = TypeScriptAstLanguagePlugin.parse(doc)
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
        NullLogger("ast", "typescript", "jvm-bench").info(
            "TypeScript JVM 100KB+ throughput:",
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
        expect(medianTok).toBeGreaterThanOrEqual(100.0)
        expect(medianParse).toBeGreaterThanOrEqual(50.0)
    }

    it("tokenizes and parses Unicode-heavy TypeScript identifiers, strings, and comments accurately") {
        val uniChunk = """
            /* 型定義 αβγ 🌟 */
            export interface 記録項目<T> {
                readonly αβγ: T;
            }
            export function convert_Δ(v: 記録項目<string>): string {
                return v.αβγ + "テスト🎉";
            }
        """.trimIndent() + "\n"
        val smallDoc = SourceDocument("unicode-check.ts", uniChunk)
        val smallTokens = TypeScriptAstLanguagePlugin.tokenize(smallDoc)
        val kinds = smallTokens.rawKinds()
        val hasIface = (0 until smallTokens.size).any {
            kinds[it] == JavaScriptTokenKind.IDENT && smallTokens.sliceAt(it, smallDoc) == "記録項目"
        }
        val hasField = (0 until smallTokens.size).any {
            kinds[it] == JavaScriptTokenKind.IDENT && smallTokens.sliceAt(it, smallDoc) == "αβγ"
        }
        val hasFn = (0 until smallTokens.size).any {
            kinds[it] == JavaScriptTokenKind.IDENT && smallTokens.sliceAt(it, smallDoc) == "convert_Δ"
        }
        val hasStr = (0 until smallTokens.size).any {
            kinds[it] == JavaScriptTokenKind.STRING && smallTokens.sliceAt(it, smallDoc).contains("🎉")
        }
        expect(hasIface).toBe(true)
        expect(hasField).toBe(true)
        expect(hasFn).toBe(true)
        expect(hasStr).toBe(true)

        val repeats = (60_000 / uniChunk.length) + 1
        val uniText = buildString(repeats * uniChunk.length) {
            repeat(repeats) { append(uniChunk) }
        }
        val uniDoc = SourceDocument("unicode-bench.ts", uniText)
        val utf8Bytes = uniText.encodeToByteArray().size
        repeat(10) {
            TypeScriptAstLanguagePlugin.tokenize(uniDoc)
            TypeScriptAstLanguagePlugin.parse(uniDoc)
        }
        val tokMark = TimeSource.Monotonic.markNow()
        repeat(10) { TypeScriptAstLanguagePlugin.tokenize(uniDoc) }
        val tokNanos = tokMark.elapsedNow().inWholeNanoseconds.coerceAtLeast(1L)
        val res = TypeScriptAstLanguagePlugin.parse(uniDoc)
        val tokMbPerSec = ((10.0 * utf8Bytes) / (1024.0 * 1024.0)) / (tokNanos.toDouble() / 1_000_000_000.0)
        val tokRounded = (tokMbPerSec * 100.0).toLong() / 100.0
        NullLogger("ast", "typescript", "jvm-unicode-bench").info(
            "TypeScript Unicode corpus throughput:",
            "bytes=", utf8Bytes,
            "tokMbPerSec=", tokRounded
        )
        expect(res.hasErrors).toBe(false)
        expect(res.structuralInfo.outlineSymbols.size).toBeGreaterThan(repeats)
    }
}
