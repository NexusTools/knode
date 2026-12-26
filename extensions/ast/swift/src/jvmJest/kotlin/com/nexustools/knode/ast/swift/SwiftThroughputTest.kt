package com.nexustools.knode.ast.swift

import com.nexustools.knode.ast.source.SourceDocument
import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.JestSuiteNode
import com.nexustools.knode.jest.dsl.jestSuite
import com.nexustools.knode.nulllogger.NullLogger
import kotlin.time.TimeSource

@JestSuite
val swiftThroughputSuite: JestSuiteNode = jestSuite("SwiftThroughput") {
    it("meets >= 50 MB/s warm JVM tokenize throughput on a 100KB+ realistic Swift corpus") {
        val chunk = """
            public actor AccountService {
                @State private var balance: Int = 0
                public func summary(tag: String) async throws -> String {
                    let raw = #"item:\#(tag)=\#(balance)"#
                    return raw
                }
            }
        """.trimIndent() + "\n"
        val repeats = (105_000 / chunk.length) + 1
        val largeText = buildString(repeats * chunk.length + 32) {
            append("import Foundation\n")
            repeat(repeats) { append(chunk) }
        }
        expect(largeText.length).toBeGreaterThan(100_000)

        val doc = SourceDocument("LargeJvm.swift", largeText)
        val utf8Bytes = largeText.encodeToByteArray().size
        val batchMb = (10.0 * utf8Bytes.toDouble()) / (1024.0 * 1024.0)

        repeat(100) {
            SwiftAstLanguagePlugin.tokenize(doc)
        }
        val tokBatchMbPerSec = DoubleArray(5)
        var tokCount = 0
        for (batch in 0 until 5) {
            val tokMark = TimeSource.Monotonic.markNow()
            repeat(10) {
                tokCount = SwiftAstLanguagePlugin.tokenize(doc).size
            }
            val tokNanos = tokMark.elapsedNow().inWholeNanoseconds.coerceAtLeast(1L)
            tokBatchMbPerSec[batch] = batchMb / (tokNanos.toDouble() / 1_000_000_000.0)
        }

        val tokSorted = tokBatchMbPerSec.sortedArray()
        val medianTok = tokSorted[2]
        val tokBatchesFormatted = tokBatchMbPerSec.joinToString(", ") { "${(it * 100.0).toLong() / 100.0}" }
        NullLogger("ast", "swift", "jvm-bench").info(
            "Swift JVM 100KB+ throughput:",
            "bytes=", utf8Bytes,
            "tokens=", tokCount,
            "tokBatches=[", tokBatchesFormatted, "]",
            "medianTokMbPerSec=", (medianTok * 100.0).toLong() / 100.0
        )

        val result = SwiftAstLanguagePlugin.parse(doc)
        expect(tokCount).toBeGreaterThan(0)
        expect(result.hasErrors).toBe(false)
        expect(result.structuralInfo.outlineSymbols.size).toBeGreaterThan(repeats - 1)
        expect(medianTok).toBeGreaterThanOrEqual(50.0)
    }

    it("tokenizes and parses Unicode-heavy Swift identifiers, strings, and comments accurately") {
        val uniChunk = """
            // 日本語コメント 🚀
            public struct 項目データ_αβγ {
                public func compute_Δ(値: Int) -> String {
                    let msg = "こんにちは 🌍 \(値)"
                    return msg
                }
            }
        """.trimIndent() + "\n"
        val smallDoc = SourceDocument("UnicodeCheck.swift", uniChunk)
        val smallTokens = SwiftAstLanguagePlugin.tokenize(smallDoc)
        val kinds = smallTokens.rawKinds()
        val hasStructIdent = (0 until smallTokens.size).any {
            kinds[it] == SwiftTokenKind.IDENT && smallTokens.sliceAt(it, smallDoc) == "項目データ_αβγ"
        }
        val hasFnIdent = (0 until smallTokens.size).any {
            kinds[it] == SwiftTokenKind.IDENT && smallTokens.sliceAt(it, smallDoc) == "compute_Δ"
        }
        val hasParamIdent = (0 until smallTokens.size).any {
            kinds[it] == SwiftTokenKind.IDENT && smallTokens.sliceAt(it, smallDoc) == "値"
        }
        val hasStrPart = (0 until smallTokens.size).any {
            kinds[it] == SwiftTokenKind.STRING_PART && smallTokens.sliceAt(it, smallDoc).contains("🌍")
        }
        val hasComment = (0 until smallTokens.size).any {
            kinds[it] == SwiftTokenKind.COMMENT && smallTokens.sliceAt(it, smallDoc).contains("🚀")
        }
        expect(hasStructIdent).toBe(true)
        expect(hasFnIdent).toBe(true)
        expect(hasParamIdent).toBe(true)
        expect(hasStrPart).toBe(true)
        expect(hasComment).toBe(true)

        val repeats = (60_000 / uniChunk.length) + 1
        val uniText = buildString(repeats * uniChunk.length + 32) {
            append("import Foundation\n")
            repeat(repeats) { append(uniChunk) }
        }
        val uniDoc = SourceDocument("UnicodeBench.swift", uniText)
        val utf8Bytes = uniText.encodeToByteArray().size
        repeat(10) {
            SwiftAstLanguagePlugin.tokenize(uniDoc)
            SwiftAstLanguagePlugin.parse(uniDoc)
        }
        val tokMark = TimeSource.Monotonic.markNow()
        repeat(10) { SwiftAstLanguagePlugin.tokenize(uniDoc) }
        val tokNanos = tokMark.elapsedNow().inWholeNanoseconds.coerceAtLeast(1L)
        val res = SwiftAstLanguagePlugin.parse(uniDoc)
        val tokMbPerSec = ((10.0 * utf8Bytes) / (1024.0 * 1024.0)) / (tokNanos.toDouble() / 1_000_000_000.0)
        val tokRounded = (tokMbPerSec * 100.0).toLong() / 100.0
        NullLogger("ast", "swift", "jvm-unicode-bench").info(
            "Swift Unicode corpus throughput:",
            "bytes=", utf8Bytes,
            "tokMbPerSec=", tokRounded
        )
        expect(res.hasErrors).toBe(false)
        expect(res.structuralInfo.outlineSymbols.size).toBeGreaterThan(repeats - 1)
    }
}
