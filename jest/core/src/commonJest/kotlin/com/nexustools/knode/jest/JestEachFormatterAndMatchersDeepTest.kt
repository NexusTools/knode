package com.nexustools.knode.jest

import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.exception.KNodeException
import com.nexustools.knode.jest.dsl.JestEachFormatter
import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.JestSuiteNode
import com.nexustools.knode.jest.dsl.jestSuite
import com.nexustools.knode.jest.expect.AssertionFailureError
import com.nexustools.knode.jest.expect.AsymmetricMatchers
import com.nexustools.knode.jest.expect.NegatedAsymmetricMatchers
import com.nexustools.knode.jest.expect.UnsetMatcherValue

private data class SampleEachRow(
    val title: String,
    val nested: SampleEachNested,
    val tags: List<Int>,
    val meta: Map<String, String>
)

private data class SampleEachNested(val count: Int)

@JestSuite
val jestEachFormatterAndMatchersDeepTestSuite: JestSuiteNode = jestSuite("JestEachFormatterAndMatchersDeepTest") {
    describe("JestEachFormatter specifiers, array unpacking, property paths, and edge cases") {
        it("formats all printf specifiers, escaped percent, row index, and mismatched arity") {
            val formatted = JestEachFormatter.formatTitle(
                template = "100%% #%# s=%s null=%s d=%d i=%i f=%f j=%j o=%o unknown=%p trailing=%s",
                row = listOf("ok", null, 42.9f, " 12.6 ", 3.25, mapOf("a" to "x\n\"y\"\\z\t\r"), listOf(1, 2)),
                index = 3
            )
            expect(formatted).toContain("100% #3 s=ok null=null d=42 i=13 f=3.25")
            expect(formatted).toContain("j={\"a\":\"x\\n\\\"y\\\"\\\\z\\t\\r\"}")
            expect(formatted).toContain("o=Array [ 1, 2, ]")
            expect(formatted).toContain("unknown=%p")
            expect(formatted).toContain("trailing=%s")

            // Non-finite numbers & invalid string conversions -> NaN / null
            expect(
                JestEachFormatter.formatTitle(
                    "%d %i %d %f %f %j %j %j",
                    listOf(Double.NaN, Float.POSITIVE_INFINITY, "bad", "bad", true, Double.NaN, Float.NEGATIVE_INFINITY, null),
                    0
                )
            ).toBe("NaN NaN NaN NaN NaN null null null")

            // Byte, Short, Int, Long, and JSON array/boolean/object formatting
            expect(
                JestEachFormatter.formatTitle(
                    "%d %d %d %d %f %j %j %j",
                    listOf(1.toByte(), 2.toShort(), 3, 4L, 5.5f, true, arrayOf<Any?>(1, "a"), mapOf<Any?, Any?>(null to 9)),
                    0
                )
            ).toBe("1 2 3 4 5.5 true [1,\"a\"] {\"null\":9}")
        }

        it("unpacks Pair, Triple, Array, and all primitive arrays plus scalar rows") {
            expect(JestEachFormatter.formatTitle("%s:%d", "k" to 7, 0)).toBe("k:7")
            expect(JestEachFormatter.formatTitle("%s:%d:%f", Triple("a", 2, 1.5), 0)).toBe("a:2:1.5")
            expect(JestEachFormatter.formatTitle("%s-%s", arrayOf<Any?>("x", "y"), 0)).toBe("x-y")
            expect(JestEachFormatter.formatTitle("%d,%d", byteArrayOf(4, 5), 0)).toBe("4,5")
            expect(JestEachFormatter.formatTitle("%d,%d", shortArrayOf(6, 7), 0)).toBe("6,7")
            expect(JestEachFormatter.formatTitle("%d,%d", intArrayOf(8, 9), 0)).toBe("8,9")
            expect(JestEachFormatter.formatTitle("%d,%d", longArrayOf(10L, 11L), 0)).toBe("10,11")
            expect(JestEachFormatter.formatTitle("%f,%f", floatArrayOf(1.5f, 2.5f), 0)).toBe("1.5,2.5")
            expect(JestEachFormatter.formatTitle("%f,%f", doubleArrayOf(3.5, 4.5), 0)).toBe("3.5,4.5")
            expect(JestEachFormatter.formatTitle("%s,%s", booleanArrayOf(true, false), 0)).toBe("true,false")
            expect(JestEachFormatter.formatTitle("%s,%s", charArrayOf('a', 'b'), 0)).toBe("a,b")
            expect(JestEachFormatter.formatTitle("%s %s", "solo", 0)).toBe("solo %s")
        }

        it("resolves nested \$prop expressions across Map, Pair, Triple, List, Array, and data classes") {
            val mapRow = mapOf(
                0 to "zero",
                "pair" to ("L" to "R"),
                "triple" to Triple("T0", "T1", "T2"),
                "list" to listOf("item0", "item1"),
                "arr" to arrayOf("arr0", "arr1"),
                "nil" to null
            )
            expect(
                JestEachFormatter.formatTitle(
                    "\$0 \$pair.first \$pair.1 \$triple.third \$triple.0 \$list.1 \$arr.0 \$nil \$missing \$pair.bad \$list.99 \$list.nope \$arr.99 \$arr.nope \$nil.sub",
                    mapRow,
                    0
                )
            ).toBe("zero L R T2 T0 item1 arr0 null \$missing \$pair.bad \$list.99 \$list.nope \$arr.99 \$arr.nope \$nil.sub")

            val dcRow = SampleEachRow(
                title = "hello",
                nested = SampleEachNested(count = 9),
                tags = listOf(1, 2),
                meta = mapOf("k" to "v")
            )
            expect(
                JestEachFormatter.formatTitle("\$title \$nested.count \$tags \$missing", dcRow, 0)
            ).toBe("hello 9 [1, 2] \$missing")

            val quotedObj = object {
                override fun toString(): String = "Row(label=\"a, \\\"b\\\"\", inner=Box(v=42))"
            }
            expect(JestEachFormatter.formatTitle("\$label \$inner.v", quotedObj, 0))
                .toBe("\"a, \\\"b\\\"\" 42")

            // Non-data-class string and trailing '$' edge case
            expect(JestEachFormatter.formatTitle("cost=$ \$unknown", "plain", 0)).toBe("cost=$ \$unknown")
        }

        it.each(
            listOf(
                byteArrayOf(1, 2),
                byteArrayOf(3, 4)
            )
        )("it.each unpacks ByteArray row %# -> %d + %d") { arr ->
            expect(arr.size).toBe(2)
            expect(arr[0] + arr[1]).toBeGreaterThan(2)
        }

        describe.each(listOf(Triple(2, 3, 5), Triple(4, 5, 9)))("describe.each \$0 + \$1 = \$2") { (a, b, sum) ->
            it("sums \$first and \$second") {
                expect(a + b).toBe(sum)
            }
        }
    }

    describe("Expectation uncovered matcher branches, numeric precision, and error diagnostics") {
        it("validates Long vs Double precision comparisons and NaN / non-number failures") {
            val bigOdd = 9_007_199_254_740_993L
            val bigEven = 9_007_199_254_740_992L
            expect(bigOdd).toBeGreaterThan(bigEven)
            expect(bigOdd).toBeGreaterThan(bigEven.toDouble())
            expect(bigEven.toDouble()).toBeLessThan(bigOdd)

            expect { expect(1).toBeGreaterThan(Double.NaN) }.toThrow(AssertionFailureError::class)
            expect { expect("not-a-number").toBeLessThan(5) }.toThrow(AssertionFailureError::class)
            expect { expect(1).toBeNaN() }.toThrow(AssertionFailureError::class)
            expect { expect(null).toBeDefined() }.toThrow(AssertionFailureError::class)
            expect { expect("val").toBeUndefined() }.toThrow(AssertionFailureError::class)
            expect { expect(null).toBeNotNull() }.toThrow(AssertionFailureError::class)
            expect { expect(UnsetMatcherValue).toBeTruthy() }.toThrow(AssertionFailureError::class)
            expect { expect(1).not.toBeTruthy() }.toThrow(AssertionFailureError::class)
        }

        it("covers toContain, toContainEqual, toHaveLength, toMatch, and toBeInstanceOf branches") {
            expect("hello").toContain('e')
            expect("hello").not.toContain(42)
            expect(KNodeBuffer.from("hello")).not.toContain(true)
            expect(byteArrayOf(1, 2, 3)).toContain(2.toByte())
            expect(shortArrayOf(4, 5)).toContain(5.toShort())
            expect(longArrayOf(10L, 20L)).toContain(20L)
            expect(floatArrayOf(1.5f, 2.5f)).toContain(2.5f)
            expect(doubleArrayOf(3.5, 4.5)).toContain(4.5)
            expect(booleanArrayOf(true, false)).toContain(false)
            expect(charArrayOf('x', 'y')).toContain('y')
            expect(arrayOf("p", "q")).toContainEqual("q")

            expect { expect(123).toContainEqual("x") }.toThrow(AssertionFailureError::class)
            expect { expect(123).toContainEqual("x") }.toThrow("for toContain")

            expect(null).not.toBeInstanceOf(String::class)
            expect { expect(null).toBeInstanceOf(String::class) }.toThrow(AssertionFailureError::class)
            expect { expect("abc").toMatch("\\d+") }.toThrow(AssertionFailureError::class)
            expect { expect("abc").not.toMatch("b") }.toThrow(AssertionFailureError::class)
            expect { expect(listOf(1)).toHaveLength(2) }.toThrow(AssertionFailureError::class)
        }

        it("covers toHaveProperty edge key paths, toMatchObject on Throwable, and toThrow overloads") {
            val root = mapOf(
                "list" to listOf("x"),
                "arr" to arrayOf("y"),
                "pair" to (1 to 2),
                "triple" to Triple(1, 2, 3),
                "err" to IllegalStateException("plain-err"),
                "kerr" to KNodeException("k-err", code = "E_K"),
                "a" to mapOf("[b" to "unclosed")
            )
            expect(root).toHaveProperty("", root)
            expect(root).toHaveProperty("a[b", "unclosed")
            expect(root).not.toHaveProperty("list[9]")
            expect(root).not.toHaveProperty("list.bad")
            expect(root).not.toHaveProperty("arr[9]")
            expect(root).not.toHaveProperty("arr.bad")
            expect(root).not.toHaveProperty("pair.third")
            expect(root).not.toHaveProperty("triple.fourth")
            expect(root).toHaveProperty("err.name", "IllegalStateException")
            expect(root).not.toHaveProperty("err.missing")
            expect(root).not.toHaveProperty("err.message.sub")

            expect(KNodeException("k-err", code = "E_K")).toMatchObject(mapOf("code" to "E_K", "message" to "k-err"))
            expect(IllegalStateException("plain")).toMatchObject(mapOf("message" to "plain"))
            expect { expect(mapOf("a" to 1)).toMatchObject(mapOf("a" to 2)) }.toThrow(AssertionFailureError::class)

            val thrownDirect = KNodeException("direct-msg", code = "E_DIR")
            expect(thrownDirect).toThrow()
            expect(thrownDirect).toThrow("direct-msg")
            expect(thrownDirect).toThrow(Regex("^direct-.*"))
            expect(thrownDirect).toThrow(KNodeException::class)
            expect(thrownDirect).toThrow(KNodeException("direct-msg", code = "E_DIR"))
            expect(thrownDirect).toThrow(expect.any(KNodeException::class))

            expect { expect { Unit }.toThrow("missing") }.toThrow(AssertionFailureError::class)
            expect { expect { throw RuntimeException("a") }.toThrow("b") }.toThrow(AssertionFailureError::class)
            expect { expect { throw RuntimeException("a") }.toThrow(Regex("\\d+")) }.toThrow(AssertionFailureError::class)
            expect { expect { throw RuntimeException("a") }.toThrow(IllegalArgumentException::class) }.toThrow(AssertionFailureError::class)
            expect { expect { throw RuntimeException("a") }.toThrow(RuntimeException("b")) }.toThrow(AssertionFailureError::class)
            expect { expect { throw RuntimeException("a") }.toThrow(expect.stringContaining("zzz")) }.toThrow(AssertionFailureError::class)
            expect { expect { throw RuntimeException("a") }.not.toThrow() }.toThrow(AssertionFailureError::class)
            expect { expect { Unit }.toThrowErrorMatchingSnapshot() }.toThrow(AssertionFailureError::class)
            expect { expect { Unit }.toThrowErrorMatchingInlineSnapshot("\"x\"") }.toThrow(AssertionFailureError::class)
        }

        it("covers mock matcher error branches, thrown results, and AsymmetricMatchers descriptions") {
            val mockFn = jest.fn1<Int, Int> { x ->
                if (x < 0) throw IllegalArgumentException("neg:$x")
                x * 2
            }
            expect(mockFn(5)).toBe(10)
            expect { mockFn(-1) }.toThrow("neg:-1")

            expect(mockFn).toHaveBeenCalledTimes(2)
            expect(mockFn).toHaveReturnedTimes(1)
            expect(mockFn).toHaveReturnedWith(10)
            expect(mockFn).toHaveNthReturnedWith(1, 10)
            // Last call threw, so toHaveLastReturnedWith and 2nd return fail
            expect { expect(mockFn).toHaveLastReturnedWith(10) }.toThrow(AssertionFailureError::class)
            expect { expect(mockFn).toHaveNthReturnedWith(2, 10) }.toThrow(AssertionFailureError::class)
            expect { expect(mockFn).toHaveBeenNthCalledWith(0, 5) }.toThrow(IllegalArgumentException::class)
            expect { expect(mockFn).toHaveNthReturnedWith(0, 10) }.toThrow(IllegalArgumentException::class)
            expect { expect("not-a-mock").toHaveBeenCalled() }.toThrow(AssertionFailureError::class)
            expect { expect(mockFn).toHaveBeenCalledWith(999) }.toThrow(AssertionFailureError::class)
            expect { expect(mockFn).toHaveBeenLastCalledWith(5) }.toThrow(AssertionFailureError::class)

            // AsymmetricMatchers & NegatedAsymmetricMatchers full description & primitive branch checks
            expect(AsymmetricMatchers.anything().describe()).toBe("Any<anything>")
            expect(AsymmetricMatchers.any(Int::class).describe()).toBe("Any<Int>")
            expect(AsymmetricMatchers.stringMatching("^hi").asymmetricMatch("hi!")).toBe(true)
            expect(AsymmetricMatchers.stringMatching("^hi").describe()).toBe("StringMatching(/^hi/)")
            expect(AsymmetricMatchers.arrayContaining(1, 2).asymmetricMatch(intArrayOf(2, 1))).toBe(true)
            expect(AsymmetricMatchers.arrayContaining(1).asymmetricMatch("not-array")).toBe(false)
            expect(AsymmetricMatchers.objectContaining("a" to 1).asymmetricMatch("not-map")).toBe(false)
            expect(AsymmetricMatchers.closeTo(1.0, 2).asymmetricMatch("not-num")).toBe(false)
            expect(AsymmetricMatchers.closeTo(Double.POSITIVE_INFINITY, 2).asymmetricMatch(1.0)).toBe(false)

            expect(NegatedAsymmetricMatchers.any(Int::class).describe()).toBe("not.Any<Int>")
            expect(NegatedAsymmetricMatchers.arrayContaining(1, 2).asymmetricMatch(listOf(3))).toBe(true)
            expect(NegatedAsymmetricMatchers.objectContaining("a" to 1).asymmetricMatch(mapOf("b" to 2))).toBe(true)
            expect(NegatedAsymmetricMatchers.stringContaining("x").describe()).toBe("not.StringContaining(\"x\")")
            expect(NegatedAsymmetricMatchers.stringMatching("\\d+").asymmetricMatch("abc")).toBe(true)
            expect(NegatedAsymmetricMatchers.closeTo(1.0).asymmetricMatch(5.0)).toBe(true)
        }
    }
}
