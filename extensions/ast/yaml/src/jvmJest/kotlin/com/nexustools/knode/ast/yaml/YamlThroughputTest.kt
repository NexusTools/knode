package com.nexustools.knode.ast.yaml

import com.nexustools.knode.ast.model.AstParseMode
import com.nexustools.knode.ast.model.AstParseOptions
import com.nexustools.knode.ast.source.SourceDocument
import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.JestSuiteNode
import com.nexustools.knode.jest.dsl.jestSuite
import com.nexustools.knode.nulllogger.NullLogger
import kotlin.time.TimeSource

@JestSuite
val yamlThroughputSuite: JestSuiteNode = jestSuite("YamlThroughput") {
    it("meets >= 50 MB/s warm JVM tokenize throughput on a 100KB+ realistic YAML corpus") {
        val largeText = buildString(110_000) {
            var idx = 0
            while (length < 105_000) {
                append("doc_").append(idx).append(":\n")
                append("  enabled: true\n")
                append("  port: 8080\n")
                append("  tags: [edge, prod, v2]\n")
                append("  meta: { region: us-east, retries: 3 }\n")
                idx++
            }
        }
        expect(largeText.length).toBeGreaterThan(100_000)

        val doc = SourceDocument("large-jvm.yaml", largeText)
        val utf8Bytes = largeText.encodeToByteArray().size
        val batchMb = (10.0 * utf8Bytes.toDouble()) / (1024.0 * 1024.0)

        repeat(100) {
            YamlAstLanguagePlugin.tokenize(doc)
        }
        val tokBatchMbPerSec = DoubleArray(5)
        var tokCount = 0
        for (batch in 0 until 5) {
            val mark = TimeSource.Monotonic.markNow()
            repeat(10) {
                tokCount = YamlAstLanguagePlugin.tokenize(doc).size
            }
            val nanos = mark.elapsedNow().inWholeNanoseconds.coerceAtLeast(1L)
            tokBatchMbPerSec[batch] = batchMb / (nanos.toDouble() / 1_000_000_000.0)
        }

        repeat(20) {
            YamlAstLanguagePlugin.parse(doc)
        }
        val parseMark = TimeSource.Monotonic.markNow()
        val result = YamlAstLanguagePlugin.parse(doc)
        val parseNanos = parseMark.elapsedNow().inWholeNanoseconds.coerceAtLeast(1L)
        val parseMbPerSec = (utf8Bytes.toDouble() / (1024.0 * 1024.0)) / (parseNanos.toDouble() / 1_000_000_000.0)

        val sorted = tokBatchMbPerSec.sortedArray()
        val medianTok = sorted[2]
        val tokBatchesFormatted = tokBatchMbPerSec.joinToString(", ") { "${(it * 100.0).toLong() / 100.0}" }
        NullLogger("ast", "yaml", "jvm-bench").info(
            "YAML JVM 100KB+ throughput:",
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

    it("tokenizes and parses Unicode YAML keys, comments, and scalars accurately") {
        val uniYaml = """
            # 日本語コメント 🚀
            サービス:
              名前: "こんにちは 🌍 αβγ"
              フラグ: true
        """.trimIndent()
        val doc = SourceDocument("unicode.yaml", uniYaml)
        val tokens = YamlAstLanguagePlugin.tokenize(doc)
        val kinds = tokens.rawKinds()
        val hasKey = (0 until tokens.size).any {
            kinds[it] == YamlTokenKind.SCALAR && tokens.sliceAt(it, doc) == "サービス"
        }
        val hasVal = (0 until tokens.size).any {
            kinds[it] == YamlTokenKind.STRING_DOUBLE && tokens.sliceAt(it, doc).contains("🌍")
        }
        expect(hasKey).toBe(true)
        expect(hasVal).toBe(true)
        val res = YamlAstLanguagePlugin.parse(doc, AstParseOptions(mode = AstParseMode.COMPACT_AST))
        expect(res.hasErrors).toBe(false)
        expect(res.structuralInfo.outlineSymbols).toHaveLength(1)
    }
}
