@file:OptIn(ExperimentalJsExport::class)

package com.nexustools.knode.schema.js

import com.nexustools.knode.schema.ObjectSchema

@JsExport
@JsName("ObjectSchema")
class JsObjectSchema(
    id: String,
    title: String = "",
    description: String? = null,
    nodes: Array<JsSchemaNode> = emptyArray(),
    sections: Array<JsSchemaSectionSpec> = emptyArray(),
    presets: Array<JsSchemaPreset> = emptyArray(),
    reactiveRules: Array<JsSchemaReactiveRule> = emptyArray(),
    version: Int = 1
) {
    @JsExport.Ignore
    val raw: ObjectSchema = JsSchemaRawSlots.objectSchema.consume() ?: ObjectSchema(
        id = id,
        title = title,
        description = description,
        nodes = nodes.map { coerceSchemaNode(it) },
        sections = sections.map { coerceSchemaSectionSpec(it) },
        presets = presets.map { coerceSchemaPreset(it) },
        reactiveRules = reactiveRules.map { coerceSchemaReactiveRule(it) },
        version = version
    )

    val id: String get() = raw.id
    val title: String get() = raw.title
    val description: String? get() = raw.description
    val nodes: Array<JsSchemaNode> get() = raw.nodes.map { it.toJs() }.toTypedArray()
    val sections: Array<JsSchemaSectionSpec> get() = raw.sections.map { wrapSchemaSectionSpec(it) }.toTypedArray()
    val presets: Array<JsSchemaPreset> get() = raw.presets.map { wrapSchemaPreset(it) }.toTypedArray()
    val reactiveRules: Array<JsSchemaReactiveRule> get() = raw.reactiveRules.map { wrapSchemaReactiveRule(it) }.toTypedArray()
    val version: Int get() = raw.version

    val nodesByKey: dynamic
        get() {
            val obj = js("{}")
            for ((k, v) in raw.nodesByKey) {
                obj[k] = v.toJs()
            }
            return obj
        }

    val fieldsByKey: dynamic
        get() {
            val obj = js("{}")
            for ((k, v) in raw.fieldsByKey) {
                obj[k] = v.toJsField()
            }
            return obj
        }

    fun resolveDefaults(): dynamic = kotlinMapToJs(raw.resolveDefaults())

    fun validateValues(values: dynamic, parentContext: JsSchemaEvalContext? = null): JsSchemaValidationResult =
        wrapSchemaValidationResult(raw.validateValues(jsToKotlinMap(values), coerceEvalContextOrNull(parentContext)))

    @JsExport.Ignore
    companion object {
        fun wrap(raw: ObjectSchema): JsObjectSchema = wrapObjectSchema(raw)
    }
}
