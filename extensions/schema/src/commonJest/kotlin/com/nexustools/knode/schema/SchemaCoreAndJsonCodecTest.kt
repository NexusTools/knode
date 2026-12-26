package com.nexustools.knode.schema

import com.nexustools.knode.codecs.BinaryValue
import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.JestSuiteNode
import com.nexustools.knode.jest.dsl.jestSuite

private data class SampleCoreModel(
    val title: String = "Init",
    val count: Int = 5
)

private object SampleCoreDescriptor : SchemaDescriptor<SampleCoreModel> {
    override val schema: ObjectSchema = ObjectSchema(
        id = "core_test_model",
        title = "Core Test Model",
        nodes = listOf(
            StringFieldSpec(key = "title", label = "Title", defaultValue = "Init"),
            IntFieldSpec(key = "count", label = "Count", defaultValue = 5, min = 1, max = 100)
        )
    )

    override fun defaultInstance(): SampleCoreModel = SampleCoreModel()
    override fun toValueMap(instance: SampleCoreModel): Map<String, Any?> =
        linkedMapOf("title" to instance.title, "count" to instance.count)
    override fun fromValueMap(values: Map<String, Any?>): SampleCoreModel = SampleCoreModel(
        title = values["title"]?.toString() ?: "Init",
        count = (values["count"] as? Number)?.toInt() ?: 5
    )
    override fun toBinaryValue(instance: SampleCoreModel): BinaryValue =
        SchemaBinaryCodec.toBinaryValue(schema, toValueMap(instance))
    override fun fromBinaryValue(value: BinaryValue): SampleCoreModel =
        fromValueMap(SchemaBinaryCodec.fromBinaryValue(schema, value))
    override fun toJson(instance: SampleCoreModel): String =
        SchemaJsonCodec.encodeValues(schema, toValueMap(instance))
    override fun fromJson(json: String): SampleCoreModel =
        fromValueMap(SchemaJsonCodec.decodeValues(schema, json))
}

private enum class SampleCoreJsonEnum { ALPHA, BETA }

private data class SampleExternalColor(val r: Int, val g: Int, val b: Int, val a: Int = 255)

@JestSuite
val schemaCoreAndJsonCodecSuite: JestSuiteNode = jestSuite("SchemaCoreAndJsonCodecTest") {

    it("SchemaJsonCodec round-trips JSON primitives, escapes, scientific numbers, objects, arrays, and rejects malformed inputs") {
        val extConverter = object : SchemaColorConverter {
            override fun canConvert(value: Any): Boolean = value is SampleExternalColor
            override fun toRgbaComponents(value: Any): IntArray? =
                (value as? SampleExternalColor)?.let { intArrayOf(it.r, it.g, it.b, it.a) }
            override fun fromRgbaComponents(r: Int, g: Int, b: Int, a: Int): Any =
                SampleExternalColor(r, g, b, a)
        }
        SchemaValueCodec.registerExternalColorConverter(extConverter)
        try {
            val payload = linkedMapOf<String, Any?>(
                "nil" to null,
                "boolT" to true,
                "boolF" to false,
                "intVal" to 42,
                "longVal" to 9876543210L,
                "doubleVal" to 12.5,
                "floatVal" to 3.25f,
                "nanDouble" to Double.NaN,
                "infFloat" to Float.POSITIVE_INFINITY,
                "color" to SampleExternalColor(255, 16, 32, 255),
                "enumVal" to SampleCoreJsonEnum.BETA,
                "escaped" to "line1\nline2\t\"q\"\\b\b\u000Cr\r\u0001",
                "emptyMap" to emptyMap<String, Any?>(),
                "emptyList" to emptyList<Any?>(),
                "arr" to arrayOf<Any?>("x", 1, true),
                "nested" to mapOf("k" to listOf(1, -2, 3.5))
            )

            val compact = SchemaJsonCodec.toJson(payload, pretty = false)
            val pretty = SchemaJsonCodec.toJson(payload, pretty = true)
            expect(compact.contains("\"escaped\"")).toBe(true)
            expect(compact.contains("\"#ff1020\"")).toBe(true)
            expect(pretty.contains("\n  \"nil\"")).toBe(true)

            val parsedObj = SchemaJsonCodec.parseJsonObject(pretty)
            expect(parsedObj["boolT"]).toBe(true)
            expect(parsedObj["boolF"]).toBe(false)
            expect(parsedObj["intVal"]).toBe(42)
            expect(parsedObj["longVal"]).toBe(9876543210L)
            expect(parsedObj["nanDouble"]).toBeNull()
            expect(parsedObj["infFloat"]).toBeNull()
            expect(parsedObj["color"]).toBe("#ff1020")
            expect(parsedObj["enumVal"]).toBe("BETA")
            expect(parsedObj["escaped"]).toBe("line1\nline2\t\"q\"\\b\b\u000Cr\r\u0001")

            val colorSpec = ColorFieldSpec("accent", returnExternalColorValue = true)
            expect(SchemaValueCodec.coerceColorValue(colorSpec, "#112233")).toEqual(SampleExternalColor(0x11, 0x22, 0x33, 255))
            expect(SchemaValueCodec.coerceColorValue(ColorFieldSpec("hex", allowAlpha = false), "#11223380")).toBe("#112233")
            expect(SchemaValueCodec.coerceColorValue(ColorFieldSpec("rgb"), "rgba(10, 20, 30, 0.5)")).toBe("#0a141e80")
        } finally {
            SchemaValueCodec.clearExternalColorConverter()
        }

        val sciAndUnicode = SchemaJsonCodec.parseJson("""[1.5e2, -2.5E-1, "\u0041\/", {}]""") as List<*>
        expect(sciAndUnicode.size).toBe(4)
        expect((sciAndUnicode[0] as Number).toDouble()).toBe(150.0)
        expect(sciAndUnicode[2]).toBe("A/")

        expect(SchemaJsonCodec.parseJson("   \n\t ")).toBeNull()
        expect(SchemaJsonCodec.parseJsonObject("[1, 2]")).toEqual(emptyMap<String, Any?>())
        expect(SchemaJsonCodec.parseJsonArray("{\"a\":1}")).toEqual(emptyList<Any?>())
        expect(SchemaJsonCodec.parseJsonArray("[10, 20]").size).toBe(2)

        val badJsonSamples = listOf(
            "@",
            "{123: 1}",
            "{\"a\" 1}",
            "{\"a\": 1",
            "{\"a\": 1 x}",
            "[1",
            "[1 2]",
            "\"unterminated",
            "\"bad\\u12\"",
            "\"dangling\\",
            "tru",
            "nul"
        )
        for (bad in badJsonSamples) {
            var threw = false
            try {
                SchemaJsonCodec.parseJson(bad)
            } catch (_: Throwable) {
                threw = true
            }
            expect(threw).toBe(true)
        }
    }

    it("SchemaJsonCodec exports and imports full Draft-07 JSON Schema across all 15 node types and encodes/decodes values") {
        val itemSchema = ObjectSchema(
            id = "sub_item",
            title = "Sub Item",
            nodes = listOf(StringFieldSpec(key = "name", label = "Name", required = true))
        )
        val fullSchema = ObjectSchema(
            id = "full_codec_schema",
            title = "Full Codec Schema",
            description = "Covers every node type",
            version = 3,
            sections = listOf(
                SchemaSectionSpec("sec_main", "Main", description = "Main sec", icon = "tune")
            ),
            presets = listOf(
                SchemaPreset("p_fast", "Fast", description = "Fast preset", values = mapOf("flag" to true))
            ),
            nodes = listOf(
                SchemaSeparatorSpec("sep1", label = "Basics", description = "Desc"),
                BooleanFieldSpec(
                    key = "flag",
                    label = "Flag",
                    description = "Zero/One bool",
                    defaultValue = true,
                    wireZeroOneStrings = true,
                    falseLabel = "Off",
                    trueLabel = "On",
                    sectionId = "sec_main",
                    required = true,
                    legacyKeys = listOf("old_flag")
                ),
                IntFieldSpec(
                    key = "count",
                    label = "Count",
                    defaultValue = 10,
                    defaultLongValue = 100L,
                    isLong = true,
                    min = 0,
                    max = 500,
                    step = 5,
                    unit = "ms",
                    quickChips = listOf(10, 50),
                    placeholder = "Enter count",
                    fullWidth = true
                ),
                DoubleFieldSpec(
                    key = "ratio",
                    label = "Ratio",
                    defaultValue = 1.5,
                    min = 0.0,
                    max = 10.0,
                    step = 0.5,
                    precision = 2,
                    unit = "x",
                    isFloat = true,
                    quickChips = listOf(1.0, 2.0)
                ),
                CompoundNumberFieldSpec(
                    key = "duration",
                    label = "Duration",
                    unitLabels = listOf("m", "s"),
                    radices = listOf(60.0),
                    tupleMode = true,
                    defaultValue = listOf(1.0, 30.0)
                ),
                CompoundNumberFieldSpec(
                    key = "scalarDist",
                    label = "Distance",
                    unitLabels = listOf("ft", "in"),
                    tupleMode = false,
                    defaultValue = 14.0,
                    min = 0.0,
                    max = 100.0
                ),
                StringFieldSpec(
                    key = "token",
                    label = "Token",
                    defaultValue = "abc",
                    maxLength = 64,
                    secret = true,
                    multiline = false,
                    suggestions = listOf("abc", "xyz"),
                    fileFilters = listOf(SchemaFileFilter("Text", listOf("txt")))
                ),
                StringFieldSpec(
                    key = "notes",
                    label = "Notes",
                    defaultValue = "hello",
                    multiline = true,
                    widgetHint = SchemaWidgetHint.MULTILINE
                ),
                ColorFieldSpec(
                    key = "accent",
                    label = "Accent",
                    defaultValue = "#336699ff",
                    allowAlpha = true,
                    quickChips = listOf("#ff0000", "#00ff00")
                ),
                SelectFieldSpec(
                    key = "mode",
                    label = "Mode",
                    defaultValue = "fast",
                    staticOptions = listOf(SchemaOption("fast", "Fast"), SchemaOption("safe", "Safe")),
                    searchable = true,
                    allowUnlistedSavedValue = true
                ),
                SelectFieldSpec(
                    key = "name",
                    label = "Name",
                    defaultValue = "alpha",
                    staticOptions = listOf(SchemaOption("alpha", "Alpha"), SchemaOption("beta", "Beta")),
                    editable = true,
                    widgetHint = SchemaWidgetHint.EDITABLE_SELECT
                ),
                OrderedMultiSelectFieldSpec(
                    key = "tags",
                    label = "Tags",
                    defaultValue = listOf("a"),
                    staticOptions = listOf(SchemaOption("a", "Tag A"), SchemaOption("b", "Tag B")),
                    allowDuplicates = false,
                    allowDeletion = true,
                    maxItems = 5,
                    serializeAsJsonString = true
                ),
                PolymorphicRowListFieldSpec(
                    key = "rows",
                    label = "Rows",
                    variants = listOf(SchemaRowVariantSpec("v1", "Variant 1", emptyList())),
                    defaultValue = listOf(listOf("cell1")),
                    maxRows = 4,
                    serializeAsJsonString = true
                ),
                CubicBezierFieldSpec(
                    key = "curve",
                    label = "Curve",
                    defaultValue = listOf(0.4f, 0.0f, 0.2f, 1.0f)
                ),
                ObjectListFieldSpec(
                    key = "items",
                    label = "Items",
                    itemSchema = itemSchema,
                    defaultValue = listOf(mapOf("name" to "Item 1")),
                    maxItems = 3
                ),
                CustomFieldSpec(
                    key = "customWidget",
                    label = "Custom",
                    rendererId = "my-custom",
                    defaultValue = "v",
                    config = mapOf("mode" to "compact")
                ),
                SchemaGroupSpec(
                    key = "grp",
                    label = "Group",
                    description = "Nested group",
                    sectionId = "sec_main",
                    children = listOf(BooleanFieldSpec(key = "enabled", label = "Enabled", required = true))
                ),
                SchemaIndexedGroupSpec(
                    key = "levels",
                    label = "Levels",
                    description = "Indexed",
                    count = 2,
                    indexLabelPrefix = "Tier",
                    serializeAsJsonString = true,
                    sectionId = "sec_main",
                    children = listOf(IntFieldSpec(key = "hp", label = "HP", defaultValue = 10))
                ),
                SchemaAsyncGroupSpec(
                    key = "asyncGrp",
                    label = "Async",
                    loader = { SchemaAsyncResult.resolved(emptyList()) }
                )
            )
        )

        val schemaJsonWithUi = SchemaJsonCodec.toJsonSchema(fullSchema, includeUiMetadata = true, pretty = true)
        val schemaJsonBare = SchemaJsonCodec.toJsonSchema(fullSchema, includeUiMetadata = false, pretty = false)
        expect(schemaJsonWithUi.contains("\"x-genericui-id\"")).toBe(true)
        expect(schemaJsonBare.contains("\"x-genericui-id\"")).toBe(false)

        val roundTripped = SchemaJsonCodec.fromJsonSchema(schemaJsonWithUi)
        expect(roundTripped.id).toBe("full_codec_schema")
        expect(roundTripped.version).toBe(3)
        expect(roundTripped.sections.size).toBe(1)
        expect(roundTripped.presets.size).toBe(1)
        expect(roundTripped.nodes.any { it is BooleanFieldSpec && it.wireZeroOneStrings }).toBe(true)
        expect(roundTripped.nodes.any { it is IntFieldSpec && it.isLong }).toBe(true)
        expect(roundTripped.nodes.any { it is DoubleFieldSpec && it.isFloat }).toBe(true)
        expect(roundTripped.nodes.any { it is CompoundNumberFieldSpec && it.tupleMode }).toBe(true)
        expect(roundTripped.nodes.any { it is CompoundNumberFieldSpec && !it.tupleMode }).toBe(true)
        expect(roundTripped.nodes.any { it is StringFieldSpec && it.secret }).toBe(true)
        expect(roundTripped.nodes.any { it is ColorFieldSpec && it.allowAlpha }).toBe(true)
        expect(roundTripped.nodes.any { it is SelectFieldSpec && it.key == "mode" && it.searchable && !it.editable }).toBe(true)
        expect(roundTripped.nodes.any { it is SelectFieldSpec && it.key == "name" && it.editable }).toBe(true)
        expect(schemaJsonWithUi.contains("\"x-genericui-editable\": true")).toBe(true)
        expect(roundTripped.nodes.any { it is OrderedMultiSelectFieldSpec && it.serializeAsJsonString }).toBe(true)
        expect(roundTripped.nodes.any { it is PolymorphicRowListFieldSpec && it.serializeAsJsonString }).toBe(true)
        expect(roundTripped.nodes.any { it is CubicBezierFieldSpec }).toBe(true)
        expect(roundTripped.nodes.any { it is ObjectListFieldSpec }).toBe(true)
        expect(roundTripped.nodes.any { it is CustomFieldSpec && it.rendererId == "my-custom" }).toBe(true)
        expect(roundTripped.nodes.any { it is SchemaGroupSpec }).toBe(true)
        expect(roundTripped.nodes.any { it is SchemaIndexedGroupSpec && it.count == 2 }).toBe(true)

        val rawInput = mapOf<String, Any?>(
            "flag" to false,
            "count" to 25L,
            "ratio" to 2.5,
            "token" to "secret-tok"
        )
        val encoded = SchemaJsonCodec.encodeValues(fullSchema, rawInput, pretty = true)
        val decoded = SchemaJsonCodec.decodeValues(fullSchema, encoded)
        expect(decoded["flag"]).toBe(false)
        expect(decoded["token"]).toBe("secret-tok")
    }

    it("evaluates SchemaCondition, SchemaValidator, SchemaAsyncResult, SchemaOptionResolver, SchemaBinaryCodec, and SchemaRegistry") {
        val ctx = SchemaEvalContext(
            values = mapOf(
                "num" to 15,
                "name" to "alice",
                "active" to true,
                "inactive" to false,
                "tags" to listOf("x"),
                "empty" to ""
            )
        )
        expect(SchemaCondition.Equals("name", "alice").evaluate(ctx)).toBe(true)
        expect(SchemaCondition.NotEquals("name", "bob").evaluate(ctx)).toBe(true)
        expect(SchemaCondition.In("name", listOf("alice", "charlie")).evaluate(ctx)).toBe(true)
        expect(SchemaCondition.IsTrue("active").evaluate(ctx)).toBe(true)
        expect(SchemaCondition.IsFalse("inactive").evaluate(ctx)).toBe(true)
        expect(SchemaCondition.GreaterThan("num", 15.0, inclusive = false).evaluate(ctx)).toBe(false)
        expect(SchemaCondition.GreaterThan("num", 15.0, inclusive = true).evaluate(ctx)).toBe(true)
        expect(SchemaCondition.LessThan("num", 15.0, inclusive = false).evaluate(ctx)).toBe(false)
        expect(SchemaCondition.LessThan("num", 15.0, inclusive = true).evaluate(ctx)).toBe(true)
        expect(SchemaCondition.IsNotBlank("name").evaluate(ctx)).toBe(true)
        expect(SchemaCondition.IsNotBlank("empty").evaluate(ctx)).toBe(false)
        expect(SchemaCondition.IsNotBlank("tags").evaluate(ctx)).toBe(true)
        val combined = SchemaCondition.And(
            SchemaCondition.Not(SchemaCondition.IsFalse("active")),
            SchemaCondition.Or(SchemaCondition.Equals("num", 15), SchemaCondition.Equals("num", 99))
        )
        expect(combined.evaluate(ctx)).toBe(true)
        expect(combined.referencedPaths()).toEqual(setOf("active", "num"))

        val childCtx = ctx.child(mapOf("local" to 1), index = 0)
        expect(childCtx.getString(".name")).toBe("alice")

        expect(SchemaValidator.Required().validate("", ctx, "Name") != null).toBe(true)
        expect(SchemaValidator.Required().validate("ok", ctx, "Name")).toBeNull()
        expect(SchemaValidator.NumericRange(min = 1.0, max = 5.0).validate("abc", ctx, "N") != null).toBe(true)
        expect(SchemaValidator.NumericRange(min = 1.0, max = 5.0).validate(0, ctx, "N") != null).toBe(true)
        expect(SchemaValidator.NumericRange(min = 1.0, max = 5.0).validate(6, ctx, "N") != null).toBe(true)
        expect(SchemaValidator.NumericRange(min = 1.0, max = 5.0).validate(3, ctx, "N")).toBeNull()
        expect(SchemaValidator.MinLength(3).validate("ab", ctx, "S") != null).toBe(true)
        expect(SchemaValidator.MaxLength(3).validate("abcd", ctx, "S") != null).toBe(true)
        expect(SchemaValidator.RegexMatch("^[a-z]+$").validate("123", ctx, "R") != null).toBe(true)
        expect(SchemaValidator.RegexMatch("^[a-z]+$").validate("abc", ctx, "R")).toBeNull()
        expect(SchemaValidator.Custom("bad") { v, _ -> v == "ok" }.validate("no", ctx, "C")).toBe("bad")
        expect(SchemaValidator.Custom("bad") { v, _ -> v == "ok" }.validate("ok", ctx, "C")).toBeNull()

        var mappedVal = 0
        SchemaAsyncResult.resolved(21).map { it * 2 }.onSuccess { mappedVal = it }
        expect(mappedVal).toBe(42)

        var errMsg = ""
        SchemaAsyncResult.failed<Int>("boom").onFailure { errMsg = it.message.orEmpty() }
        expect(errMsg).toBe("boom")

        var asyncVal = ""
        SchemaAsyncResult.async<String> { accept, _ -> accept("done") }.onSuccess { asyncVal = it }
        expect(asyncVal).toBe("done")

        val filters = SchemaOptionResolver.resolveQueryFilters(
            queryFilterRefs = mapOf(
                "lit" to SchemaFilterValue.Literal("static"),
                "ref" to SchemaFilterValue.FieldRef("name", fallbackValue = "fb")
            ),
            dynamicOverride = mapOf("extra" to "e1"),
            context = ctx
        )
        expect(filters).toEqual(mapOf("lit" to "static", "ref" to "alice", "extra" to "e1"))
        val missingRequired = SchemaOptionResolver.resolveQueryFilters(
            queryFilterRefs = mapOf("req" to SchemaFilterValue.FieldRef("missing_key", required = true)),
            dynamicOverride = null,
            context = ctx
        )
        expect(missingRequired).toBeNull()
        val coercedOpts = SchemaOptionResolver.coerceOptionsList(
            listOf(
                SchemaOption("1", "One"),
                "two",
                "three" to "Three",
                mapOf("value" to "four", "label" to "Four", "disabled" to true, "group" to "G")
            )
        )
        expect(coercedOpts?.size).toBe(4)
        expect(SchemaOptionResolver.coerceFilterMap(mapOf("a" to 123))).toEqual(mapOf("a" to "123"))

        SchemaRegistry.clear()
        SchemaRegistry.register(SampleCoreDescriptor)
        expect(SchemaRegistry.getById("core_test_model") === SampleCoreDescriptor).toBe(true)
        expect(SchemaRegistry.getForClass<SampleCoreModel>() === SampleCoreDescriptor).toBe(true)
        expect(SchemaRegistry.allDescriptors().size).toBe(1)

        val model = SampleCoreModel(title = "Saved", count = 42)
        val bin = SampleCoreDescriptor.toBinaryValue(model)
        val roundTrippedModel = SampleCoreDescriptor.fromBinaryValue(bin)
        expect(roundTrippedModel).toEqual(model)
        expect(SampleCoreDescriptor.fromJson(SampleCoreDescriptor.toJson(model))).toEqual(model)

        expect(SampleCoreDescriptor.schema.validateValues(mapOf("title" to "ok", "count" to 10)).isValid).toBe(true)
        expect(SampleCoreDescriptor.schema.validateValues(mapOf("title" to "ok", "count" to 500)).isValid).toBe(false)

        SchemaRegistry.unregister("core_test_model")
        SchemaRegistry.clear()
    }
}
