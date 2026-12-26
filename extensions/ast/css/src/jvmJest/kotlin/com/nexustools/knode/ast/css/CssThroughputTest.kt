package com.nexustools.knode.ast.css

import com.nexustools.knode.ast.source.SourceDocument
import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.JestSuiteNode
import com.nexustools.knode.jest.dsl.jestSuite
import com.nexustools.knode.nulllogger.NullLogger
import kotlin.time.TimeSource

@JestSuite
val cssThroughputSuite: JestSuiteNode = jestSuite("CssThroughput") {
    it("meets >= 50 MB/s warm JVM tokenize throughput on a 100KB+ realistic CSS/SCSS/GenericUI corpus") {
        val header = $$"""
            @use "tokens" as t;
            $surface-accent: #3b82f6;
            :root {
                --panel-radius: 12px;
                --panel-gap: 8px;
            }
            @windows {
                .frame-chrome { padding: 4px 8px; }
            }
        """.trimIndent() + "\n"
        val chunk = """
            .card-item {
                display: flex;
                gap: var(--panel-gap);
                padding: calc(8px + 0.5rem);
                color: #1e293b;
                background: color-mix(in srgb, #3b82f6 15%, transparent);
                border-radius: var(--panel-radius);
                &:hover {
                    opacity: 0.92;
                }
            }
            @backend(macos, gtk) {
                .card-item { border-width: 1px; }
            }
        """.trimIndent() + "\n"
        val repeats = (105_000 / chunk.length) + 1
        val largeText = buildString(header.length + repeats * chunk.length) {
            append(header)
            repeat(repeats) { append(chunk) }
        }
        expect(largeText.length).toBeGreaterThan(100_000)

        val doc = SourceDocument("large-jvm.scss", largeText)
        val utf8Bytes = largeText.encodeToByteArray().size
        val batchBytes = 10.0 * utf8Bytes.toDouble()
        val batchMb = batchBytes / (1024.0 * 1024.0)

        repeat(100) {
            CssAstLanguagePlugin.tokenize(doc)
        }
        val tokBatchMbPerSec = DoubleArray(5)
        var tokCount = 0
        for (batch in 0 until 5) {
            val tokMark = TimeSource.Monotonic.markNow()
            repeat(10) {
                tokCount = CssAstLanguagePlugin.tokenize(doc).size
            }
            val tokNanos = tokMark.elapsedNow().inWholeNanoseconds.coerceAtLeast(1L)
            tokBatchMbPerSec[batch] = batchMb / (tokNanos.toDouble() / 1_000_000_000.0)
        }

        repeat(100) {
            CssAstLanguagePlugin.parse(doc)
        }
        val parseBatchMbPerSec = DoubleArray(5)
        var result = CssAstLanguagePlugin.parse(doc)
        for (batch in 0 until 5) {
            val parseMark = TimeSource.Monotonic.markNow()
            repeat(10) {
                result = CssAstLanguagePlugin.parse(doc)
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
        NullLogger("ast", "css", "jvm-bench").info(
            "CSS JVM 100KB+ throughput:",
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
        expect(medianTok).toBeGreaterThanOrEqual(50.0)
    }

    it("tokenizes and parses Unicode CSS class names, custom properties, strings, and comments accurately") {
        val uniCss = """
            /* 日本語スタイル 🎨 */
            // SCSS 行コメント αβγ
            :root {
                --主題カラー: #ff00aa;
            }
            .見出し_αβγ {
                content: "こんにちは 🌍";
                color: var(--主題カラー);
            }
        """.trimIndent() + "\n"
        val doc = SourceDocument("unicode-check.scss", uniCss)
        val tokens = CssAstLanguagePlugin.tokenize(doc)
        val kinds = tokens.rawKinds()
        val hasClassIdent = (0 until tokens.size).any {
            kinds[it] == CssTokenKind.IDENTIFIER && tokens.sliceAt(it, doc) == "見出し_αβγ"
        }
        val hasCustomProp = (0 until tokens.size).any {
            kinds[it] == CssTokenKind.CUSTOM_PROP && tokens.sliceAt(it, doc) == "--主題カラー"
        }
        val hasString = (0 until tokens.size).any {
            kinds[it] == CssTokenKind.STRING && tokens.sliceAt(it, doc).contains("🌍")
        }
        expect(hasClassIdent).toBe(true)
        expect(hasCustomProp).toBe(true)
        expect(hasString).toBe(true)

        val res = CssAstLanguagePlugin.parse(doc)
        expect(res.hasErrors).toBe(false)
    }
}
