package com.nexustools.knode.ast.java

import com.nexustools.knode.ast.source.SourceDocument
import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.JestSuiteNode
import com.nexustools.knode.jest.dsl.jestSuite
import com.nexustools.knode.nulllogger.NullLogger
import kotlin.time.TimeSource

@JestSuite
val javaThroughputSuite: JestSuiteNode = jestSuite("JavaThroughput") {
    it("meets >= 50 MB/s warm JVM tokenize throughput on a 100KB+ realistic Java corpus") {
        val chunk = """
            public sealed interface ItemNode permits DataItem {}
            public record DataItem(long id, String label) implements ItemNode {
                @Override
                public String toString() {
                    final String json = ${"\"\"\""}
                        {"kind": "item"}
                        ${"\"\"\""};
                    return switch ((Object) json) {
                        case String s when s.length() > 2 -> label + ":" + s;
                        case null, default -> "empty";
                    };
                }
            }
        """.trimIndent() + "\n"
        val repeats = (105_000 / chunk.length) + 1
        val largeText = buildString(repeats * chunk.length + 32) {
            append("package com.example.bench;\n")
            repeat(repeats) { append(chunk) }
        }
        expect(largeText.length).toBeGreaterThan(100_000)

        val doc = SourceDocument("LargeJvm.java", largeText)
        val utf8Bytes = largeText.encodeToByteArray().size
        val batchMb = (10.0 * utf8Bytes.toDouble()) / (1024.0 * 1024.0)

        repeat(100) {
            JavaAstLanguagePlugin.tokenize(doc)
        }
        val tokBatchMbPerSec = DoubleArray(5)
        var tokCount = 0
        for (batch in 0 until 5) {
            val tokMark = TimeSource.Monotonic.markNow()
            repeat(10) {
                tokCount = JavaAstLanguagePlugin.tokenize(doc).size
            }
            val tokNanos = tokMark.elapsedNow().inWholeNanoseconds.coerceAtLeast(1L)
            tokBatchMbPerSec[batch] = batchMb / (tokNanos.toDouble() / 1_000_000_000.0)
        }

        val tokSorted = tokBatchMbPerSec.sortedArray()
        val medianTok = tokSorted[2]
        val tokBatchesFormatted = tokBatchMbPerSec.joinToString(", ") { "${(it * 100.0).toLong() / 100.0}" }
        NullLogger("ast", "java", "jvm-bench").info(
            "Java JVM 100KB+ throughput:",
            "bytes=", utf8Bytes,
            "tokens=", tokCount,
            "tokBatches=[", tokBatchesFormatted, "]",
            "medianTokMbPerSec=", (medianTok * 100.0).toLong() / 100.0
        )

        val result = JavaAstLanguagePlugin.parse(doc)
        expect(tokCount).toBeGreaterThan(0)
        expect(result.hasErrors).toBe(false)
        expect(result.structuralInfo.outlineSymbols.size).toBeGreaterThan(repeats)
        expect(medianTok).toBeGreaterThanOrEqual(50.0)
    }

    it("tokenizes and parses Unicode-heavy Java identifiers, strings, and comments accurately") {
        val uniChunk = """
            // 日本語コメント 🚀
            public class 項目サービス_αβγ {
                public String compute_Δ(int 値) {
                    String msg = "こんにちは 🌍 αβγ";
                    return msg + 値;
                }
            }
        """.trimIndent() + "\n"
        val smallDoc = SourceDocument("UnicodeCheck.java", uniChunk)
        val smallTokens = JavaAstLanguagePlugin.tokenize(smallDoc)
        val kinds = smallTokens.rawKinds()
        val hasClassIdent = (0 until smallTokens.size).any {
            kinds[it] == JavaTokenKind.IDENT && smallTokens.sliceAt(it, smallDoc) == "項目サービス_αβγ"
        }
        val hasMethodIdent = (0 until smallTokens.size).any {
            kinds[it] == JavaTokenKind.IDENT && smallTokens.sliceAt(it, smallDoc) == "compute_Δ"
        }
        val hasParamIdent = (0 until smallTokens.size).any {
            kinds[it] == JavaTokenKind.IDENT && smallTokens.sliceAt(it, smallDoc) == "値"
        }
        val hasString = (0 until smallTokens.size).any {
            kinds[it] == JavaTokenKind.STRING && smallTokens.sliceAt(it, smallDoc).contains("🌍")
        }
        val hasComment = (0 until smallTokens.size).any {
            kinds[it] == JavaTokenKind.COMMENT && smallTokens.sliceAt(it, smallDoc).contains("🚀")
        }
        expect(hasClassIdent).toBe(true)
        expect(hasMethodIdent).toBe(true)
        expect(hasParamIdent).toBe(true)
        expect(hasString).toBe(true)
        expect(hasComment).toBe(true)

        val repeats = (60_000 / uniChunk.length) + 1
        val uniText = buildString(repeats * uniChunk.length + 32) {
            append("package com.example.uni;\n")
            repeat(repeats) { append(uniChunk) }
        }
        val uniDoc = SourceDocument("UnicodeBench.java", uniText)
        val utf8Bytes = uniText.encodeToByteArray().size
        repeat(10) {
            JavaAstLanguagePlugin.tokenize(uniDoc)
            JavaAstLanguagePlugin.parse(uniDoc)
        }
        val tokMark = TimeSource.Monotonic.markNow()
        repeat(10) { JavaAstLanguagePlugin.tokenize(uniDoc) }
        val tokNanos = tokMark.elapsedNow().inWholeNanoseconds.coerceAtLeast(1L)
        val res = JavaAstLanguagePlugin.parse(uniDoc)
        val tokMbPerSec = ((10.0 * utf8Bytes) / (1024.0 * 1024.0)) / (tokNanos.toDouble() / 1_000_000_000.0)
        val tokRounded = (tokMbPerSec * 100.0).toLong() / 100.0
        NullLogger("ast", "java", "jvm-unicode-bench").info(
            "Java Unicode corpus throughput:",
            "bytes=", utf8Bytes,
            "tokMbPerSec=", tokRounded
        )
        expect(res.hasErrors).toBe(false)
        expect(res.structuralInfo.outlineSymbols.size).toBeGreaterThan(repeats - 1)
    }
}
