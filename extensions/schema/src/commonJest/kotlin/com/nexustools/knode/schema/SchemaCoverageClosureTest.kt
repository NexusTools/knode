package com.nexustools.knode.schema

import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.expect
import com.nexustools.knode.jest.dsl.jestSuite
import com.nexustools.knode.schema.dsl.buildObjectSchema
import com.nexustools.knode.schema.dsl.objectSchema
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob

private enum class SampleSchemaEnum { ALPHA, BETA }

private class StubExternalColor(val r: Int, val g: Int, val b: Int, val a: Int = 255)

private class StubExternalColorConverter : SchemaColorConverter {
    override fun canConvert(value: Any): Boolean = value is StubExternalColor

    override fun toRgbaComponents(value: Any): IntArray? = (value as? StubExternalColor)?.let {
        intArrayOf(it.r, it.g, it.b, it.a)
    }

    override fun fromRgbaComponents(r: Int, g: Int, b: Int, a: Int): Any =
        StubExternalColor(r, g, b, a)
}

@JestSuite
val schemaCoverageClosureSuite = jestSuite("Schema Coverage Closure") {

    it("covers SchemaColorUtil hex, rgb/rgba, hsl/hsla, named, and fallback parsing") {
        expect(SchemaColorUtil.parseCssOrHex("")).toBeNull()
        expect(SchemaColorUtil.parseCssOrHex("   !important  ")).toBeNull()
        expect(SchemaColorUtil.parseCssOrHex("RED !important")!!.toList()).toEqual(listOf(255, 0, 0, 255))
        expect(SchemaColorUtil.parseCssOrHex("grey")!!.toList()).toEqual(listOf(128, 128, 128, 255))
        expect(SchemaColorUtil.parseCssOrHex("transparent")!!.toList()).toEqual(listOf(0, 0, 0, 0))

        // Hex lengths 3, 4, 6, 8, and invalid
        expect(SchemaColorUtil.parseCssOrHex("#f0a")!!.toList()).toEqual(listOf(255, 0, 170, 255))
        expect(SchemaColorUtil.parseCssOrHex("#f0a8")!!.toList()).toEqual(listOf(255, 0, 170, 136))
        expect(SchemaColorUtil.parseCssOrHex("#123456")!!.toList()).toEqual(listOf(18, 52, 86, 255))
        expect(SchemaColorUtil.parseCssOrHex("#12345680")!!.toList()).toEqual(listOf(18, 52, 86, 128))
        expect(SchemaColorUtil.parseCssOrHex("#12345")).toBeNull()
        expect(SchemaColorUtil.parseCssOrHex("#zz0000")).toBeNull()
        expect(SchemaColorUtil.parseCssOrHex("notacolor")).toBeNull()

        // RGB/RGBA comma, space-slash, percentage, and >1 alpha
        expect(SchemaColorUtil.parseCssOrHex("rgb(10, 20, 30)")!!.toList()).toEqual(listOf(10, 20, 30, 255))
        expect(SchemaColorUtil.parseCssOrHex("rgba(10, 20, 30, 0.5)")!!.toList()).toEqual(listOf(10, 20, 30, 128))
        expect(SchemaColorUtil.parseCssOrHex("rgba(10, 20, 30, 128)")!!.toList()).toEqual(listOf(10, 20, 30, 128))
        expect(SchemaColorUtil.parseCssOrHex("rgb(100% 0% 50% / 50%)")!!.toList()).toEqual(listOf(255, 0, 128, 128))
        expect(SchemaColorUtil.parseCssOrHex("rgb(1, 2)")).toBeNull()
        expect(SchemaColorUtil.parseCssOrHex("rgb(1 2 3 4)")).toBeNull()
        expect(SchemaColorUtil.parseCssOrHex("rgb(bad, 0, 0)")).toBeNull()

        // HSL/HSLA angles, saturation=0, lightness branches, negative hue
        expect(SchemaColorUtil.parseCssOrHex("hsl(0deg, 100%, 50%)")!!.toList()).toEqual(listOf(255, 0, 0, 255))
        expect(SchemaColorUtil.parseCssOrHex("hsla(0.5turn, 100%, 50%, 0.5)")!!.toList()).toEqual(listOf(0, 255, 255, 128))
        expect(SchemaColorUtil.parseCssOrHex("hsl(200grad, 0%, 50%)")!!.toList()).toEqual(listOf(128, 128, 128, 255))
        expect(SchemaColorUtil.parseCssOrHex("hsl(3.14159rad, 50%, 20%)") != null).toBe(true)
        expect(SchemaColorUtil.parseCssOrHex("hsl(-60, 100%, 75%)")!!.toList()).toEqual(listOf(255, 128, 255, 255))
        expect(SchemaColorUtil.parseCssOrHex("hsl(bad, 50%, 50%)")).toBeNull()

        // parseCssOrHexOrDefault + toHex
        expect(SchemaColorUtil.parseCssOrHexOrDefault("purple").toList()).toEqual(listOf(128, 0, 128, 255))
        expect(SchemaColorUtil.parseCssOrHexOrDefault("00ff00").toList()).toEqual(listOf(0, 255, 0, 255))
        expect(SchemaColorUtil.parseCssOrHexOrDefault("bogus").toList()).toEqual(listOf(0, 0, 0, 255))
        expect(SchemaColorUtil.toHex(255, 0, 128, 255, includeAlpha = false)).toBe("#ff0080")
        expect(SchemaColorUtil.toHex(255, 0, 128, 64, includeAlpha = true)).toBe("#ff008040")
    }

    it("covers SchemaLabelUtil, DoubleFieldSpec, and CompoundNumberFieldSpec math") {
        expect(SchemaLabelUtil.formatKeyAsLabel("")).toBe("")
        expect(SchemaLabelUtil.formatKeyAsLabel("___")).toBe("")
        expect(SchemaLabelUtil.formatKeyAsLabel("xmlHTTPParser_v2_name.test-ok"))
            .toBe("Xml HTTP Parser V2 Name Test Ok")
        expect(SchemaLabelUtil.resolveLabel("Explicit", "k", { "Translated:$it" })).toBe("Explicit")
        expect(SchemaLabelUtil.resolveLabel("", "my_key", { "Translated:$it" })).toBe("Translated:my_key")
        expect(SchemaLabelUtil.resolveNodeLabel(StringFieldSpec(key = "firstName"), null)).toBe("First Name")

        val angleSpec = DoubleFieldSpec(
            key = "angle",
            defaultValue = 12.5,
            precision = 2,
            widgetHint = SchemaWidgetHint.ANGLE
        )
        expect(angleSpec.effectiveUnit()).toBe("°")
        expect(angleSpec.formatNumber(12.5)).toBe("12.50")
        expect(DoubleFieldSpec.formatDouble(-0.0, 0)).toBe("0")
        expect(DoubleFieldSpec.formatDouble(-1.25, 2)).toBe("-1.25")
        expect(DoubleFieldSpec.formatDouble(Double.NaN)).toBe("NaN")
        expect(DoubleFieldSpec.formatDouble(42.0)).toBe("42")
        expect(DoubleFieldSpec(key = "pct", widgetHint = SchemaWidgetHint.PERCENT).effectiveUnit()).toBe("%")
        expect(DoubleFieldSpec(key = "custom", unit = "ms", widgetHint = SchemaWidgetHint.ANGLE).effectiveUnit()).toBe("ms")
        expect(DoubleFieldSpec(key = "plain").effectiveUnit()).toBeNull()

        val gsc = CompoundNumberFieldSpec(
            key = "currency",
            unitLabels = listOf("G", "S", "C"),
            radices = listOf(100.0, 100.0),
            min = -10.0,
            max = 100.0
        )
        expect(gsc.effectiveDivisors()).toEqual(listOf(1.0, 100.0, 10000.0))
        expect(gsc.decompose(1.2345)).toEqual(listOf(1.0, 23.0, 45.0))
        expect(gsc.decompose(-1.5)).toEqual(listOf(-1.0, -50.0, 0.0))
        expect(gsc.compose(listOf(1.0, 23.0, 45.0))).toBe(1.2345)
        expect(gsc.compose(listOf(500.0, 0.0, 0.0))).toBe(100.0)
        expect(gsc.compose(listOf(-500.0, 0.0, 0.0))).toBe(-10.0)

        val defaultDiv = CompoundNumberFieldSpec(key = "d", unitLabels = listOf("a", "b"), radixStep = 12.0, min = 0.0)
        expect(defaultDiv.effectiveDivisors()).toEqual(listOf(1.0, 12.0))
        expect(defaultDiv.compose(listOf(-5.0, 0.0))).toBe(0.0)

        val explicitDiv = CompoundNumberFieldSpec(
            key = "e",
            unitLabels = listOf("m", "cm"),
            radices = listOf(1.0, 100.0),
            max = 50.0
        )
        expect(explicitDiv.effectiveDivisors()).toEqual(listOf(1.0, 100.0))
        expect(explicitDiv.compose(listOf(99.0, 0.0))).toBe(50.0)

        val tupleSpec = CompoundNumberFieldSpec(
            key = "vec",
            unitLabels = listOf("x", "y"),
            tupleMode = true
        )
        expect(tupleSpec.decompose(3.5)).toEqual(listOf(3.5, 0.0))
        expect(tupleSpec.compose(listOf(4.5, 9.0))).toBe(4.5)
        expect(tupleSpec.compose(emptyList())).toBe(0.0)
    }

    it("covers all DSL builders, SchemaValueCodec coercion, external colors, toWireString, and valuesEqual") {
        val extConverter = StubExternalColorConverter()
        SchemaValueCodec.registerExternalColorConverter(extConverter)
        expect(SchemaValueCodec.externalColorConverter() === extConverter).toBe(true)

        try {
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            val fullSchema = buildObjectSchema("full_cov", title = "Full Coverage", version = 2) {
                section("main", title = "Main", description = "Main desc", icon = "gear")
                preset("p1", label = "Preset 1", description = "Desc", values = mapOf("flag" to true))
                separator("sep1", label = "Section Break", showLine = true, sectionId = "main")
                booleanField("flag", wireZeroOneStrings = true, sectionId = "main", legacyKeys = listOf("old_flag"))
                intField("intVal", min = 0, max = 100, step = 5, unit = "px", quickChips = listOf(10, 50))
                longField("longVal", defaultValue = 9_000_000_000L, min = 1, max = null)
                doubleField("dblVal", defaultValue = 1.5, min = null, max = 10.0, precision = 2)
                floatField("fltVal", defaultValue = 0.25f, min = 0.0f, max = 1.0f, precision = 2)
                compoundNumberField("gsc", unitLabels = listOf("G", "S", "C"), radices = listOf(100.0, 100.0), min = 0.0, max = 999.0)
                compoundNumberField("vec2", unitLabels = listOf("x", "y"), tupleMode = true, defaultValue = listOf(1.0, 2.0))
                stringField("secret", secret = true, maxLength = 16, suggestions = listOf("abc"), required = true)
                colorField("tint", defaultValue = "#112233", allowAlpha = true, returnExternalColorValue = true, quickChips = listOf("#ff0000"))
                colorField("opaqueTint", defaultValue = "#445566", allowAlpha = false, returnExternalColorValue = false)
                selectField(
                    key = "mode",
                    defaultValue = "a",
                    staticOptions = listOf(SchemaOption("a", "A"), SchemaOption("b", "B")),
                    searchable = true,
                    allowUnlistedSavedValue = true,
                    prependNullOption = SchemaOption("", "None")
                )
                orderedMultiSelectField(
                    key = "tags",
                    defaultValue = listOf("x"),
                    staticOptions = listOf(SchemaOption("x", "X"), SchemaOption("y", "Y")),
                    allowDuplicates = false,
                    maxItems = 2,
                    serializeAsJsonString = true
                )
                polymorphicRowListField(
                    key = "rows",
                    defaultValue = listOf(listOf("r1", "v1")),
                    maxRows = 2,
                    serializeAsJsonString = false
                ) {
                    variant("kv", label = "KV") {
                        stringField("k")
                        stringField("v")
                    }
                    variant("manual", "Manual", listOf(StringFieldSpec(key = "col1")))
                }
                cubicBezierField("ease", defaultValue = listOf(0.25f, 0.1f, 0.25f, 1.0f))
                objectListField("items", maxItems = 2, serializeAsJsonString = true) {
                    stringField("title", required = true)
                }
                customField("cust", rendererId = "custom.widget", defaultValue = "raw")
                group("grp", label = "Nested Group") {
                    intField("subInt", min = 5)
                }
                asyncGroup("asyncSync", label = "Async Sync") {
                    SchemaAsyncResult.resolved(listOf(StringFieldSpec("dyn")))
                }
                asyncGroup("asyncSusp", label = "Async Susp", scope = scope) {
                    listOf(StringFieldSpec("dynSusp"))
                }
                indexedGroup("levels", label = "Levels", count = 2, serializeAsJsonString = true) {
                    intField("power", defaultValue = 1)
                }
                reactiveRule(
                    targetPath = "mode",
                    targetConstraint = SchemaConstraintTarget.OPTIONS,
                    sourcePaths = listOf("flag"),
                    syncEvaluator = { _ -> listOf(SchemaOption("a", "A")) }
                )
            }

            expect(fullSchema.nodesByKey["grp"] != null).toBe(true)
            expect(fullSchema.fieldsByKey["subInt"] != null).toBe(true)
            expect(fullSchema.fieldsByKey["missing"]).toBeNull()
            expect(fullSchema.fieldsByKey.values.any { it.key == "subInt" }).toBe(true)

            val extHex = SchemaValueCodec.tryExternalColorToHex(StubExternalColor(1, 2, 3, 128))
            expect(extHex).toBe("#01020380")
            expect(SchemaValueCodec.tryExternalColorToHex("not-ext")).toBeNull()
            expect(SchemaValueCodec.parseColorComponents(12345)).toBeNull()

            // Defaults & coercion across all field types and legacy keys
            val defaults = fullSchema.resolveDefaults()
            expect(defaults["longVal"]).toBe(9_000_000_000L)
            expect(defaults["fltVal"]).toBe(0.25f)
            expect(defaults["tags"]).toBe("[\"x\"]")
            expect(defaults["cust"]).toBe("raw")

            val coerced = SchemaValueCodec.coerceObjectValues(
                fullSchema,
                mapOf(
                    "old_flag" to "yes",
                    "intVal" to "150.7",
                    "longVal" to "bad",
                    "dblVal" to "20.0",
                    "fltVal" to true,
                    "gsc" to "[1, 50, 25]",
                    "vec2" to listOf("3.5", 4),
                    "tint" to "rgba(10, 20, 30, 0.5)",
                    "opaqueTint" to "#11223344",
                    "tags" to "y, y, x, z",
                    "rows" to listOf(arrayOf("k", "1"), "[\"k\",\"2\"]", 999, listOf("ignored")),
                    "ease" to doubleArrayOf(1.5, -0.5, -0.2, 2.0),
                    "items" to listOf(mapOf("title" to "A"), mapOf("title" to "B"), mapOf("title" to "C")),
                    "grp" to "{\"subInt\": 2}",
                    "asyncSync" to mapOf("dyn" to "ok"),
                    "levels" to listOf(mapOf("power" to 9)),
                    "unknownExtra" to 77
                ),
                preserveUnknownKeys = true
            )
            expect(coerced["flag"]).toBe(true)
            expect(coerced["intVal"]).toBe(100)
            expect(coerced["longVal"]).toBe(9_000_000_000L)
            expect(coerced["dblVal"]).toBe(10.0)
            expect(coerced["fltVal"]).toBe(1.0f)
            expect(coerced["gsc"]).toBe(1.5025)
            expect(coerced["vec2"]).toEqual(listOf(3.5, 4.0))
            expect(coerced["tint"] is StubExternalColor).toBe(true)
            expect(coerced["opaqueTint"]).toBe("#112233")
            expect(coerced["tags"]).toBe("[\"y\",\"x\"]")
            expect((coerced["rows"] as List<*>).size).toBe(2)
            expect(coerced["ease"]).toEqual(listOf(1.0f, -0.5f, 0.0f, 2.0f))
            expect(coerced["unknownExtra"]).toBe(77)

            // Coercion helpers edge cases
            expect(SchemaValueCodec.coerceBoolean("off", true)).toBe(false)
            expect(SchemaValueCodec.coerceBoolean("on", false)).toBe(true)
            expect(SchemaValueCodec.coerceBoolean("weird", true)).toBe(true)
            expect(SchemaValueCodec.coerceBoolean(0, true)).toBe(false)
            expect(SchemaValueCodec.coerceBoolean(Any(), true)).toBe(true)
            expect(SchemaValueCodec.coerceToMap("not json")).toEqual(emptyMap<String, Any?>())
            expect(SchemaValueCodec.coerceToMap(42)).toEqual(emptyMap<String, Any?>())

            // toWireString across every node type
            expect(SchemaValueCodec.toWireString(fullSchema.fieldsByKey["flag"], true)).toBe("1")
            expect(SchemaValueCodec.toWireString(BooleanFieldSpec("b"), "true")).toBe("true")
            expect(SchemaValueCodec.toWireString(fullSchema.fieldsByKey["intVal"], 42)).toBe("42")
            expect(SchemaValueCodec.toWireString(fullSchema.fieldsByKey["dblVal"], 3.1)).toBe("3.10")
            expect(SchemaValueCodec.toWireString(fullSchema.fieldsByKey["gsc"], 1.25)).toBe("1.25")
            expect(SchemaValueCodec.toWireString(fullSchema.fieldsByKey["vec2"], listOf(1.0, 2.0))).toBe("[1,2]")
            expect(SchemaValueCodec.toWireString(fullSchema.fieldsByKey["tint"], StubExternalColor(255, 0, 0, 128)))
                .toBe("#ff000080")
            expect(SchemaValueCodec.toWireString(fullSchema.fieldsByKey["tint"], "#ff0000")).toBe("#ff0000")
            expect(SchemaValueCodec.toWireString(fullSchema.fieldsByKey["tags"], listOf("a", "b"))).toBe("[\"a\",\"b\"]")
            expect(SchemaValueCodec.toWireString(fullSchema.nodesByKey["grp"], mapOf("a" to 1))).toBe("{\"a\":1}")
            expect(SchemaValueCodec.toWireString(null, StubExternalColor(0, 255, 0, 255))).toBe("#00ff00")
            expect(SchemaValueCodec.toWireString(null, listOf(1, 2))).toBe("[1,2]")
            expect(SchemaValueCodec.toWireString(null, null)).toBe("")

            // valuesEqual branches
            expect(SchemaValueCodec.valuesEqual(StringFieldSpec("s"), null, "")).toBe(true)
            expect(SchemaValueCodec.valuesEqual(IntFieldSpec("i"), null, 1)).toBe(false)
            expect(SchemaValueCodec.valuesEqual(BooleanFieldSpec("b"), "yes", 1)).toBe(true)
            expect(SchemaValueCodec.valuesEqual(DoubleFieldSpec("d", isFloat = true), 1.0f, 1.0000001f)).toBe(true)
            expect(SchemaValueCodec.valuesEqual(ColorFieldSpec("c"), "red", "#ff0000")).toBe(true)
            expect(SchemaValueCodec.valuesEqual(ColorFieldSpec("c"), "bogus", "BOGUS")).toBe(true)
            expect(SchemaValueCodec.valuesEqual(null, mapOf("a" to 1.0), mapOf("a" to 1))).toBe(true)
            expect(SchemaValueCodec.valuesEqual(null, mapOf("a" to 1), mapOf("a" to 1, "b" to 2))).toBe(false)
            expect(SchemaValueCodec.valuesEqual(null, listOf(1, 2), listOf(1))).toBe(false)
            expect(
                SchemaValueCodec.valuesEqual(
                    fullSchema.fieldsByKey["tags"],
                    "x,y",
                    listOf("x", "y")
                )
            ).toBe(true)
            expect(
                SchemaValueCodec.valuesEqual(
                    fullSchema.fieldsByKey["rows"],
                    listOf(listOf("a", "b")),
                    "[[\"a\",\"b\"]]"
                )
            ).toBe(true)
            expect(
                SchemaValueCodec.valuesEqual(
                    fullSchema.fieldsByKey["ease"],
                    listOf(0.25f, 0.1f, 0.25f, 1.0f),
                    "[0.25,0.1,0.25,1.0]"
                )
            ).toBe(true)
            expect(
                SchemaValueCodec.valuesEqual(
                    fullSchema.nodesByKey["levels"],
                    listOf(mapOf("power" to 1), mapOf("power" to 2)),
                    "[{\"power\":1},{\"power\":2}]"
                )
            ).toBe(true)

            // ObjectSchema validation across nested group, indexed group, and objectList
            val asyncNode = fullSchema.nodesByKey["asyncSync"] as SchemaAsyncGroupSpec
            expect(asyncNode.loader().getOrNull()?.size).toBe(1)
            val quickSchema = objectSchema("quick_id") {
                stringField("q")
            }
            expect(quickSchema.id).toBe("quick_id")

            val invalidRes = fullSchema.validateValues(
                mapOf(
                    "secret" to "",
                    "items" to listOf(mapOf("title" to "")),
                    "levels" to listOf(mapOf("power" to 1), mapOf("power" to 2))
                )
            )
            expect(invalidRes.isValid).toBe(false)
            expect(invalidRes.allErrors.isNotEmpty()).toBe(true)

            val validRes = fullSchema.validateValues(
                mapOf(
                    "secret" to "token",
                    "items" to listOf(mapOf("title" to "Valid Item"))
                )
            )
            expect(validRes.isValid).toBe(true)

            // SchemaJsonCodec roundtrip for ALL field types, pretty printing, escapes, and error paths
            val jsonSchemaStr = SchemaJsonCodec.toJsonSchema(fullSchema, includeUiMetadata = true, pretty = true)
            val parsedSchema = SchemaJsonCodec.fromJsonSchema(jsonSchemaStr)
            expect(parsedSchema.id).toBe("full_cov")
            expect(parsedSchema.version).toBe(2)
            expect(parsedSchema.sections.size).toBe(1)
            expect(parsedSchema.presets.size).toBe(1)
            expect(parsedSchema.fieldsByKey["gsc"] is CompoundNumberFieldSpec).toBe(true)
            expect(parsedSchema.fieldsByKey["vec2"] is CompoundNumberFieldSpec).toBe(true)
            expect(parsedSchema.fieldsByKey["ease"] is CubicBezierFieldSpec).toBe(true)
            expect(parsedSchema.fieldsByKey["items"] is ObjectListFieldSpec).toBe(true)
            expect(parsedSchema.fieldsByKey["rows"] is PolymorphicRowListFieldSpec).toBe(true)
            expect(parsedSchema.fieldsByKey["cust"] is CustomFieldSpec).toBe(true)
            expect(parsedSchema.nodesByKey["levels"] is SchemaIndexedGroupSpec).toBe(true)

            val plainJsonSchema = SchemaJsonCodec.toJsonSchema(fullSchema, includeUiMetadata = false, pretty = false)
            expect(plainJsonSchema.contains("x-genericui-id")).toBe(false)

            val prettyValuesJson = SchemaJsonCodec.toJson(
                mapOf(
                    "enum" to SampleSchemaEnum.ALPHA,
                    "nan" to Double.NaN,
                    "inf" to Float.POSITIVE_INFINITY,
                    "sci" to 1.5e2,
                    "esc" to "line1\n\r\t\b\u000C\\\"\u0001",
                    "arr" to arrayOf(1, 2),
                    "ext" to StubExternalColor(1, 2, 3, 255),
                    "emptyMap" to emptyMap<String, Any?>(),
                    "emptyList" to emptyList<Any?>()
                ),
                pretty = true
            )
            val reparsed = SchemaJsonCodec.parseJsonObject(prettyValuesJson)
            expect(reparsed["enum"]).toBe("ALPHA")
            expect(reparsed["nan"]).toBeNull()
            expect(reparsed["ext"]).toBe("#010203")
            expect(SchemaJsonCodec.parseJson("")).toBeNull()
            expect(SchemaJsonCodec.parseJson("[\"\\u0041\\/\"]")).toEqual(listOf("A/"))
            expect(SchemaJsonCodec.parseJsonArray("[1, 2, -3.5e1, true, false, null]")).toEqual(
                listOf(1, 2, -35.0, true, false, null)
            )
            expect { SchemaJsonCodec.parseJson("{bad}") }.toThrow()
            expect { SchemaJsonCodec.parseJson("{\"a\" 1}") }.toThrow()
            expect { SchemaJsonCodec.parseJson("{\"a\":1") }.toThrow()
            expect { SchemaJsonCodec.parseJson("[1,") }.toThrow()
            expect { SchemaJsonCodec.parseJson("\"unterminated") }.toThrow()
            expect { SchemaJsonCodec.parseJson("tru") }.toThrow()
            expect { SchemaJsonCodec.parseJson("nul") }.toThrow()
        } finally {
            SchemaValueCodec.clearExternalColorConverter()
        }
    }

    it("covers SchemaCondition, SchemaEvalContext, SchemaValidator, SchemaOptionResolver, and SchemaAsyncResult edge paths") {
        val grandParent = SchemaEvalContext(
            values = mapOf(
                "rootName" to "R",
                "items" to listOf(mapOf("title" to "first")),
                "emptyMap" to emptyMap<String, Any?>(),
                "nonEmptyMap" to mapOf("k" to "v"),
                "enumVal" to SampleSchemaEnum.BETA,
                "boolStr" to "on",
                "numStr" to "42.5"
            )
        )
        val parent = grandParent.child(mapOf("mid" to "yes"), index = 1)
        val leaf = parent.child(mapOf("local" to 10), index = 2)
        expect(leaf.root() === grandParent).toBe(true)
        expect(leaf.getValue("")).toBeNull()
        expect(leaf.getValue("...")).toBeNull()
        expect(leaf.getValue("..items.0.title")).toBe("first")
        expect(leaf.getValue("..items.bad")).toBeNull()
        expect(leaf.getValue("..nonEmptyMap.missing")).toBeNull()
        expect(leaf.getDouble("..numStr")).toBe(42.5)
        expect(leaf.getDouble(".mid")).toBeNull()
        expect(leaf.getBoolean(".mid")).toBe(true)
        expect(leaf.getBoolean("local")).toBe(true)
        expect(leaf.getBoolean("missing")).toBeNull()

        // SchemaCondition edge branches
        expect(SchemaCondition.valuesMatch(null, "")).toBe(true)
        expect(SchemaCondition.valuesMatch("", null)).toBe(true)
        expect(SchemaCondition.valuesMatch(true, "on")).toBe(true)
        expect(SchemaCondition.valuesMatch("off", false)).toBe(true)
        expect(SchemaCondition.valuesMatch(10, "10.0")).toBe(true)
        expect(SchemaCondition.valuesMatch("10.0", 10)).toBe(true)
        expect(SchemaCondition.valuesMatch(SampleSchemaEnum.BETA, "BETA")).toBe(true)
        expect(SchemaCondition.valuesMatch("ALPHA", SampleSchemaEnum.ALPHA)).toBe(true)
        expect(SchemaCondition.isTruthy(mapOf("k" to 1))).toBe(true)
        expect(SchemaCondition.isTruthy("off")).toBe(false)
        expect(SchemaCondition.isTruthy(listOf(1))).toBe(true)
        expect(SchemaCondition.IsNotBlank("..emptyMap").evaluate(leaf)).toBe(false)
        expect(SchemaCondition.IsNotBlank("..nonEmptyMap").evaluate(leaf)).toBe(true)
        expect(SchemaCondition.IsNotBlank("missing").evaluate(leaf)).toBe(false)
        expect(SchemaCondition.GreaterThan("missing", 0.0).evaluate(leaf)).toBe(false)
        expect(SchemaCondition.LessThan("missing", 0.0).evaluate(leaf)).toBe(false)
        expect(SchemaCondition.Not(SchemaCondition.Equals("local", 1)).referencedPaths()).toEqual(setOf("local"))

        // SchemaValidator edge branches
        expect(SchemaValidator.Required("req!").validate(emptyMap<String, Any?>(), leaf, "F")).toBe("req!")
        expect(SchemaValidator.Required().validate(emptyList<Any?>(), leaf, "F") != null).toBe(true)
        expect(SchemaValidator.NumericRange(min = 1.5, max = 9.5).validate(null, leaf, "N")).toBeNull()
        expect(SchemaValidator.NumericRange(min = 1.5, max = 9.5).validate(1.0, leaf, "N")!!.contains("1.5")).toBe(true)
        expect(SchemaValidator.MaxLength(3, "too long").validate(null, leaf, "S")).toBeNull()
        expect(SchemaValidator.MaxLength(3, "too long").validate("abcd", leaf, "S")).toBe("too long")
        expect(SchemaValidator.MinLength(2, "too short").validate(null, leaf, "S")).toBe("too short")
        expect(SchemaValidator.RegexMatch("^a$").validate(null, leaf, "R")).toBeNull()
        expect(SchemaValidator.RegexMatch("^a$").validate("", leaf, "R")).toBeNull()

        // SchemaOptionResolver edge branches
        val prepended = SchemaOptionResolver.transformAndPrepend(
            rawOptions = listOf(SchemaOption("a", "A")),
            prependNullOption = SchemaOption("", "None"),
            transformer = { opts, _ -> opts + SchemaOption("b", "B") },
            context = leaf
        )
        expect(prepended.map { it.value }).toEqual(listOf("", "a", "b"))
        val noDupPrepend = SchemaOptionResolver.transformAndPrepend(
            rawOptions = listOf(SchemaOption("", "Already")),
            prependNullOption = SchemaOption("", "None"),
            transformer = null,
            context = leaf
        )
        expect(noDupPrepend.size).toBe(1)
        expect(SchemaOptionResolver.coerceOptionsList(null)).toBeNull()
        expect(SchemaOptionResolver.coerceOptionsList("not-a-list")).toBeNull()
        expect(SchemaOptionResolver.coerceOptionsList(arrayOf(123, null to "x", mapOf("label" to "no-val")))!!.size).toBe(1)
        expect(SchemaOptionResolver.coerceFilterMap("not-a-map")).toBeNull()

        // SchemaAsyncResult edge paths
        val pendingRes = SchemaAsyncResult.resolved(10)
        expect(pendingRes.isSettled).toBe(true)
        expect(pendingRes.isSuccess).toBe(true)
        expect(pendingRes.getOrNull()).toBe(10)
        expect(pendingRes.exceptionOrNull()).toBeNull()
        val errRes = SchemaAsyncResult.failed<Int>(IllegalStateException("fail"))
        expect(errRes.isFailure).toBe(true)
        expect(errRes.exceptionOrNull()?.message).toBe("fail")
        var caughtErr = ""
        errRes.map { it + 1 }.onFailure { caughtErr = it.message.orEmpty() }
        expect(caughtErr).toBe("fail")
    }
}
