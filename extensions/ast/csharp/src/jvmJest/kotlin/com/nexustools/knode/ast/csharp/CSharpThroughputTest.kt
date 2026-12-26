package com.nexustools.knode.ast.csharp

import com.nexustools.knode.ast.source.SourceDocument
import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.JestSuiteNode
import com.nexustools.knode.jest.dsl.jestSuite
import com.nexustools.knode.nulllogger.NullLogger
import kotlin.time.TimeSource

@JestSuite
val csharpThroughputSuite: JestSuiteNode = jestSuite("CSharpThroughput") {
    it("meets >= 50 MB/s tokenize warm JVM throughput on a 100KB+ realistic C# 13 corpus") {
        val chunk = """
            public class ServiceItem {
                public int Value { get; init; } = 1;
                public int Compute(int a, int b) {
                    var msg = $"val={a + b}";
                    return msg.Length + Value + a * 2;
                }
            }
        """.trimIndent() + "\n"
        val repeats = (105_000 / chunk.length) + 1
        val largeText = buildString(repeats * chunk.length) {
            repeat(repeats) { append(chunk) }
        }
        expect(largeText.length).toBeGreaterThan(100_000)

        val doc = SourceDocument("large-jvm.cs", largeText)
        val utf8Bytes = largeText.encodeToByteArray().size
        val batchBytes = 10.0 * utf8Bytes.toDouble()
        val batchMb = batchBytes / (1024.0 * 1024.0)

        repeat(100) {
            CSharpAstLanguagePlugin.tokenize(doc)
        }
        val tokBatchMbPerSec = DoubleArray(5)
        var tokCount = 0
        for (batch in 0 until 5) {
            val tokMark = TimeSource.Monotonic.markNow()
            repeat(10) {
                tokCount = CSharpAstLanguagePlugin.tokenize(doc).size
            }
            val tokNanos = tokMark.elapsedNow().inWholeNanoseconds.coerceAtLeast(1L)
            tokBatchMbPerSec[batch] = batchMb / (tokNanos.toDouble() / 1_000_000_000.0)
        }

        val tokSorted = tokBatchMbPerSec.sortedArray()
        val medianTok = tokSorted[2]
        val tokBatchesFormatted = tokBatchMbPerSec.joinToString(", ") { "${(it * 100.0).toLong() / 100.0}" }
        NullLogger("ast", "csharp", "jvm-bench").info(
            "CSharp JVM 100KB+ throughput:",
            "bytes=", utf8Bytes,
            "tokens=", tokCount,
            "tokBatches=[", tokBatchesFormatted, "]",
            "medianTokMbPerSec=", (medianTok * 100.0).toLong() / 100.0
        )

        expect(tokCount).toBeGreaterThan(0)
        expect(medianTok).toBeGreaterThanOrEqual(50.0)

        val res = CSharpAstLanguagePlugin.parse(doc)
        expect(res.hasErrors).toBe(false)
        expect(res.structuralInfo.outlineSymbols.size).toBe(repeats)
    }

    it("tokenizes and parses Unicode-heavy identifiers, strings, and comments accurately") {
        val uniChunk = """
            // 日本語コメント 🚀
            public class Calc {
                public int compute_αβγ(int 値, int Δx) {
                    var msg = "こんにちは 🌍 αβγ";
                    return 値 + Δx + msg.Length;
                }
            }
        """.trimIndent() + "\n"
        val doc = SourceDocument("unicode-check.cs", uniChunk)
        val tokens = CSharpAstLanguagePlugin.tokenize(doc)
        val kinds = tokens.rawKinds()
        val hasIdentAlpha = (0 until tokens.size).any {
            kinds[it] == CSharpTokenKind.IDENTIFIER && tokens.sliceAt(it, doc) == "compute_αβγ"
        }
        val hasIdentVal = (0 until tokens.size).any {
            kinds[it] == CSharpTokenKind.IDENTIFIER && tokens.sliceAt(it, doc) == "値"
        }
        val hasString = (0 until tokens.size).any {
            kinds[it] == CSharpTokenKind.STRING && tokens.sliceAt(it, doc).contains("🌍")
        }
        val hasComment = (0 until tokens.size).any {
            kinds[it] == CSharpTokenKind.COMMENT && tokens.sliceAt(it, doc).contains("🚀")
        }
        expect(hasIdentAlpha).toBe(true)
        expect(hasIdentVal).toBe(true)
        expect(hasString).toBe(true)
        expect(hasComment).toBe(true)

        val res = CSharpAstLanguagePlugin.parse(doc)
        expect(res.hasErrors).toBe(false)
        expect(res.structuralInfo.outlineSymbols.first().children.first().name).toBe("compute_αβγ")
    }
}
