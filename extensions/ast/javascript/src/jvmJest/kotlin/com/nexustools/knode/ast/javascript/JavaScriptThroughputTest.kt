package com.nexustools.knode.ast.javascript

import com.nexustools.knode.ast.source.SourceDocument
import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.JestSuiteNode
import com.nexustools.knode.jest.dsl.jestSuite
import com.nexustools.knode.nulllogger.NullLogger
import kotlin.time.TimeSource

@JestSuite
val javaScriptThroughputSuite: JestSuiteNode = jestSuite("JavaScriptThroughput") {
    it("meets >= 100 MB/s tokenize and >= 50 MB/s parse warm JVM throughput on a 100KB+ realistic JavaScript corpus") {
        val chunk = """
            export class ServiceItem {
                #value = 1;
                compute(a, b) {
                    const res = `val=${'$'}{a + b}`;
                    return res.length + this.#value;
                }
            }
            export function processBatch(items) {
                return items.map((x) => x * 2).filter((x) => /\d+/.test(String(x)));
            }
        """.trimIndent() + "\n"
        val repeats = (105_000 / chunk.length) + 1
        val largeText = buildString(repeats * chunk.length) {
            repeat(repeats) { append(chunk) }
        }
        expect(largeText.length).toBeGreaterThan(100_000)

        val doc = SourceDocument("large-jvm.js", largeText)
        val utf8Bytes = largeText.encodeToByteArray().size
        val batchBytes = 10.0 * utf8Bytes.toDouble()
        val batchMb = batchBytes / (1024.0 * 1024.0)

        repeat(100) {
            JavaScriptAstLanguagePlugin.tokenize(doc)
        }
        val tokBatchMbPerSec = DoubleArray(5)
        var tokCount = 0
        for (batch in 0 until 5) {
            val tokMark = TimeSource.Monotonic.markNow()
            repeat(10) {
                tokCount = JavaScriptAstLanguagePlugin.tokenize(doc).size
            }
            val tokNanos = tokMark.elapsedNow().inWholeNanoseconds.coerceAtLeast(1L)
            tokBatchMbPerSec[batch] = batchMb / (tokNanos.toDouble() / 1_000_000_000.0)
        }

        repeat(100) {
            JavaScriptAstLanguagePlugin.parse(doc)
        }
        val parseBatchMbPerSec = DoubleArray(5)
        var result = JavaScriptAstLanguagePlugin.parse(doc)
        for (batch in 0 until 5) {
            val parseMark = TimeSource.Monotonic.markNow()
            repeat(10) {
                result = JavaScriptAstLanguagePlugin.parse(doc)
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
        NullLogger("ast", "javascript", "jvm-bench").info(
            "JavaScript JVM 100KB+ throughput:",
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

    it("tokenizes and parses Unicode-heavy identifiers, strings, and comments accurately") {
        val uniChunk = """
            // 日本語コメント 🚀
            export function compute_αβγ(値, Δx) {
                const msg = "こんにちは 🌍 αβγ";
                return 値 + Δx + msg.length;
            }
        """.trimIndent() + "\n"
        val smallDoc = SourceDocument("unicode-check.js", uniChunk)
        val smallTokens = JavaScriptAstLanguagePlugin.tokenize(smallDoc)
        val kinds = smallTokens.rawKinds()
        val hasIdentAlpha = (0 until smallTokens.size).any {
            kinds[it] == JavaScriptTokenKind.IDENT && smallTokens.sliceAt(it, smallDoc) == "compute_αβγ"
        }
        val hasIdentVal = (0 until smallTokens.size).any {
            kinds[it] == JavaScriptTokenKind.IDENT && smallTokens.sliceAt(it, smallDoc) == "値"
        }
        val hasString = (0 until smallTokens.size).any {
            kinds[it] == JavaScriptTokenKind.STRING && smallTokens.sliceAt(it, smallDoc).contains("🌍")
        }
        expect(hasIdentAlpha).toBe(true)
        expect(hasIdentVal).toBe(true)
        expect(hasString).toBe(true)

        val repeats = (60_000 / uniChunk.length) + 1
        val uniText = buildString(repeats * uniChunk.length) {
            repeat(repeats) { append(uniChunk) }
        }
        val uniDoc = SourceDocument("unicode-bench.js", uniText)
        val utf8Bytes = uniText.encodeToByteArray().size
        repeat(10) {
            JavaScriptAstLanguagePlugin.tokenize(uniDoc)
            JavaScriptAstLanguagePlugin.parse(uniDoc)
        }
        val tokMark = TimeSource.Monotonic.markNow()
        repeat(10) { JavaScriptAstLanguagePlugin.tokenize(uniDoc) }
        val tokNanos = tokMark.elapsedNow().inWholeNanoseconds.coerceAtLeast(1L)
        val res = JavaScriptAstLanguagePlugin.parse(uniDoc)
        val tokMbPerSec = ((10.0 * utf8Bytes) / (1024.0 * 1024.0)) / (tokNanos.toDouble() / 1_000_000_000.0)
        val tokRounded = (tokMbPerSec * 100.0).toLong() / 100.0
        NullLogger("ast", "javascript", "jvm-unicode-bench").info(
            "JavaScript Unicode corpus throughput:",
            "bytes=", utf8Bytes,
            "tokMbPerSec=", tokRounded
        )
        expect(res.hasErrors).toBe(false)
        expect(res.structuralInfo.outlineSymbols.size).toBe(repeats)
    }
}
