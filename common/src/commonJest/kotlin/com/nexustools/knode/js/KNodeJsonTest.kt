package com.nexustools.knode.js

import com.nexustools.knode.exception.KNodeException
import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.jestSuite
import com.nexustools.knode.runtime.KNodeModuleId
import com.nexustools.knode.runtime.KNodeModuleRegistry

private class CustomUnserializable(val tag: String)

@JestSuite("KNodeJson")
val knodeJsonSuite = jestSuite("KNodeJson") {
    describe("KNodeJson") {
        it("parsesPrimitivesObjectsArraysEscapesAndCoercesInputText") {
            expect(JSON.parse("null")).toBeNull()
            expect(JSON.parse("true")).toBe(true)
            expect(JSON.parse("false")).toBe(false)
            expect(JSON.parse("42")).toBe(42)
            expect(JSON.parse("-2147483648")).toBe(Int.MIN_VALUE)
            expect(JSON.parse("2147483647")).toBe(Int.MAX_VALUE)

            // Integral values outside 32-bit Int and -0/-0.0 stay Double (never Long).
            val bigSafe = JSON.parse("9007199254740991")
            expect(bigSafe is Double).toBe(true)
            expect(bigSafe).toBe(9007199254740991.0)
            val justOverInt = JSON.parse("2147483648")
            expect(justOverInt is Double).toBe(true)
            expect(justOverInt).toBe(2147483648.0)

            val negZeroInt = JSON.parse("-0") as Double
            expect(negZeroInt.toRawBits()).toBe((-0.0).toRawBits())
            val negZeroFloat = JSON.parse("-0.0") as Double
            expect(negZeroFloat.toRawBits()).toBe((-0.0).toRawBits())

            expect(JSON.parse("3.5")).toBe(3.5)
            expect(JSON.parse("1e2")).toBe(100)
            expect(JSON.parse("\"hi\\n\\\"\\\\\\u0041\\uD83D\\uDE00\"")).toBe("hi\n\"\\A😀")

            // Non-String input coercion (ECMA-262 ToString).
            expect(JSON.parse(null)).toBeNull()
            expect(JSON.parse(42)).toBe(42)
            expect(JSON.parse(-0.0)).toBe(0)
            expect(JSON.parse(true)).toBe(true)
            expect { JSON.parse(Unit) }.toThrow(SyntaxError::class)
            expect { JSON.parse(Double.NaN) }.toThrow(SyntaxError::class)

            @Suppress("UNCHECKED_CAST")
            val parsed = JSON.parse("""{"k":"v","arr":[1,true,null,"x"]}""") as MutableMap<String, Any?>
            expect(parsed["k"]).toBe("v")
            @Suppress("UNCHECKED_CAST")
            val arr = parsed["arr"] as MutableList<Any?>
            expect(arr).toEqual(listOf(1, true, null, "x"))

            // Direct mutable view / map round-trip.
            arr[0] = 99
            arr.add("added")
            parsed["extra"] = false
            expect(JSON.stringify(parsed)).toBe("""{"k":"v","arr":[99,true,null,"x","added"],"extra":false}""")
        }

        it("appliesBottomUpReviverInJsonParse") {
            val order = mutableListOf<String>()
            val revived = JSON.parse("""{"a":1,"nested":{"b":2,"drop":"x"},"arr":[10,20]}""") { key, value ->
                order.add(key)
                when (key) {
                    "b" -> (value as Int) * 10
                    "drop" -> Unit
                    "0" -> 100
                    else -> value
                }
            }
            expect(order.last()).toBe("")
            @Suppress("UNCHECKED_CAST")
            val obj = revived as Map<String, Any?>
            @Suppress("UNCHECKED_CAST")
            val nested = obj["nested"] as Map<String, Any?>
            expect(nested["b"]).toBe(20)
            expect(nested.containsKey("drop")).toBe(false)
            @Suppress("UNCHECKED_CAST")
            val arr = obj["arr"] as List<Any?>
            expect(arr).toEqual(listOf(100, 20))

            expect(DefaultSystemJsRuntime.jsonParse("""{"keep":1,"gone":2}""") { key, value ->
                if (key == "gone") Unit else value
            }).toEqual(mapOf("keep" to 1))
        }

        it("stringifiesWithReplacersAllowListsSpacingToJsonAndTypeErrors") {
            val sample = linkedMapOf<String, Any?>(
                "a" to 1,
                "b" to listOf(2, Unit, { }),
                "omitted" to Unit,
                "fn" to { },
                "nan" to Double.NaN,
                "inf" to Double.POSITIVE_INFINITY,
                "negZero" to -0.0,
                "emptyObj" to emptyMap<String, Any?>(),
                "emptyArr" to emptyList<Any?>()
            )
            expect(JSON.stringify(sample)).toBe(
                """{"a":1,"b":[2,null,null],"nan":null,"inf":null,"negZero":0,"emptyObj":{},"emptyArr":[]}"""
            )
            expect(JSON.stringify(Unit)).toBeNull()
            expect(JSON.stringify({ })).toBeNull()
            expect(JSON.stringify(null)).toBe("null")

            // Date and URL toJSON(), RegExp -> {}
            val epochDate = Date(0.0)
            expect(JSON.stringify(epochDate)).toBe("\"1970-01-01T00:00:00.000Z\"")
            expect(JSON.stringify(Date(Double.NaN))).toBe("null")
            expect(JSON.stringify(URL("https://example.org/a?b=1"))).toBe("\"https://example.org/a?b=1\"")
            expect(JSON.stringify(RegExp("abc", "g"))).toBe("{}")

            // Spacing clamping (Int 0..10, negative -> compact, String -> max 10 chars, empty -> compact).
            val prettyObj = linkedMapOf("x" to 1, "y" to listOf(2, 3), "empty" to emptyMap<String, Any?>())
            expect(JSON.stringify(prettyObj, space = 2)).toBe(
                "{\n  \"x\": 1,\n  \"y\": [\n    2,\n    3\n  ],\n  \"empty\": {}\n}"
            )
            expect(JSON.stringify(prettyObj, null, -4)).toBe("""{"x":1,"y":[2,3],"empty":{}}""")
            expect(JSON.stringify(mapOf("k" to 1), space = 20)).toBe("{\n          \"k\": 1\n}")
            expect(JSON.stringify(mapOf("k" to 1), space = "1234567890EXTRA")).toBe("{\n1234567890\"k\": 1\n}")
            expect(JSON.stringify(mapOf("k" to 1), space = "")).toBe("""{"k":1}""")

            // Allow-list replacer (List, Set, Array, numeric keys).
            expect(
                JSON.stringify(linkedMapOf("c" to 3, "a" to 1, "b" to 2, "1" to 9), listOf("b", "a", 1, "b"))
            ).toBe("""{"b":2,"a":1,"1":9}""")
            expect(
                JSON.stringify(linkedMapOf("c" to 3, "a" to 1, "b" to 2), arrayOf("a", "c"))
            ).toBe("""{"a":1,"c":3}""")

            // Transformer replacer function.
            val replacedOut = JSON.stringify(
                linkedMapOf("keep" to 5, "secret" to "pw", "arr" to listOf(1, 2)),
                { key: String, value: Any? ->
                    when (key) {
                        "secret" -> Unit
                        "keep" -> (value as Int) + 10
                        else -> value
                    }
                },
                2
            )
            expect(replacedOut).toBe("{\n  \"keep\": 15,\n  \"arr\": [\n    1,\n    2\n  ]\n}")

            // Circular structures and unsupported stringify values -> TypeError.
            val cyclicMap = linkedMapOf<String, Any?>()
            cyclicMap["self"] = cyclicMap
            expect { JSON.stringify(cyclicMap) }.toThrow(TypeError::class)
            expect { DefaultSystemJsRuntime.jsonStringify(cyclicMap, null, null) }.toThrow(TypeError::class)

            val cyclicList = mutableListOf<Any?>()
            cyclicList.add(cyclicList)
            expect { JSON.stringify(cyclicList) }.toThrow(TypeError::class)
            expect { DefaultSystemJsRuntime.jsonStringify(cyclicList, null, null) }.toThrow(TypeError::class)

            expect { JSON.stringify(CustomUnserializable("bad")) }.toThrow(TypeError::class)
            expect { DefaultSystemJsRuntime.jsonStringify(CustomUnserializable("bad"), null, null) }.toThrow(TypeError::class)
        }

        it("parsesDepthLimitsUnicodeCollisionsNumberEdgesAndThrowsSyntaxErrorWithPosition") {
            // Depth boundary: 2048 nested arrays succeeds, 2049 throws at position 2048.
            val maxDepthJson = "[".repeat(2048) + "42" + "]".repeat(2048)
            var cur: Any? = DefaultSystemJsRuntime.jsonParse(maxDepthJson, null)
            for (i in 0 until 2048) {
                val list = cur as List<*>
                expect(list.size).toBe(1)
                cur = list[0]
            }
            expect(cur).toBe(42)

            val overDepthJson = "[".repeat(2049) + "42" + "]".repeat(2049)
            var depthErr: SyntaxError? = null
            try {
                DefaultSystemJsRuntime.jsonParse(overDepthJson, null)
            } catch (ex: SyntaxError) {
                depthErr = ex
            }
            expect(depthErr).toBeNotNull()
            expect(depthErr!!.message.contains("at position 2048")).toBe(true)

            // Escapes, surrogates, non-Latin-1 keys/values, escaped & >32-char keys + round-trip.
            val longKey = "k_" + "x".repeat(40)
            val richJson = """{"esc":"\"\\/\b\f\n\r\t\u0041\uD83D\uDE00","日本語":"🚀\u00E9","k\n1":"v1","$longKey":"v2"}"""
            @Suppress("UNCHECKED_CAST")
            val richObj = DefaultSystemJsRuntime.jsonParse(richJson, null) as Map<String, Any?>
            expect(richObj["esc"]).toBe("\"\\/\b\u000C\n\r\tA😀")
            expect(richObj["日本語"]).toBe("🚀\u00E9")
            expect(richObj["k\n1"]).toBe("v1")
            expect(richObj[longKey]).toBe("v2")

            val roundTrip = DefaultSystemJsRuntime.jsonStringify(richObj, null, null)!!
            @Suppress("UNCHECKED_CAST")
            val reparsed = JSON.parse(roundTrip) as Map<String, Any?>
            expect(reparsed["esc"]).toBe("\"\\/\b\u000C\n\r\tA😀")
            expect(reparsed["日本語"]).toBe("🚀\u00E9")
            expect(reparsed["k\n1"]).toBe("v1")
            expect(reparsed[longKey]).toBe("v2")

            // JsonKeyCache hash collisions ("Aa" vs "BB", "AaAa" vs "BBBB" vs "AaBB" vs "BBAa").
            val collisionJson = """[
                {"Aa":1,"BB":2,"AaAa":3,"BBBB":4,"AaBB":5,"BBAa":6},
                {"Aa":11,"BB":22,"AaAa":33,"BBBB":44,"AaBB":55,"BBAa":66}
            ]"""
            @Suppress("UNCHECKED_CAST")
            val rows = DefaultSystemJsRuntime.jsonParse(collisionJson, null) as List<Map<String, Any?>>
            expect(rows.size).toBe(2)
            expect(rows[0]["Aa"]).toBe(1)
            expect(rows[0]["BB"]).toBe(2)
            expect(rows[0]["AaAa"]).toBe(3)
            expect(rows[0]["BBBB"]).toBe(4)
            expect(rows[0]["AaBB"]).toBe(5)
            expect(rows[0]["BBAa"]).toBe(6)
            expect(rows[1]["Aa"]).toBe(11)
            expect(rows[1]["BB"]).toBe(22)
            expect(rows[1]["AaAa"]).toBe(33)
            expect(rows[1]["BBBB"]).toBe(44)
            expect(rows[1]["AaBB"]).toBe(55)
            expect(rows[1]["BBAa"]).toBe(66)

            // Number fast-path & bit-exactness against String.toDouble().
            val numberCases = listOf(
                "-0",
                "-0.0",
                "0.1",
                "1e22",
                "1e23",
                "123456789012345678901",
                "9007199254740993",
                "1.7976931348623157e308",
                "5e-324",
                "0.0000000000000000000123",
                "1.00000000000000000000",
                "-2147483648",
                "2147483647",
                "2147483648",
                "-2147483649"
            )
            for (raw in numberCases) {
                val expectedDouble = raw.toDouble()
                val parsedVal = DefaultSystemJsRuntime.jsonParse(raw, null)
                expect((parsedVal as Number).toDouble().toRawBits()).toBe(expectedDouble.toRawBits())
            }
            expect(DefaultSystemJsRuntime.jsonParse("2147483648", null) is Double).toBe(true)
            expect(DefaultSystemJsRuntime.jsonParse("-2147483649", null) is Double).toBe(true)
            expect(DefaultSystemJsRuntime.jsonParse("9007199254740991", null) is Double).toBe(true)

            // SyntaxError verification across JSON.parse and exact position on SystemJsonParser.
            val exactErrors = listOf(
                "" to 0,
                "   " to 3,
                "123 456" to 4,
                "123\u0100" to 3,
                "{1:2}" to 1,
                "{\"a\":1,}" to 7,
                "{\"a\" 1}" to 5,
                "{\"a\":1 " to 7,
                "{\"a\":1 2}" to 7,
                "[1 " to 3,
                "[1 2]" to 3,
                "\"abc\\" to 5,
                "\"\\x\"" to 2,
                "\"a\nb\"" to 2,
                "\"unterminated" to 13,
                "\"\\u12\"" to 3,
                "\"\\u12G4\"" to 5,
                "tru" to 0,
                "falsx" to 0,
                "nulx" to 0,
                "-" to 1,
                "01" to 1,
                "-a" to 1,
                "1." to 2,
                "1e" to 2,
                "1e+" to 3,
                "?" to 0,
                "\u0100" to 0,
                "undefined" to 0
            )
            for ((input, expectedPos) in exactErrors) {
                var thrown: SyntaxError? = null
                try {
                    JSON.parse(input)
                } catch (ex: SyntaxError) {
                    thrown = ex
                }
                expect(thrown).toBeNotNull()
                expect(thrown is JsError).toBe(true)
                expect(thrown is KNodeException).toBe(true)

                var sysThrown: SyntaxError? = null
                try {
                    DefaultSystemJsRuntime.jsonParse(input, null)
                } catch (ex: SyntaxError) {
                    sysThrown = ex
                }
                expect(sysThrown).toBeNotNull()
                expect(sysThrown!!.message.contains("at position $expectedPos")).toBe(true)
            }

            KNodeModuleRegistry.clear()
            JSON.stringify(mapOf("ok" to true))
            JSON.parse("""{"ok":true}""")
            for (id in KNodeModuleId.entries) {
                expect(KNodeModuleRegistry.isLoaded(id)).toBe(false)
            }
        }
    }
}
