package com.nexustools.knode.ast.ruby

import com.nexustools.knode.ast.source.SourceDocument
import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.JestSuiteNode
import com.nexustools.knode.jest.dsl.jestSuite
import com.nexustools.knode.nulllogger.NullLogger
import kotlin.time.TimeSource

@JestSuite
val rubyThroughputSuite: JestSuiteNode = jestSuite("RubyThroughput") {
    it("meets >= 50 MB/s warm JVM tokenize throughput on a 100KB+ realistic Ruby corpus") {
        val chunk = """
            class InvoiceItem
              attr_reader :id, :amount
              def initialize(id:, amount: 100)
                @id = id
                @amount = amount
              end
              def compute(factor)
                total = @amount * factor
                "item=#{total}"
              end
            end
        """.trimIndent() + "\n"
        val repeats = (105_000 / chunk.length) + 1
        val largeText = buildString(repeats * chunk.length) {
            repeat(repeats) { append(chunk) }
        }
        expect(largeText.length).toBeGreaterThan(100_000)

        val doc = SourceDocument("large-jvm.rb", largeText)
        val utf8Bytes = largeText.encodeToByteArray().size
        val batchBytes = 10.0 * utf8Bytes.toDouble()
        val batchMb = batchBytes / (1024.0 * 1024.0)

        repeat(100) {
            RubyAstLanguagePlugin.tokenize(doc)
        }
        val tokBatchMbPerSec = DoubleArray(5)
        var tokCount = 0
        for (batch in 0 until 5) {
            val tokMark = TimeSource.Monotonic.markNow()
            repeat(10) {
                tokCount = RubyAstLanguagePlugin.tokenize(doc).size
            }
            val tokNanos = tokMark.elapsedNow().inWholeNanoseconds.coerceAtLeast(1L)
            tokBatchMbPerSec[batch] = batchMb / (tokNanos.toDouble() / 1_000_000_000.0)
        }

        repeat(100) {
            RubyAstLanguagePlugin.parse(doc)
        }
        val parseBatchMbPerSec = DoubleArray(5)
        var result = RubyAstLanguagePlugin.parse(doc)
        for (batch in 0 until 5) {
            val parseMark = TimeSource.Monotonic.markNow()
            repeat(10) {
                result = RubyAstLanguagePlugin.parse(doc)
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
        NullLogger("ast", "ruby", "jvm-bench").info(
            "Ruby JVM 100KB+ throughput:",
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

    it("tokenizes and parses Unicode identifiers, regexes, symbols, and interpolation accurately") {
        val uniChunk = """
            # 日本語コメント 🚀
            def greet_αβγ(値)
              msg = "こんにちは 🌍 #{値}"
              return msg if msg =~ /^こん/
              :done
            end
        """.trimIndent() + "\n"
        val doc = SourceDocument("unicode-check.rb", uniChunk)
        val tokens = RubyAstLanguagePlugin.tokenize(doc)
        val kinds = tokens.rawKinds()
        val hasIdent = (0 until tokens.size).any {
            kinds[it] == RubyTokenKind.IDENTIFIER && tokens.sliceAt(it, doc) == "greet_αβγ"
        }
        val hasRegex = (0 until tokens.size).any { kinds[it] == RubyTokenKind.REGEX_LITERAL }
        val hasSym = (0 until tokens.size).any { kinds[it] == RubyTokenKind.SYMBOL }
        expect(hasIdent).toBe(true)
        expect(hasRegex).toBe(true)
        expect(hasSym).toBe(true)

        val res = RubyAstLanguagePlugin.parse(doc)
        expect(res.hasErrors).toBe(false)
        expect(res.structuralInfo.outlineSymbols.any { it.name == "greet_αβγ" }).toBe(true)
    }
}
