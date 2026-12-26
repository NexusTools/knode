package com.nexustools.knode.ast.toml

import com.nexustools.knode.ast.model.AstParseMode
import com.nexustools.knode.ast.model.AstParseOptions
import com.nexustools.knode.ast.source.SourceDocument
import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.JestSuiteNode
import com.nexustools.knode.jest.dsl.jestSuite
import com.nexustools.knode.nulllogger.NullLogger
import kotlin.time.TimeSource

@JestSuite
val tomlThroughputSuite: JestSuiteNode = jestSuite("TomlThroughput") {
    it("meets >= 50 MB/s warm JVM tokenize throughput on a 100KB+ realistic TOML corpus") {
        val largeText = buildString(110_000) {
            var idx = 0
            while (length < 105_000) {
                append("[service_").append(idx).append("]\n")
                append("name = \"edge-proxy-").append(idx).append("\"\n")
                append("enabled = true\n")
                append("ports = [8080, 8443, 9090]\n")
                append("limits = { qps = 12000, timeout = 30.5, hex = 0xFF }\n")
                append("created = 2026-01-15T10:30:00Z\n\n")
                idx++
            }
        }
        expect(largeText.length).toBeGreaterThan(100_000)

        val doc = SourceDocument("large-jvm.toml", largeText)
        val utf8Bytes = largeText.encodeToByteArray().size
        val batchMb = (10.0 * utf8Bytes.toDouble()) / (1024.0 * 1024.0)

        repeat(100) {
            TomlAstLanguagePlugin.tokenize(doc)
        }
        val tokBatchMbPerSec = DoubleArray(5)
        var tokCount = 0
        for (batch in 0 until 5) {
            val mark = TimeSource.Monotonic.markNow()
            repeat(10) {
                tokCount = TomlAstLanguagePlugin.tokenize(doc).size
            }
            val nanos = mark.elapsedNow().inWholeNanoseconds.coerceAtLeast(1L)
            tokBatchMbPerSec[batch] = batchMb / (nanos.toDouble() / 1_000_000_000.0)
        }

        repeat(20) {
            TomlAstLanguagePlugin.parse(doc)
        }
        val parseMark = TimeSource.Monotonic.markNow()
        val result = TomlAstLanguagePlugin.parse(doc)
        val parseNanos = parseMark.elapsedNow().inWholeNanoseconds.coerceAtLeast(1L)
        val parseMbPerSec = (utf8Bytes.toDouble() / (1024.0 * 1024.0)) / (parseNanos.toDouble() / 1_000_000_000.0)

        val sorted = tokBatchMbPerSec.sortedArray()
        val medianTok = sorted[2]
        val tokBatchesFormatted = tokBatchMbPerSec.joinToString(", ") { "${(it * 100.0).toLong() / 100.0}" }
        NullLogger("ast", "toml", "jvm-bench").info(
            "TOML JVM 100KB+ throughput:",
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

    it("tokenizes and parses Unicode TOML keys, strings, and comments accurately") {
        val uniToml = """
            # 日本語コメント 🚀
            [パッケージ]
            "名前" = "こんにちは 🌍 αβγ"
            有効 = true
        """.trimIndent()
        val doc = SourceDocument("unicode.toml", uniToml)
        val tokens = TomlAstLanguagePlugin.tokenize(doc)
        val kinds = tokens.rawKinds()
        val hasSection = (0 until tokens.size).any {
            kinds[it] == TomlTokenKind.LBRACKET
        }
        val hasStr = (0 until tokens.size).any {
            kinds[it] == TomlTokenKind.BASIC_STRING && tokens.sliceAt(it, doc).contains("🌍")
        }
        expect(hasSection).toBe(true)
        expect(hasStr).toBe(true)

        val asciiQuoted = """
            # 日本語コメント 🚀
            [pkg]
            "名前" = "こんにちは 🌍 αβγ"
            enabled = true
        """.trimIndent()
        val res = TomlAstLanguagePlugin.parse(
            SourceDocument("unicode2.toml", asciiQuoted),
            AstParseOptions(mode = AstParseMode.COMPACT_AST)
        )
        expect(res.hasErrors).toBe(false)
        expect(res.structuralInfo.outlineSymbols).toHaveLength(1)
    }
}
