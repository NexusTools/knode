package com.nexustools.knode.ast.sql

import com.nexustools.knode.ast.source.SourceDocument
import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.JestSuiteNode
import com.nexustools.knode.jest.dsl.jestSuite
import com.nexustools.knode.nulllogger.NullLogger
import kotlin.time.TimeSource

@JestSuite
val sqlThroughputSuite: JestSuiteNode = jestSuite("SqlThroughput") {
    it("meets >= 50 MB/s warm JVM tokenize throughput on a 100KB+ realistic SQL corpus") {
        val chunk = """
            SELECT u.id, u.email, COUNT(o.id) AS total_orders
            FROM users u
            LEFT JOIN orders o ON o.user_id = u.id
            WHERE u.active = TRUE AND o.amount >= 100
            GROUP BY u.id, u.email
            ORDER BY total_orders DESC;
            INSERT INTO audit_log (event_type, payload) VALUES ('sync', 'ok');
        """.trimIndent() + "\n"
        val repeats = (105_000 / chunk.length) + 1
        val largeText = buildString(repeats * chunk.length) {
            repeat(repeats) { append(chunk) }
        }
        expect(largeText.length).toBeGreaterThan(100_000)

        val doc = SourceDocument("large-jvm.sql", largeText)
        val utf8Bytes = largeText.encodeToByteArray().size
        val batchBytes = 10.0 * utf8Bytes.toDouble()
        val batchMb = batchBytes / (1024.0 * 1024.0)

        repeat(100) {
            SqlAstLanguagePlugin.tokenize(doc)
        }
        val tokBatchMbPerSec = DoubleArray(5)
        var tokCount = 0
        for (batch in 0 until 5) {
            val tokMark = TimeSource.Monotonic.markNow()
            repeat(10) {
                tokCount = SqlAstLanguagePlugin.tokenize(doc).size
            }
            val tokNanos = tokMark.elapsedNow().inWholeNanoseconds.coerceAtLeast(1L)
            tokBatchMbPerSec[batch] = batchMb / (tokNanos.toDouble() / 1_000_000_000.0)
        }

        repeat(100) {
            SqlAstLanguagePlugin.parse(doc)
        }
        val parseBatchMbPerSec = DoubleArray(5)
        var result = SqlAstLanguagePlugin.parse(doc)
        for (batch in 0 until 5) {
            val parseMark = TimeSource.Monotonic.markNow()
            repeat(10) {
                result = SqlAstLanguagePlugin.parse(doc)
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
        NullLogger("ast", "sql", "jvm-bench").info(
            "SQL JVM 100KB+ throughput:",
            "bytes=", utf8Bytes,
            "tokens=", tokCount,
            "tokBatches=[", tokBatchesFormatted, "]",
            "medianTokMbPerSec=", (medianTok * 100.0).toLong() / 100.0,
            "parseBatches=[", parseBatchesFormatted, "]",
            "medianParseMbPerSec=", (medianParse * 100.0).toLong() / 100.0
        )

        expect(tokCount).toBeGreaterThan(0)
        expect(result.hasErrors).toBe(false)
        expect(result.structuralInfo.outlineSymbols.size).toBe(repeats * 2)
        expect(medianTok).toBeGreaterThanOrEqual(50.0)
    }

    it("tokenizes and parses Unicode quoted identifiers, strings, dollar quotes, and comments accurately") {
        val uniChunk = """
            -- 日本語コメント 🚀
            SELECT "ユーザー名", `商品名`
            FROM orders
            WHERE note = 'こんにちは 🌍' OR tag = ${'$'}pg${'$'}αβγ${'$'}pg${'$'};
        """.trimIndent() + "\n"
        val doc = SourceDocument("unicode-check.sql", uniChunk)
        val tokens = SqlAstLanguagePlugin.tokenize(doc)
        val kinds = tokens.rawKinds()
        val hasQuoted = (0 until tokens.size).any {
            kinds[it] == SqlTokenKind.QUOTED_IDENTIFIER && tokens.sliceAt(it, doc) == "\"ユーザー名\""
        }
        val hasDollar = (0 until tokens.size).any {
            kinds[it] == SqlTokenKind.DOLLAR_STRING && tokens.sliceAt(it, doc).contains("αβγ")
        }
        expect(hasQuoted).toBe(true)
        expect(hasDollar).toBe(true)

        val res = SqlAstLanguagePlugin.parse(doc)
        expect(res.hasErrors).toBe(false)
    }
}
