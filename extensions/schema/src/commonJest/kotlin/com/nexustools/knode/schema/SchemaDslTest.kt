package com.nexustools.knode.schema.dsl

import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.JestSuiteNode
import com.nexustools.knode.jest.dsl.jestSuite
import com.nexustools.knode.schema.BooleanFieldSpec
import com.nexustools.knode.schema.CompoundNumberFieldSpec
import com.nexustools.knode.schema.ObjectListFieldSpec
import com.nexustools.knode.schema.PolymorphicRowListFieldSpec
import com.nexustools.knode.schema.SchemaAsyncResult
import com.nexustools.knode.schema.SchemaCondition
import com.nexustools.knode.schema.SchemaConstraintTarget
import com.nexustools.knode.schema.SchemaFileFilter
import com.nexustools.knode.schema.SchemaGroupSpec
import com.nexustools.knode.schema.SchemaIndexedGroupSpec
import com.nexustools.knode.schema.SchemaOption
import com.nexustools.knode.schema.SchemaWidgetHint
import com.nexustools.knode.schema.SelectFieldSpec
import com.nexustools.knode.schema.StringFieldSpec

@JestSuite
val schemaDslSuite: JestSuiteNode = jestSuite("SchemaDslTest") {

    it("builds pure ObjectSchema across all field specs, groups, sections, presets, and reactive rules") {
        val builtSchema = objectSchema(
            id = "render_dsl_config",
            title = "Render DSL Config",
            description = "Declarative DSL validation schema"
        ) {
            section("general", "General")
            section("curves", "Animation Curves")

            preset("fast", "Fast Preset", values = mapOf("threads" to 2, "opacity" to 0.5f))

            booleanField("enabled", "Enabled", defaultValue = true, sectionId = "general")
            intField("threads", "Threads", defaultValue = 4, min = 1, max = 32, sectionId = "general")
            longField("maxCacheBytes", "Max Cache", defaultValue = 65536L, sectionId = "general")
            doubleField("gamma", "Gamma", defaultValue = 2.2, min = 1.0, max = 3.0, sectionId = "general")
            floatField("opacity", "Opacity", defaultValue = 1.0f, min = 0f, max = 1f, sectionId = "general")
            compoundNumberField(
                key = "size",
                label = "Dimensions",
                unitLabels = listOf("ft.", "in."),
                radices = listOf(12.0, 1.0),
                defaultValue = 6.5,
                sectionId = "general"
            )
            stringField(
                key = "outputPath",
                label = "Output Path",
                required = true,
                widgetHint = SchemaWidgetHint.FILE_PATH,
                fileFilters = listOf(SchemaFileFilter("Videos", listOf("mp4", "mkv"))),
                sectionId = "general"
            )
            colorField("bgColor", "Background", defaultValue = "#223344", sectionId = "general")
            selectField(
                key = "codec",
                label = "Codec",
                defaultValue = "h264",
                staticOptions = listOf(
                    SchemaOption("h264", "H.264"),
                    SchemaOption("vp9", "VP9")
                ),
                sectionId = "general"
            )
            selectField(
                key = "name",
                label = "Name",
                editable = true,
                staticOptions = listOf(SchemaOption("custom", "Custom")),
                widgetHint = SchemaWidgetHint.EDITABLE_SELECT,
                sectionId = "general"
            )
            orderedMultiSelectField(
                key = "filters",
                label = "Filters",
                staticOptions = listOf(
                    SchemaOption("denoise", "Denoise"),
                    SchemaOption("sharpen", "Sharpen")
                ),
                maxItems = 2,
                sectionId = "general"
            )
            polymorphicRowListField(
                key = "filtersMatrix",
                label = "Filter Matrix",
                sectionId = "general"
            ) {
                variant("eq", "Equals") {
                    stringField("lhs")
                    stringField("rhs")
                }
            }
            cubicBezierField("easing", "Easing", sectionId = "curves")
            objectListField("keyframes", "Keyframes", sectionId = "curves") {
                doubleField("time", defaultValue = 0.0)
                doubleField("value", defaultValue = 1.0)
            }
            customField("customTag", "Custom Tag", rendererId = "custom-tag", config = mapOf("x" to 1))
            separator("sep1", "Groups", sectionId = "general")
            group("sub", "Sub Settings") {
                booleanField("verbose", defaultValue = false)
            }
            asyncGroup("remote", "Remote Group") {
                SchemaAsyncResult.resolved(emptyList())
            }
            indexedGroup("slots", "Slots", count = 3, indexLabelPrefix = "Slot") {
                intField("power", defaultValue = 1)
            }

            reactiveRule(
                targetPath = "threads",
                targetConstraint = SchemaConstraintTarget.MAX,
                sourcePaths = listOf("enabled"),
                syncEvaluator = { ctx ->
                    if (SchemaCondition.IsTrue("enabled").evaluate(ctx)) 32 else 4
                }
            )
        }

        expect(builtSchema.id).toEqual("render_dsl_config")
        expect(builtSchema.sections.size).toEqual(2)
        expect(builtSchema.presets.size).toEqual(1)
        expect(builtSchema.nodesByKey["size"] is CompoundNumberFieldSpec).toBe(true)
        val editableSelect = builtSchema.nodesByKey["name"] as SelectFieldSpec
        expect(editableSelect.editable).toBe(true)
        expect(editableSelect.widgetHint).toBe(SchemaWidgetHint.EDITABLE_SELECT)
        expect((builtSchema.nodesByKey["codec"] as SelectFieldSpec).editable).toBe(false)
        expect((builtSchema.nodesByKey["outputPath"] as StringFieldSpec).fileFilters.size).toEqual(1)
        expect(builtSchema.nodesByKey["filtersMatrix"] is PolymorphicRowListFieldSpec).toBe(true)
        expect(builtSchema.nodesByKey["keyframes"] is ObjectListFieldSpec).toBe(true)
        expect(builtSchema.nodesByKey["sub"] is SchemaGroupSpec).toBe(true)
        expect(builtSchema.nodesByKey["slots"] is SchemaIndexedGroupSpec).toBe(true)
        expect(builtSchema.nodesByKey.containsKey("sep1")).toBe(false)
        expect(builtSchema.nodesByKey["verbose"] is BooleanFieldSpec).toBe(true)

        expect(builtSchema.fieldsByKey["size"] is CompoundNumberFieldSpec).toBe(true)
        expect(builtSchema.fieldsByKey["verbose"] is BooleanFieldSpec).toBe(true)
        expect(builtSchema.fieldsByKey.containsKey("sub")).toBe(false)
        expect(builtSchema.fieldsByKey.containsKey("sep1")).toBe(false)
        expect(builtSchema.fieldsByKey.containsKey("slots")).toBe(false)
        expect(builtSchema.reactiveRules.size).toEqual(1)

        val alt = buildObjectSchema("alt_schema", "Alt") {
            booleanField("flag", defaultValue = true)
        }
        expect(alt.resolveDefaults()["flag"]).toBe(true)

        val dupSchema = buildObjectSchema("dup_schema", "Dup") {
            booleanField("flag", defaultValue = true)
            group("nested", "Nested") {
                booleanField("flag", defaultValue = false)
            }
        }
        expect((dupSchema.nodesByKey["flag"] as BooleanFieldSpec).defaultValue).toBe(true)
        expect((dupSchema.fieldsByKey["flag"] as BooleanFieldSpec).defaultValue).toBe(true)
    }
}
