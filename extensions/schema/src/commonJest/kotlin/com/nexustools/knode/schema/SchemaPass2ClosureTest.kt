package com.nexustools.knode.schema

import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.expect
import com.nexustools.knode.jest.dsl.jestSuite
import com.nexustools.knode.schema.dsl.objectSchema

private class TooShortColorStub

private class TooShortColorConverter : SchemaColorConverter {
    override fun canConvert(value: Any): Boolean = value is TooShortColorStub
    override fun toRgbaComponents(value: Any): IntArray? = intArrayOf(1, 2, 3) // length < 4 branch
    override fun fromRgbaComponents(r: Int, g: Int, b: Int, a: Int): Any = TooShortColorStub()
}

@JestSuite
val schemaPass2ClosureSuite = jestSuite("Schema Pass 2 Closure") {

    it("covers SchemaJsonCodec description/metadata branches, JsonReader tokens, and draft-07 edge decoding") {
        val richSchema = objectSchema(
            id = "rich_meta",
            title = "",
            description = "Root schema description",
            version = 3
        ) {
            section("sec1", title = "Sec 1", description = "Sec desc", icon = "star")
            preset("pr1", label = "Preset", description = "Preset desc", values = mapOf("flag01" to true))
            booleanField(
                key = "flag01",
                label = "Flag 01",
                description = "Zero one boolean",
                widgetHint = SchemaWidgetHint.SELECT_ZERO_ONE,
                wireZeroOneStrings = true,
                placeholder = "Pick",
                sectionId = "sec1",
                fullWidth = true,
                legacyKeys = listOf("old_flag01")
            )
            intField("unboundedInt", description = "No bounds int")
            intField("minOnlyInt", min = 5)
            intField("maxOnlyInt", max = 10)
            floatField("unboundedDbl", defaultValue = 0f, description = "No bounds dbl", step = 0.0, precision = 3, unit = "Hz", quickChips = listOf(1.0f, 2.5f))
            doubleField("minOnlyDbl", min = -1.5)
            doubleField("maxOnlyDbl", max = 9.5)
            stringField("multilineTxt", description = "Multi", multiline = true, placeholder = "Enter text", fullWidth = true)
            selectField("dynSelect", description = "No default", staticOptions = listOf(SchemaOption("a", "Alpha"), SchemaOption("b", "Beta")), defaultValue = null)
            orderedMultiSelectField("multiPlain", defaultValue = listOf("m1"), staticOptions = listOf(SchemaOption("m1", "M1")), allowDuplicates = true, serializeAsJsonString = false)
            polymorphicRowListField("rowsPlain", defaultValue = listOf(listOf("v1")), serializeAsJsonString = true) {
                variant("only", "Only") { stringField("x") }
            }
            objectListField("objPlain", defaultValue = listOf(mapOf("sub" to "hello")), serializeAsJsonString = false) {
                stringField("sub", description = "Sub desc")
            }
            group("grpPlain", description = "Group desc", sectionId = "sec1") {
                intField("nested", description = "Nested desc")
            }
            indexedGroup("idxPlain", description = "Idx desc", count = 2, indexLabelPrefix = "Slot", serializeAsJsonString = false, sectionId = "sec1") {
                intField("slotVal", defaultValue = 4)
            }
        }

        val jsonSchema = SchemaJsonCodec.toJsonSchema(richSchema, includeUiMetadata = true, pretty = true)
        val decodedRich = SchemaJsonCodec.fromJsonSchema(jsonSchema)
        expect(decodedRich.id).toBe("rich_meta")
        expect(decodedRich.description).toBe("Root schema description")
        expect((decodedRich.fieldsByKey["flag01"] as BooleanFieldSpec).wireZeroOneStrings).toBe(true)
        expect((decodedRich.fieldsByKey["unboundedDbl"] as DoubleFieldSpec).unit).toBe("Hz")
        expect((decodedRich.fieldsByKey["multilineTxt"] as StringFieldSpec).multiline).toBe(true)
        expect((decodedRich.nodesByKey["idxPlain"] as SchemaIndexedGroupSpec).indexLabelPrefix).toBe("Slot")

        // Fallback & edge JSON Schema maps
        val minimal = SchemaJsonCodec.fromJsonSchema("{}")
        expect(minimal.id).toBe("schema")
        val unionTypeSchema = SchemaJsonCodec.fromJsonSchema(
            """
            {
              "title": "Compat",
              "properties": {
                "nullableStr": { "type": ["string", "null"], "x-genericui-widget": "UNKNOWN_HINT" },
                "badBezier": { "type": "array", "items": { "type": "number" }, "minItems": 4, "maxItems": 4, "default": [0.1] },
                "kindBezier": { "x-genericui-kind": "cubicBezier", "default": [0.1, 0.2] },
                "emptyArr": { "type": "array" },
                "plainArr": { "type": "array", "items": { "type": "string" } }
              }
            }
            """.trimIndent()
        )
        expect(unionTypeSchema.fieldsByKey["nullableStr"] is StringFieldSpec).toBe(true)
        expect((unionTypeSchema.fieldsByKey["badBezier"] as CubicBezierFieldSpec).defaultValue).toEqual(listOf(0.25f, 0.1f, 0.25f, 1.0f))
        expect((unionTypeSchema.fieldsByKey["kindBezier"] as CubicBezierFieldSpec).defaultValue).toEqual(listOf(0.25f, 0.1f, 0.25f, 1.0f))
        expect(unionTypeSchema.fieldsByKey["plainArr"] is OrderedMultiSelectFieldSpec).toBe(true)

        // SchemaJsonCodec non-map/non-list fallbacks & JsonReader number/escape branches
        expect(SchemaJsonCodec.parseJsonObject("[1, 2]")).toEqual(emptyMap<String, Any?>())
        expect(SchemaJsonCodec.parseJsonArray("{\"a\":1}")).toEqual(emptyList<Any?>())
        expect(SchemaJsonCodec.parseJson("  ")).toBeNull()
        val parsedComplex = SchemaJsonCodec.parseJsonObject("""{"big":9000000000,"neg":-12,"posExp":1.5e+2,"esc":"a\x"}""")
        expect(parsedComplex["big"]).toBe(9000000000L)
        expect(parsedComplex["neg"]).toBe(-12)
        expect(parsedComplex["posExp"]).toBe(150.0)
        expect(parsedComplex["esc"]).toBe("ax")
        expect { SchemaJsonCodec.parseJson("   ") }.not.toThrow()
        expect { SchemaJsonCodec.parseJson("fals") }.toThrow()
        expect { SchemaJsonCodec.parseJson("{ \"a\" : 1 ") }.toThrow()
        expect { SchemaJsonCodec.parseJson("\"abc\\") }.toThrow()
        expect { SchemaJsonCodec.parseJson("\"\\u12\"") }.toThrow()

        // Default values with serializeAsJsonString = false vs true + preserveUnknownKeys = false
        val defs = richSchema.resolveDefaults()
        expect(defs["multiPlain"]).toEqual(listOf("m1"))
        expect(defs["rowsPlain"]).toBe("[[\"v1\"]]")
        expect(defs["objPlain"]).toEqual(listOf(mapOf("sub" to "hello")))
        expect(defs["idxPlain"]).toEqual(listOf(mapOf("slotVal" to 4), mapOf("slotVal" to 4)))

        val stripped = SchemaValueCodec.coerceObjectValues(richSchema, mapOf("extra_dropped" to 123), preserveUnknownKeys = false)
        expect("extra_dropped" in stripped).toBe(false)

        // Value coercion branches for minOnly / maxOnly / unbounded / different array/collection types
        val coercedEdge = SchemaValueCodec.coerceObjectValues(
            richSchema,
            mapOf(
                "unboundedInt" to "42",
                "minOnlyInt" to 1,
                "maxOnlyInt" to 99,
                "unboundedDbl" to "not-a-num",
                "minOnlyDbl" to -10.0,
                "maxOnlyDbl" to 50.0,
                "multiPlain" to setOf("s1", "s2"),
                "idxPlain" to ""
            )
        )
        expect(coercedEdge["unboundedInt"]).toBe(42)
        expect(coercedEdge["minOnlyInt"]).toBe(5)
        expect(coercedEdge["maxOnlyInt"]).toBe(10)
        expect(coercedEdge["minOnlyDbl"]).toBe(-1.5)
        expect(coercedEdge["maxOnlyDbl"]).toBe(9.5)
        expect(coercedEdge["multiPlain"]).toEqual(listOf("s1", "s2"))

        // Short external color array & null checks
        SchemaValueCodec.registerExternalColorConverter(TooShortColorConverter())
        try {
            expect(SchemaValueCodec.tryExternalColorToRgba(null)).toBeNull()
            expect(SchemaValueCodec.tryExternalColorToHex(TooShortColorStub())).toBeNull()
        } finally {
            SchemaValueCodec.clearExternalColorConverter()
        }

        // parseListOrJson edge arrays & CompoundNumberFieldSpec fallback inputs
        val compScalar = CompoundNumberFieldSpec("c", unitLabels = listOf("A", "B"), min = 0.0, max = 10.0)
        expect(SchemaValueCodec.coerceCompoundValue(compScalar, "not-a-num")).toBe(0.0)
        expect(SchemaValueCodec.coerceCompoundValue(compScalar, Any())).toBe(0.0)
        val compTuple = CompoundNumberFieldSpec("ct", unitLabels = listOf("x", "y"), tupleMode = true, defaultValue = listOf(1.0, 2.0))
        expect(SchemaValueCodec.coerceCompoundValue(compTuple, listOf("bad", 9.0))).toEqual(listOf(0.0, 9.0))
        expect(SchemaValueCodec.coerceCompoundValue(compTuple, listOf(Any(), 9.0))).toEqual(listOf(1.0, 9.0))
        expect(SchemaValueCodec.coerceValue(OrderedMultiSelectFieldSpec("ms"), floatArrayOf(1.5f, 2.5f))).toEqual(listOf("1.5", "2.5"))
        expect(SchemaValueCodec.coerceValue(OrderedMultiSelectFieldSpec("ms"), intArrayOf(3, 4))).toEqual(listOf("3", "4"))
        expect { SchemaValueCodec.coerceValue(OrderedMultiSelectFieldSpec("ms"), "[bad-json") }.toThrow(IllegalStateException::class)
        expect(SchemaValueCodec.coerceValue(OrderedMultiSelectFieldSpec("ms"), "[\"x\",\"y\"]")).toEqual(listOf("x", "y"))
        expect(SchemaValueCodec.coerceValue(OrderedMultiSelectFieldSpec("ms"), 999)).toEqual(emptyList<String>())
    }
}
