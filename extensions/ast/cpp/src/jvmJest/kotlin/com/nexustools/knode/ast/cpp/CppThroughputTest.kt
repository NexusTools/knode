package com.nexustools.knode.ast.cpp

import com.nexustools.knode.ast.source.SourceDocument
import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.JestSuiteNode
import com.nexustools.knode.jest.dsl.jestSuite
import com.nexustools.knode.nulllogger.NullLogger
import kotlin.time.TimeSource

@JestSuite
val cppThroughputSuite: JestSuiteNode = jestSuite("CppThroughput") {
    it("meets >= 50 MB/s tokenize warm JVM throughput on a 100KB+ realistic C++23 corpus") {
        val chunk = """
            namespace math {
                template<typename T>
                class ServiceItem {
                public:
                    explicit ServiceItem(T value) : value_(value) {}
                    [[nodiscard]] T compute(T a, T b) const noexcept {
                        auto fn = [this](T x) { return x + value_; };
                        return fn(a) + b * 2;
                    }
                private:
                    T value_;
                };
            }
        """.trimIndent() + "\n"
        val repeats = (105_000 / chunk.length) + 1
        val largeText = buildString(repeats * chunk.length) {
            repeat(repeats) { append(chunk) }
        }
        expect(largeText.length).toBeGreaterThan(100_000)

        val doc = SourceDocument("large-jvm.cpp", largeText)
        val utf8Bytes = largeText.encodeToByteArray().size
        val batchBytes = 10.0 * utf8Bytes.toDouble()
        val batchMb = batchBytes / (1024.0 * 1024.0)

        repeat(100) {
            CppAstLanguagePlugin.tokenize(doc)
        }
        val tokBatchMbPerSec = DoubleArray(5)
        var tokCount = 0
        for (batch in 0 until 5) {
            val tokMark = TimeSource.Monotonic.markNow()
            repeat(10) {
                tokCount = CppAstLanguagePlugin.tokenize(doc).size
            }
            val tokNanos = tokMark.elapsedNow().inWholeNanoseconds.coerceAtLeast(1L)
            tokBatchMbPerSec[batch] = batchMb / (tokNanos.toDouble() / 1_000_000_000.0)
        }

        val tokSorted = tokBatchMbPerSec.sortedArray()
        val medianTok = tokSorted[2]
        val tokBatchesFormatted = tokBatchMbPerSec.joinToString(", ") { "${(it * 100.0).toLong() / 100.0}" }
        NullLogger("ast", "cpp", "jvm-bench").info(
            "Cpp JVM 100KB+ throughput:",
            "bytes=", utf8Bytes,
            "tokens=", tokCount,
            "tokBatches=[", tokBatchesFormatted, "]",
            "medianTokMbPerSec=", (medianTok * 100.0).toLong() / 100.0
        )

        expect(tokCount).toBeGreaterThan(0)
        expect(medianTok).toBeGreaterThanOrEqual(50.0)

        val res = CppAstLanguagePlugin.parse(doc)
        expect(res.hasErrors).toBe(false)
        expect(res.structuralInfo.outlineSymbols.size).toBe(repeats)
    }

    it("tokenizes and parses Unicode-heavy identifiers, strings, and comments accurately") {
        val uniChunk = """
            // 日本語コメント 🚀
            int compute_αβγ(int 値, int Δx) {
                const char* msg = "こんにちは 🌍 αβγ";
                return 値 + Δx;
            }
        """.trimIndent() + "\n"
        val doc = SourceDocument("unicode-check.cpp", uniChunk)
        val tokens = CppAstLanguagePlugin.tokenize(doc)
        val kinds = tokens.rawKinds()
        val hasIdentAlpha = (0 until tokens.size).any {
            kinds[it] == CppTokenKind.IDENTIFIER && tokens.sliceAt(it, doc) == "compute_αβγ"
        }
        val hasIdentVal = (0 until tokens.size).any {
            kinds[it] == CppTokenKind.IDENTIFIER && tokens.sliceAt(it, doc) == "値"
        }
        val hasString = (0 until tokens.size).any {
            kinds[it] == CppTokenKind.STRING && tokens.sliceAt(it, doc).contains("🌍")
        }
        val hasComment = (0 until tokens.size).any {
            kinds[it] == CppTokenKind.COMMENT && tokens.sliceAt(it, doc).contains("🚀")
        }
        expect(hasIdentAlpha).toBe(true)
        expect(hasIdentVal).toBe(true)
        expect(hasString).toBe(true)
        expect(hasComment).toBe(true)

        val res = CppAstLanguagePlugin.parse(doc)
        expect(res.hasErrors).toBe(false)
        expect(res.structuralInfo.outlineSymbols.first().name).toBe("compute_αβγ")
    }
}
