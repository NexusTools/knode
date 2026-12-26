package com.nexustools.knode.ast.html

import com.nexustools.knode.ast.source.SourceDocument
import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.JestSuiteNode
import com.nexustools.knode.jest.dsl.jestSuite
import com.nexustools.knode.nulllogger.NullLogger
import kotlin.time.TimeSource

@JestSuite
val htmlThroughputSuite: JestSuiteNode = jestSuite("HtmlThroughput") {
    it("meets >= 50 MB/s warm JVM tokenize throughput on a 100KB+ realistic HTML/SVG corpus") {
        val chunk = """
            <section class="card" data-active="true">
              <header class="card-header">
                <h2>Item Title</h2>
                <svg viewBox="0 0 24 24"><path id="icon" d="M0 0 L10 10 Z" /></svg>
              </header>
              <div class="card-body"><p>Hello &amp; welcome</p><img src="a.png" alt=pic></div>
            </section>
        """.trimIndent() + "\n"
        val repeats = (105_000 / chunk.length) + 1
        val largeText = buildString(repeats * chunk.length) {
            repeat(repeats) { append(chunk) }
        }
        expect(largeText.length).toBeGreaterThan(100_000)

        val doc = SourceDocument("large-jvm.html", largeText)
        val utf8Bytes = largeText.encodeToByteArray().size
        val batchBytes = 10.0 * utf8Bytes.toDouble()
        val batchMb = batchBytes / (1024.0 * 1024.0)

        repeat(100) {
            HtmlAstLanguagePlugin.tokenize(doc)
        }
        val tokBatchMbPerSec = DoubleArray(5)
        var tokCount = 0
        for (batch in 0 until 5) {
            val tokMark = TimeSource.Monotonic.markNow()
            repeat(10) {
                tokCount = HtmlAstLanguagePlugin.tokenize(doc).size
            }
            val tokNanos = tokMark.elapsedNow().inWholeNanoseconds.coerceAtLeast(1L)
            tokBatchMbPerSec[batch] = batchMb / (tokNanos.toDouble() / 1_000_000_000.0)
        }

        repeat(100) {
            HtmlAstLanguagePlugin.parse(doc)
        }
        val parseBatchMbPerSec = DoubleArray(5)
        var result = HtmlAstLanguagePlugin.parse(doc)
        for (batch in 0 until 5) {
            val parseMark = TimeSource.Monotonic.markNow()
            repeat(10) {
                result = HtmlAstLanguagePlugin.parse(doc)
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
        NullLogger("ast", "html", "jvm-bench").info(
            "HTML JVM 100KB+ throughput:",
            "bytes=", utf8Bytes,
            "tokens=", tokCount,
            "tokBatches=[", tokBatchesFormatted, "]",
            "medianTokMbPerSec=", (medianTok * 100.0).toLong() / 100.0,
            "parseBatches=[", parseBatchesFormatted, "]",
            "medianParseMbPerSec=", (medianParse * 100.0).toLong() / 100.0
        )

        expect(tokCount).toBeGreaterThan(0)
        expect(result.hasErrors).toBe(false)
        expect(result.structuralInfo.outlineSymbols.size).toBe(repeats)
        expect(medianTok).toBeGreaterThanOrEqual(50.0)
    }

    it("tokenizes and parses Unicode markup, attributes, comments, and entities accurately") {
        val uniChunk = """
            <!-- 日本語コメント 🚀 -->
            <div title="こんにちは 🌍 αβγ">
              <span data-label=値>テスト &amp; &#x1F600;</span>
            </div>
        """.trimIndent() + "\n"
        val doc = SourceDocument("unicode-check.html", uniChunk)
        val tokens = HtmlAstLanguagePlugin.tokenize(doc)
        val kinds = tokens.rawKinds()
        val hasEntity = (0 until tokens.size).any { kinds[it] == HtmlTokenKind.ENTITY_REF }
        val hasAttrVal = (0 until tokens.size).any {
            kinds[it] == HtmlTokenKind.ATTR_VALUE && tokens.sliceAt(it, doc).contains("🌍")
        }
        expect(hasEntity).toBe(true)
        expect(hasAttrVal).toBe(true)

        val res = HtmlAstLanguagePlugin.parse(doc)
        expect(res.hasErrors).toBe(false)
        expect(res.structuralInfo.outlineSymbols.single().name).toBe("div")
    }
}
