package com.nexustools.knode.ast.objc

import com.nexustools.knode.ast.source.SourceDocument
import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.JestSuiteNode
import com.nexustools.knode.jest.dsl.jestSuite
import com.nexustools.knode.nulllogger.NullLogger
import kotlin.time.TimeSource

@JestSuite
val objcThroughputSuite: JestSuiteNode = jestSuite("ObjCThroughput") {
    it("meets >= 50 MB/s tokenize warm JVM throughput on a 100KB+ realistic Objective-C corpus") {
        val chunk = """
            @interface ServiceItem : NSObject
            @property (nonatomic, copy, readonly) NSString *label;
            - (NSInteger)computeWithA:(NSInteger)a b:(NSInteger)b;
            @end
            @implementation ServiceItem
            - (NSInteger)computeWithA:(NSInteger)a b:(NSInteger)b {
                NSString *msg = @"ok";
                return a * 2 + b + [msg length];
            }
            @end
        """.trimIndent() + "\n"
        val repeats = (105_000 / chunk.length) + 1
        val largeText = buildString(repeats * chunk.length) {
            repeat(repeats) { append(chunk) }
        }
        expect(largeText.length).toBeGreaterThan(100_000)

        val doc = SourceDocument("large-jvm.m", largeText)
        val utf8Bytes = largeText.encodeToByteArray().size
        val batchBytes = 10.0 * utf8Bytes.toDouble()
        val batchMb = batchBytes / (1024.0 * 1024.0)

        repeat(100) {
            ObjCAstLanguagePlugin.tokenize(doc)
        }
        val tokBatchMbPerSec = DoubleArray(5)
        var tokCount = 0
        for (batch in 0 until 5) {
            val tokMark = TimeSource.Monotonic.markNow()
            repeat(10) {
                tokCount = ObjCAstLanguagePlugin.tokenize(doc).size
            }
            val tokNanos = tokMark.elapsedNow().inWholeNanoseconds.coerceAtLeast(1L)
            tokBatchMbPerSec[batch] = batchMb / (tokNanos.toDouble() / 1_000_000_000.0)
        }

        val tokSorted = tokBatchMbPerSec.sortedArray()
        val medianTok = tokSorted[2]
        val tokBatchesFormatted = tokBatchMbPerSec.joinToString(", ") { "${(it * 100.0).toLong() / 100.0}" }
        NullLogger("ast", "objc", "jvm-bench").info(
            "ObjC JVM 100KB+ throughput:",
            "bytes=", utf8Bytes,
            "tokens=", tokCount,
            "tokBatches=[", tokBatchesFormatted, "]",
            "medianTokMbPerSec=", (medianTok * 100.0).toLong() / 100.0
        )

        expect(tokCount).toBeGreaterThan(0)
        expect(medianTok).toBeGreaterThanOrEqual(50.0)

        val res = ObjCAstLanguagePlugin.parse(doc)
        expect(res.hasErrors).toBe(false)
        expect(res.structuralInfo.outlineSymbols.size).toBe(repeats * 2)
    }

    it("tokenizes and parses Unicode-heavy identifiers, strings, and comments accurately") {
        val uniChunk = """
            // 日本語コメント 🚀
            int compute_αβγ(int 値, int Δx) {
                NSString *msg = @"こんにちは 🌍 αβγ";
                return 値 + Δx;
            }
        """.trimIndent() + "\n"
        val doc = SourceDocument("unicode-check.m", uniChunk)
        val tokens = ObjCAstLanguagePlugin.tokenize(doc)
        val kinds = tokens.rawKinds()
        val hasIdentAlpha = (0 until tokens.size).any {
            kinds[it] == ObjCTokenKind.IDENTIFIER && tokens.sliceAt(it, doc) == "compute_αβγ"
        }
        val hasIdentVal = (0 until tokens.size).any {
            kinds[it] == ObjCTokenKind.IDENTIFIER && tokens.sliceAt(it, doc) == "値"
        }
        val hasString = (0 until tokens.size).any {
            kinds[it] == ObjCTokenKind.OBJC_STRING && tokens.sliceAt(it, doc).contains("🌍")
        }
        val hasComment = (0 until tokens.size).any {
            kinds[it] == ObjCTokenKind.COMMENT && tokens.sliceAt(it, doc).contains("🚀")
        }
        expect(hasIdentAlpha).toBe(true)
        expect(hasIdentVal).toBe(true)
        expect(hasString).toBe(true)
        expect(hasComment).toBe(true)

        val res = ObjCAstLanguagePlugin.parse(doc)
        expect(res.hasErrors).toBe(false)
        expect(res.structuralInfo.outlineSymbols.first().name).toBe("compute_αβγ")
    }
}
