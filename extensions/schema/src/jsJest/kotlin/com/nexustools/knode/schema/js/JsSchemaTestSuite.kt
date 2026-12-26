@file:OptIn(ExperimentalJsExport::class)

package com.nexustools.knode.schema.js

import com.nexustools.knode.codecs.BinaryValue
import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.JestSuiteNode
import com.nexustools.knode.jest.dsl.jestSuite
import com.nexustools.knode.schema.IntFieldSpec
import com.nexustools.knode.schema.ObjectSchema
import com.nexustools.knode.schema.SchemaBinaryCodec
import com.nexustools.knode.schema.SchemaDescriptor
import com.nexustools.knode.schema.SchemaJsonCodec
import com.nexustools.knode.schema.SchemaRegistry
import com.nexustools.knode.schema.StringFieldSpec

private data class SampleJsTypedSettings(
    val host: String = "localhost",
    val port: Int = 8080
)

private object SampleJsTypedDescriptor : SchemaDescriptor<SampleJsTypedSettings> {
    override val schema: ObjectSchema = ObjectSchema(
        id = "js_typed_settings",
        title = "Typed Settings",
        nodes = listOf(
            StringFieldSpec(key = "host", label = "Host", defaultValue = "localhost"),
            IntFieldSpec(key = "port", label = "Port", defaultValue = 8080, min = 1, max = 65535)
        )
    )

    override fun defaultInstance(): SampleJsTypedSettings = SampleJsTypedSettings()

    override fun toValueMap(instance: SampleJsTypedSettings): Map<String, Any?> =
        linkedMapOf("host" to instance.host, "port" to instance.port)

    override fun fromValueMap(values: Map<String, Any?>): SampleJsTypedSettings =
        SampleJsTypedSettings(
            host = values["host"]?.toString() ?: "localhost",
            port = (values["port"] as? Number)?.toInt() ?: 8080
        )

    override fun toBinaryValue(instance: SampleJsTypedSettings): BinaryValue =
        SchemaBinaryCodec.toBinaryValue(schema, toValueMap(instance))

    override fun fromBinaryValue(value: BinaryValue): SampleJsTypedSettings =
        fromValueMap(SchemaBinaryCodec.fromBinaryValue(schema, value))

    override fun toJson(instance: SampleJsTypedSettings): String =
        SchemaJsonCodec.encodeValues(schema, toValueMap(instance))

    override fun fromJson(json: String): SampleJsTypedSettings =
        fromValueMap(SchemaJsonCodec.decodeValues(schema, json))
}

private fun jsObj(block: (dynamic) -> Unit): dynamic {
    val obj = js("{}")
    block(obj)
    return obj
}

@JestSuite("JsSchemaTestSuite")
val jsSchemaTestSuite: JestSuiteNode = jestSuite("JsSchemaTestSuite") {

    afterEach {
        JsSchemaRegistry.clear()
        JsSchemaValueCodec.clearExternalColorConverter()
    }

    it("constructs ObjectSchema via objectSchema DSL covering all 13 field specs, groups, sections, presets, and variants") {
        val schema = objectSchema(
            id = "full_js_schema",
            title = "Full JS Schema",
            description = "Comprehensive JS facade test schema",
            version = 2
        ) { b ->
            b.section("basic", "Basic", "Core controls", "settings")
            b.section("advanced", "Advanced")
            b.preset("prod", "Production", "Hardened defaults", jsObj {
                it.enabled = true
                it.retries = 5
            })

            b.booleanField(
                key = "enabled",
                label = "Enabled",
                defaultValue = true,
                widgetHint = JsSchemaWidgetHint.SWITCH,
                sectionId = "basic"
            )
            b.intField(
                key = "retries",
                label = "Retries",
                defaultValue = 3,
                min = 1,
                max = 10,
                quickChips = arrayOf(1, 3, 5),
                sectionId = "basic"
            )
            b.longField(
                key = "maxBytes",
                label = "Max Bytes",
                defaultValue = 65536.0,
                sectionId = "basic"
            )
            b.doubleField(
                key = "ratio",
                label = "Ratio",
                defaultValue = 1.5,
                min = 0.0,
                max = 10.0,
                precision = 2,
                unit = "x",
                sectionId = "basic"
            )
            b.floatField(
                key = "opacity",
                label = "Opacity",
                defaultValue = 0.75,
                min = 0.0,
                max = 1.0,
                widgetHint = JsSchemaWidgetHint.PERCENT,
                sectionId = "basic"
            )
            b.compoundNumberField(
                key = "length",
                label = "Length",
                unitLabels = arrayOf("ft.", "in."),
                radices = arrayOf(12.0, 1.0),
                defaultValue = 6.5,
                sectionId = "basic"
            )
            b.stringField(
                key = "title",
                label = "Title",
                defaultValue = "Default Title",
                maxLength = 64,
                required = true,
                suggestions = arrayOf("Alpha", "Beta"),
                fileFilters = arrayOf(JsSchemaFileFilter("JSON", arrayOf("json"))),
                sectionId = "basic"
            )
            b.colorField(
                key = "accent",
                label = "Accent",
                defaultValue = "#336699",
                allowAlpha = true,
                quickChips = arrayOf("#ff0000", "#00ff00"),
                sectionId = "basic"
            )
            b.selectField(
                key = "region",
                label = "Region",
                defaultValue = "us-east",
                staticOptions = arrayOf(
                    JsSchemaOption("us-east", "US East"),
                    JsSchemaOption("eu-west", "EU West")
                ),
                searchable = true,
                sectionId = "basic"
            )
            b.orderedMultiSelectField(
                key = "tags",
                label = "Tags",
                defaultValue = arrayOf("core", "js"),
                staticOptions = arrayOf(
                    JsSchemaOption("core", "Core"),
                    JsSchemaOption("js", "JavaScript"),
                    JsSchemaOption("wasm", "Wasm")
                ),
                maxItems = 5,
                sectionId = "advanced"
            )
            b.cubicBezierField(
                key = "easing",
                label = "Easing",
                defaultValue = arrayOf(0.4, 0.0, 0.2, 1.0),
                sectionId = "advanced"
            )
            b.polymorphicRowListField(
                key = "rules",
                label = "Rules",
                sectionId = "advanced",
                variantsBlock = { vs ->
                    vs.variant("header", "Header") { vb ->
                        vb.stringField("name", "Name", defaultValue = "X-Custom")
                        vb.stringField("value", "Value", defaultValue = "1")
                    }
                    vs.variantFromFields(
                        id = "flag",
                        label = "Flag",
                        slotFields = arrayOf(JsBooleanFieldSpec("active", "Active", defaultValue = true))
                    )
                }
            )
            b.objectListField(
                key = "headers",
                label = "Headers",
                sectionId = "advanced",
                itemSchemaBlock = { ib ->
                    ib.stringField("k", "Key", required = true)
                    ib.stringField("v", "Value", defaultValue = "")
                }
            )
            b.customField(
                key = "preview",
                label = "Preview",
                rendererId = "custom_preview",
                defaultValue = "none",
                config = jsObj { it.mode = "compact" },
                sectionId = "advanced"
            )
            b.separator("sep1", "Grouped")
            b.group("nested", "Nested Group", sectionId = "advanced") { gb ->
                gb.stringField("subKey", "Sub Key", defaultValue = "sub")
            }
            b.indexedGroup("levels", "Levels", count = 3, indexLabelPrefix = "Tier", sectionId = "advanced") { ig ->
                ig.intField("threshold", "Threshold", defaultValue = 10)
            }
            b.asyncGroup(
                key = "remote",
                label = "Remote",
                sectionId = "advanced",
                loader = {
                    JsSchemaAsyncResult.resolved(arrayOf<JsSchemaNode>(JsStringFieldSpec("remoteKey", "Remote Key", defaultValue = "ok")))
                }
            )
        }

        expect(schema.id).toBe("full_js_schema")
        expect(schema.version).toBe(2)
        expect(schema.sections.size).toBe(2)
        expect(schema.presets.size).toBe(1)
        expect(schema.nodes.size).toBe(18)

        val fieldsByKey = schema.fieldsByKey
        expect(fieldsByKey.enabled is JsBooleanFieldSpec).toBe(true)
        expect(fieldsByKey.retries is JsIntFieldSpec).toBe(true)
        expect(fieldsByKey.maxBytes is JsIntFieldSpec).toBe(true)
        expect((fieldsByKey.maxBytes as JsIntFieldSpec).isLong).toBe(true)
        expect(fieldsByKey.ratio is JsDoubleFieldSpec).toBe(true)
        expect(fieldsByKey.opacity is JsDoubleFieldSpec).toBe(true)
        expect((fieldsByKey.opacity as JsDoubleFieldSpec).isFloat).toBe(true)
        expect((fieldsByKey.opacity as JsDoubleFieldSpec).effectiveUnit()).toBe("%")
        expect(fieldsByKey.length is JsCompoundNumberFieldSpec).toBe(true)
        expect(fieldsByKey.title is JsStringFieldSpec).toBe(true)
        expect(fieldsByKey.accent is JsColorFieldSpec).toBe(true)
        expect(fieldsByKey.region is JsSelectFieldSpec).toBe(true)
        expect(fieldsByKey.tags is JsOrderedMultiSelectFieldSpec).toBe(true)
        expect(fieldsByKey.easing is JsCubicBezierFieldSpec).toBe(true)
        expect(fieldsByKey.rules is JsPolymorphicRowListFieldSpec).toBe(true)
        expect(fieldsByKey.headers is JsObjectListFieldSpec).toBe(true)
        expect(fieldsByKey.preview is JsCustomFieldSpec).toBe(true)

        val compound = fieldsByKey.length as JsCompoundNumberFieldSpec
        val slots = compound.decompose(6.5)
        expect(slots[0]).toBe(6.0)
        expect(slots[1]).toBe(6.0)
        expect(compound.compose(slots)).toBe(6.5)

        val nodesByKey = schema.nodesByKey
        expect(nodesByKey.nested is JsSchemaGroupSpec).toBe(true)
        expect(nodesByKey.levels is JsSchemaIndexedGroupSpec).toBe(true)
        expect(nodesByKey.remote is JsSchemaAsyncGroupSpec).toBe(true)
        val remoteLoaded = (nodesByKey.remote as JsSchemaAsyncGroupSpec).load()
        expect(remoteLoaded.isSuccess).toBe(true)
        val remoteNodes = remoteLoaded.getOrNull().unsafeCast<Array<JsSchemaNode>>()
        expect(remoteNodes.size).toBe(1)
        expect(remoteNodes[0].key).toBe("remoteKey")

        val defaults = schema.resolveDefaults()
        expect(defaults.enabled).toBe(true)
        expect(defaults.retries).toBe(3)
        expect(defaults.title).toBe("Default Title")
        expect(defaults.nested.subKey).toBe("sub")
        expect((defaults.levels as Array<*>).size).toBe(3)
    }

    it("validates fields via SchemaValidator and ObjectSchema.validateValues") {
        val schema = objectSchema("validation_schema", "Validation") { b ->
            b.stringField(
                key = "username",
                label = "Username",
                required = true,
                validators = arrayOf(
                    JsSchemaValidator.minLength(3),
                    JsSchemaValidator.maxLength(12),
                    JsSchemaValidator.regexMatch("^[a-z0-9_]+$", "Lowercase alphanumeric only")
                )
            )
            b.intField(
                key = "age",
                label = "Age",
                min = 18,
                max = 120,
                validators = arrayOf(
                    JsSchemaValidator.custom("Must be even") { v, _ ->
                        val n = (v as? Number)?.toInt() ?: return@custom false
                        n % 2 == 0
                    }
                )
            )
            b.stringField(
                key = "secretNote",
                label = "Secret Note",
                required = true,
                visibleWhen = JsSchemaCondition.isTrue("showNote")
            )
            b.booleanField("showNote", "Show Note", defaultValue = false)
        }

        val bad = schema.validateValues(jsObj {
            it.username = "A!"
            it.age = 15
            it.showNote = false
        })
        expect(bad.isValid).toBe(false)
        val badErrors = bad.fieldErrors
        expect((badErrors.username as Array<String>).size).toBe(2)
        expect((badErrors.age as Array<String>).size).toBe(2)
        expect(badErrors.secretNote == undefined).toBe(true)

        val good = schema.validateValues(jsObj {
            it.username = "ada_01"
            it.age = 24
            it.showNote = true
            it.secretNote = "present"
        })
        expect(good.isValid).toBe(true)
        expect(good.allErrors.size).toBe(0)
    }

    it("evaluates SchemaCondition, SchemaEvalContext, SchemaReactiveRule, and SchemaOptionResolver") {
        val parentCtx = JsSchemaEvalContext(jsObj {
            it.mode = "pro"
            it.threshold = 10
            it.nested = jsObj { n ->
                n.enabled = true
                n.count = 15
                n.tag = "alpha"
            }
        })
        val childCtx = parentCtx.child(jsObj {
            it.enabled = true
            it.count = 15
            it.tag = "alpha"
        }, index = 1)

        expect(childCtx.root().getString("mode")).toBe("pro")
        expect(childCtx.getString(".mode")).toBe("pro")
        expect(childCtx.getDouble("count")).toBe(15.0)
        expect(childCtx.getBoolean("enabled")).toBe(true)

        val cond = JsSchemaCondition.and(
            arrayOf(
                JsSchemaCondition.eq(".mode", "pro"),
                JsSchemaCondition.isTrue("enabled"),
                JsSchemaCondition.greaterThan("count", 10.0, false),
                JsSchemaCondition.inValues("tag", arrayOf("alpha", "beta")),
                JsSchemaCondition.isNotBlank("tag"),
                JsSchemaCondition.not(JsSchemaCondition.isFalse("enabled"))
            )
        )
        expect(cond.evaluate(childCtx)).toBe(true)
        expect(cond.referencedPaths().toList().contains(".mode")).toBe(true)

        val syncRule = JsSchemaReactiveRule(
            targetPath = "count",
            targetConstraint = JsSchemaConstraintTarget.MIN,
            sourcePaths = arrayOf(".mode"),
            syncEvaluator = { ctx -> if (ctx.getString(".mode") == "pro") 5 else 1 }
        )
        expect(syncRule.hasSyncEvaluator).toBe(true)
        expect(syncRule.evaluateSync(childCtx)).toBe(5)

        val asyncRule = JsSchemaReactiveRule(
            targetPath = "tag",
            targetConstraint = JsSchemaConstraintTarget.OPTIONS,
            sourcePaths = arrayOf(".mode"),
            asyncEvaluator = { ctx ->
                JsSchemaAsyncResult.resolved(arrayOf(JsSchemaOption(ctx.getString(".mode"), "Pro")))
            }
        )
        expect(asyncRule.hasAsyncEvaluator).toBe(true)
        val asyncOpts = asyncRule.evaluateAsync(childCtx)!!.getOrNull().unsafeCast<Array<JsSchemaOption>>()
        expect(asyncOpts.size).toBe(1)
        expect(asyncOpts[0].value).toBe("pro")

        val filterRefs = jsObj {
            it.env = JsSchemaFilterValue.literal("prod")
            it.mode = JsSchemaFilterValue.fieldRef(".mode", required = true)
        }
        val resolvedFilters = JsSchemaOptionResolver.resolveQueryFilters(filterRefs, null, childCtx)
        expect(resolvedFilters.env).toBe("prod")
        expect(resolvedFilters.mode).toBe("pro")

        val transformed = JsSchemaOptionResolver.transformAndPrepend(
            rawOptions = arrayOf(JsSchemaOption("a", "A")),
            prependNullOption = JsSchemaOption("", "None"),
            transformer = { opts, _ -> opts },
            context = childCtx
        )
        expect(transformed.size).toBe(2)
        expect(transformed[0].label).toBe("None")
    }

    it("round-trips SchemaJsonCodec, SchemaBinaryCodec, SchemaValueCodec, SchemaColorUtil, and SchemaLabelUtil") {
        val schema = objectSchema("codec_schema", "Codec Schema") { b ->
            b.stringField("name", "Name", defaultValue = "Anon", legacyKeys = arrayOf("legacy_name"))
            b.intField("port", "Port", defaultValue = 80, min = 1, max = 65535)
            b.booleanField("tls", "TLS", defaultValue = false, widgetHint = JsSchemaWidgetHint.SELECT_ZERO_ONE)
            b.colorField("color", "Color", defaultValue = "#112233", allowAlpha = true)
            b.doubleField("scale", "Scale", defaultValue = 1.0, precision = 2)
        }

        val input = jsObj {
            it.legacy_name = "Gateway"
            it.port = 99999
            it.tls = "1"
            it.color = "rgba(10, 20, 30, 0.5)"
            it.scale = 2.5
        }

        val coerced = JsSchemaValueCodec.coerceObjectValues(schema, input)
        expect(coerced.name).toBe("Gateway")
        expect(coerced.port).toBe(65535)
        expect(coerced.tls).toBe(true)
        expect(coerced.color).toBe("#0a141e80")

        val json = JsSchemaJsonCodec.encodeValues(schema, coerced, pretty = false)
        val fromJson = JsSchemaJsonCodec.decodeValues(schema, json)
        expect(fromJson.name).toBe("Gateway")
        expect(fromJson.port).toBe(65535)
        expect(fromJson.tls).toBe(true)
        expect(fromJson.color).toBe("#0a141e80")

        val jsonSchemaText = JsSchemaJsonCodec.toJsonSchema(schema, includeUiMetadata = true, pretty = false)
        val restoredSchema = JsSchemaJsonCodec.fromJsonSchema(jsonSchemaText)
        expect(restoredSchema.id).toBe("codec_schema")
        expect(restoredSchema.nodes.size).toBe(5)

        val binaryValue = JsSchemaBinaryCodec.toBinaryValue(schema, coerced)
        val fromBinary = JsSchemaBinaryCodec.fromBinaryValue(schema, binaryValue)
        expect(fromBinary.name).toBe("Gateway")
        expect(fromBinary.port).toBe(65535)
        expect(fromBinary.tls).toBe(true)
        expect(fromBinary.color).toBe("#0a141e80")

        expect(JsSchemaColorUtil.toHex(255, 0, 128, 255, false)).toBe("#ff0080")
        expect(JsSchemaLabelUtil.formatKeyAsLabel("myField_name")).toBe("My Field Name")
        expect(JsSchemaValueCodec.toWireString(schema.fieldsByKey.tls as JsSchemaNode, true)).toBe("1")
        expect(JsDoubleFieldSpec.formatDouble(2.5, 2)).toBe("2.50")
        expect(JsSchemaValidationResult.VALID.isValid).toBe(true)

        val plainColorConverter = js(
            """
            ({
                canConvert: function(v) { return v && typeof v === "object" && v.__customColor === true; },
                toRgbaComponents: function(v) { return [v.r, v.g, v.b, v.a]; },
                fromRgbaComponents: function(r, g, b, a) { return { __customColor: true, r: r, g: g, b: b, a: a }; }
            })
            """
        )
        JsSchemaValueCodec.registerExternalColorConverter(plainColorConverter.unsafeCast<JsSchemaColorConverter>())
        val customColorHex = JsSchemaValueCodec.tryExternalColorToHex(jsObj {
            it.__customColor = true
            it.r = 16
            it.g = 32
            it.b = 48
            it.a = 255
        })
        expect(customColorHex).toBe("#102030")
    }

    it("shares SchemaRegistry across globalThis[Symbol.for(\"nexustools.schema.registry\")] and bridges typed descriptors") {
        val schema = objectSchema("shared_js_schema", "Shared") { b ->
            b.stringField("greeting", "Greeting", defaultValue = "hello")
        }
        val jsDescriptor = JsSchemaDescriptor(schema)
        JsSchemaRegistry.register(jsDescriptor)

        val globalStore = js("globalThis[Symbol.for('nexustools.schema.registry')]")
        expect(globalStore != null && globalStore != undefined).toBe(true)
        expect(globalStore.byId.has("shared_js_schema")).toBe(true)

        expect(SchemaRegistry.getById("shared_js_schema") != null).toBe(true)
        expect(JsSchemaRegistry.getById("shared_js_schema")?.schema?.title).toBe("Shared")

        SchemaRegistry.register(SampleJsTypedDescriptor)
        val bridged = JsSchemaRegistry.getById("js_typed_settings")
        expect(bridged != null).toBe(true)
        val defaults = bridged!!.defaultInstance()
        expect(defaults.host).toBe("localhost")
        expect(defaults.port).toBe(8080)

        val encoded = bridged.toJson(jsObj {
            it.host = "example.com"
            it.port = 443
        })
        val decoded = bridged.fromJson(encoded)
        expect(decoded.host).toBe("example.com")
        expect(decoded.port).toBe(443)

        val all = JsSchemaRegistry.allDescriptors()
        expect(all.size).toBe(2)

        JsSchemaRegistry.unregister("shared_js_schema")
        expect(JsSchemaRegistry.getById("shared_js_schema")).toBeNull()
        expect(SchemaRegistry.getById("shared_js_schema")).toBeNull()
    }
}
