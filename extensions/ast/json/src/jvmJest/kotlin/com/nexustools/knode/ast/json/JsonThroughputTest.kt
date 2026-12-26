package com.nexustools.knode.ast.json

import com.nexustools.knode.ast.model.AstParseMode
import com.nexustools.knode.ast.model.AstParseOptions
import com.nexustools.knode.ast.source.SourceDocument
import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.JestSuiteNode
import com.nexustools.knode.jest.dsl.jestSuite
import com.nexustools.knode.nulllogger.NullLogger
import kotlin.time.TimeSource

@JestSuite
val jsonThroughputSuite: JestSuiteNode = jestSuite("JsonThroughput") {
    it("meets >= 50 MB/s warm JVM tokenize throughput on a 100KB+ realistic JSON corpus") {
        val chunk = """
            {
              "id": 42,
              "service": "gateway-alpha",
              "enabled": true,
              "tags": ["edge", "http2", "tls"],
              "limits": { "qps": 12000, "burst": 250, "ratio": 0.95, "fallback": null }
            }
        """.trimIndent()
        val wrapped = buildString(110_000) {
            append("[\n")
            var first = true
            while (length < 105_000) {
                if (!first) append(",\n")
                first = false
                append(chunk)
            }
            append("\n]\n")
        }
        expect(wrapped.length).toBeGreaterThan(100_000)

        val doc = SourceDocument("large-jvm.json", wrapped)
        val utf8Bytes = wrapped.encodeToByteArray().size
        val batchMb = (10.0 * utf8Bytes.toDouble()) / (1024.0 * 1024.0)

        repeat(100) {
            JsonAstLanguagePlugin.tokenize(doc)
        }
        val tokBatchMbPerSec = DoubleArray(5)
        var tokCount = 0
        for (batch in 0 until 5) {
            val mark = TimeSource.Monotonic.markNow()
            repeat(10) {
                tokCount = JsonAstLanguagePlugin.tokenize(doc).size
            }
            val nanos = mark.elapsedNow().inWholeNanoseconds.coerceAtLeast(1L)
            tokBatchMbPerSec[batch] = batchMb / (nanos.toDouble() / 1_000_000_000.0)
        }

        repeat(20) {
            JsonAstLanguagePlugin.parse(doc)
        }
        val parseMark = TimeSource.Monotonic.markNow()
        var result = JsonAstLanguagePlugin.parse(doc)
        val parseNanos = parseMark.elapsedNow().inWholeNanoseconds.coerceAtLeast(1L)
        val parseMbPerSec = (utf8Bytes.toDouble() / (1024.0 * 1024.0)) / (parseNanos.toDouble() / 1_000_000_000.0)

        val sorted = tokBatchMbPerSec.sortedArray()
        val medianTok = sorted[2]
        val tokBatchesFormatted = tokBatchMbPerSec.joinToString(", ") { "${(it * 100.0).toLong() / 100.0}" }
        NullLogger("ast", "json", "jvm-bench").info(
            "JSON JVM 100KB+ throughput:",
            "bytes=", utf8Bytes,
            "tokens=", tokCount,
            "tokBatches=[", tokBatchesFormatted, "]",
            "medianTokMbPerSec=", (medianTok * 100.0).toLong() / 100.0,
            "parseMbPerSec=", (parseMbPerSec * 100.0).toLong() / 100.0
        )

        expect(tokCount).toBeGreaterThan(0)
        expect(result.hasErrors).toBe(false)
        expect(medianTok).toBeGreaterThanOrEqual(50.0)
    }

    it("tokenizes and parses Unicode-heavy JSON5/JSON keys and strings accurately") {
        val uniJson = """
            {
              "日本語キー": "こんにちは 🚀 αβγ",
              "emoji_list": ["🌍", "✨", "Δx = 1"],
              "nested": { "ключ": true }
            }
        """.trimIndent()
        val doc = SourceDocument("unicode.json", uniJson)
        val tokens = JsonAstLanguagePlugin.tokenize(doc)
        val kinds = tokens.rawKinds()
        val hasKey = (0 until tokens.size).any {
            kinds[it] == JsonTokenKind.STRING && tokens.sliceAt(it, doc) == "\"日本語キー\""
        }
        val hasRocket = (0 until tokens.size).any {
            kinds[it] == JsonTokenKind.STRING && tokens.sliceAt(it, doc).contains("🚀")
        }
        expect(hasKey).toBe(true)
        expect(hasRocket).toBe(true)
        val res = JsonAstLanguagePlugin.parse(doc, AstParseOptions(mode = AstParseMode.COMPACT_AST))
        expect(res.hasErrors).toBe(false)
        expect(res.structuralInfo.outlineSymbols).toHaveLength(3)
    }
}
