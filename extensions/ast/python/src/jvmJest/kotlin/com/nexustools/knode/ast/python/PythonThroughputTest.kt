package com.nexustools.knode.ast.python

import com.nexustools.knode.ast.source.SourceDocument
import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.JestSuiteNode
import com.nexustools.knode.jest.dsl.jestSuite
import com.nexustools.knode.nulllogger.NullLogger
import kotlin.time.TimeSource

@JestSuite
val pythonThroughputSuite: JestSuiteNode = jestSuite("PythonThroughput") {
    it("meets >= 50 MB/s tokenize warm JVM throughput on a 100KB+ realistic Python corpus") {
        val chunk = """
            from dataclasses import dataclass

            @dataclass
            class ServiceItem:
                value: int = 1
                def compute(self, a: int, b: int) -> int:
                    msg = f"val={a + b}"
                    return len(msg) + self.value

            def process_batch(items: list[int]) -> list[int]:
                return [x * 2 for x in items if x > 0]
        """.trimIndent() + "\n"
        val repeats = (105_000 / chunk.length) + 1
        val largeText = buildString(repeats * chunk.length) {
            repeat(repeats) { append(chunk) }
        }
        expect(largeText.length).toBeGreaterThan(100_000)

        val doc = SourceDocument("large-jvm.py", largeText)
        val utf8Bytes = largeText.encodeToByteArray().size
        val batchBytes = 10.0 * utf8Bytes.toDouble()
        val batchMb = batchBytes / (1024.0 * 1024.0)

        repeat(100) {
            PythonAstLanguagePlugin.tokenize(doc)
        }
        val tokBatchMbPerSec = DoubleArray(5)
        var tokCount = 0
        for (batch in 0 until 5) {
            val tokMark = TimeSource.Monotonic.markNow()
            repeat(10) {
                tokCount = PythonAstLanguagePlugin.tokenize(doc).size
            }
            val tokNanos = tokMark.elapsedNow().inWholeNanoseconds.coerceAtLeast(1L)
            tokBatchMbPerSec[batch] = batchMb / (tokNanos.toDouble() / 1_000_000_000.0)
        }

        val tokSorted = tokBatchMbPerSec.sortedArray()
        val medianTok = tokSorted[2]
        val tokBatchesFormatted = tokBatchMbPerSec.joinToString(", ") { "${(it * 100.0).toLong() / 100.0}" }
        NullLogger("ast", "python", "jvm-bench").info(
            "Python JVM 100KB+ throughput:",
            "bytes=", utf8Bytes,
            "tokens=", tokCount,
            "tokBatches=[", tokBatchesFormatted, "]",
            "medianTokMbPerSec=", (medianTok * 100.0).toLong() / 100.0
        )

        expect(tokCount).toBeGreaterThan(0)
        expect(medianTok).toBeGreaterThanOrEqual(50.0)

        val res = PythonAstLanguagePlugin.parse(doc)
        expect(res.hasErrors).toBe(false)
        expect(res.structuralInfo.outlineSymbols.size).toBeGreaterThan(repeats)
    }

    it("tokenizes and parses Unicode-heavy identifiers, strings, and comments accurately") {
        val uniChunk = """
            # 日本語コメント 🚀
            def compute_αβγ(値: int, Δx: int) -> int:
                msg = "こんにちは 🌍 αβγ"
                return 値 + Δx + len(msg)
        """.trimIndent() + "\n"
        val doc = SourceDocument("unicode-check.py", uniChunk)
        val tokens = PythonAstLanguagePlugin.tokenize(doc)
        val kinds = tokens.rawKinds()
        val hasIdentAlpha = (0 until tokens.size).any {
            kinds[it] == PythonTokenKind.IDENTIFIER && tokens.sliceAt(it, doc) == "compute_αβγ"
        }
        val hasIdentVal = (0 until tokens.size).any {
            kinds[it] == PythonTokenKind.IDENTIFIER && tokens.sliceAt(it, doc) == "値"
        }
        val hasString = (0 until tokens.size).any {
            kinds[it] == PythonTokenKind.STRING && tokens.sliceAt(it, doc).contains("🌍")
        }
        val hasComment = (0 until tokens.size).any {
            kinds[it] == PythonTokenKind.COMMENT && tokens.sliceAt(it, doc).contains("🚀")
        }
        expect(hasIdentAlpha).toBe(true)
        expect(hasIdentVal).toBe(true)
        expect(hasString).toBe(true)
        expect(hasComment).toBe(true)

        val res = PythonAstLanguagePlugin.parse(doc)
        expect(res.hasErrors).toBe(false)
        expect(res.structuralInfo.outlineSymbols.first().name).toBe("compute_αβγ")
    }
}
