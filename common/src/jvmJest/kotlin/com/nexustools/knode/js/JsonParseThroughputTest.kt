package com.nexustools.knode.js

import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.jestSuite
import java.util.logging.Logger

@JestSuite("JsonParseThroughput")
val jsonParseThroughputSuite = jestSuite("JsonParseThroughput") {
    describe("JsonParseThroughput") {
        it("parsesAndStringifiesOneMegabyteMixedCorpusAtOver100MBpsOnWarmJvm") {
            val sb = StringBuilder(1_200_000)
            sb.append('[')
            val recordCount = 5600
            for (i in 0 until recordCount) {
                if (i > 0) sb.append(',')
                sb.append("""{"id":""")
                sb.append(i)
                sb.append(""","name":"User """)
                sb.append(i)
                sb.append("""\t\"alpha\"","title":"Engineer 🚀 日本語","active":""")
                sb.append(if ((i and 1) == 0) "true" else "false")
                sb.append(""","score":""")
                sb.append(i % 100)
                sb.append(""".75,"tags":["knode","json","fast"],"meta":{"tier":""")
                sb.append((i % 5) + 1)
                sb.append(""","verified":""")
                sb.append(if ((i % 3) == 0) "true" else "false")
                sb.append(""","ratio":0.125}}""")
            }
            sb.append(']')
            val corpus = sb.toString()
            val sizeBytes = corpus.encodeToByteArray().size
            expect(sizeBytes >= 1_000_000).toBe(true)
            val corpusMb = sizeBytes.toDouble() / (1024.0 * 1024.0)

            var lastParsed: Any? = null
            repeat(35) {
                lastParsed = JSON.parse(corpus)
            }
            val parseStartNs = System.nanoTime()
            repeat(10) {
                lastParsed = JSON.parse(corpus)
            }
            val parseElapsedSec = (System.nanoTime() - parseStartNs).toDouble() / 1_000_000_000.0
            val parseMbPerSec = (corpusMb * 10.0) / parseElapsedSec

            @Suppress("UNCHECKED_CAST")
            val parsedList = lastParsed as List<Map<String, Any?>>
            expect(parsedList.size).toBe(recordCount)

            var lastStringified: String? = null
            repeat(35) {
                lastStringified = JSON.stringify(parsedList)
            }
            val stringifyStartNs = System.nanoTime()
            repeat(10) {
                lastStringified = JSON.stringify(parsedList)
            }
            val stringifyElapsedSec = (System.nanoTime() - stringifyStartNs).toDouble() / 1_000_000_000.0
            val stringifyMbPerSec = (corpusMb * 10.0) / stringifyElapsedSec

            Logger.getLogger("JsonParseThroughput").info(
                "JSON.parse=${formatRate(parseMbPerSec)} MB/s, JSON.stringify=${formatRate(stringifyMbPerSec)} MB/s (corpusBytes=$sizeBytes)"
            )

            expect(lastStringified).toBe(corpus)
            expect(parseMbPerSec >= 100.0).toBe(true)
            expect(stringifyMbPerSec >= 100.0).toBe(true)
        }
    }
}

private fun formatRate(rate: Double): String {
    val tenths = kotlin.math.round(rate * 10.0).toLong()
    return "${tenths / 10}.${kotlin.math.abs(tenths % 10)}"
}
