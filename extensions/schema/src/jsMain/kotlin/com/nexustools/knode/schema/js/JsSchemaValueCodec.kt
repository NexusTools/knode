@file:OptIn(ExperimentalJsExport::class, ExperimentalJsStatic::class)

package com.nexustools.knode.schema.js

import com.nexustools.knode.schema.SchemaColorConverter
import com.nexustools.knode.schema.SchemaValueCodec
import kotlin.js.ExperimentalJsStatic
import kotlin.js.JsStatic

@JsExport
@JsName("SchemaValueCodec")
class JsSchemaValueCodec private constructor() {
    companion object {
        private var activeJsConverter: JsSchemaColorConverter? = null

        @JsStatic
        fun registerExternalColorConverter(converter: JsSchemaColorConverter) {
            val dyn: dynamic = converter
            require(
                dyn != null &&
                    jsTypeOf(dyn.canConvert) == "function" &&
                    jsTypeOf(dyn.toRgbaComponents) == "function" &&
                    jsTypeOf(dyn.fromRgbaComponents) == "function"
            ) {
                "SchemaColorConverter requires canConvert, toRgbaComponents, and fromRgbaComponents functions."
            }
            activeJsConverter = converter
            SchemaValueCodec.registerExternalColorConverter(object : SchemaColorConverter {
                override fun canConvert(value: Any): Boolean {
                    val res = dyn.canConvert(value.asDynamic())
                    return js("Boolean(res)") as Boolean
                }

                override fun toRgbaComponents(value: Any): IntArray? {
                    val arr = dyn.toRgbaComponents(value.asDynamic())
                    if (arr == null || jsTypeOf(arr) == "undefined") return null
                    val len = (arr.length as? Number)?.toInt() ?: return null
                    return IntArray(len) { idx -> (arr[idx] as Number).toInt() }
                }

                override fun fromRgbaComponents(r: Int, g: Int, b: Int, a: Int): Any =
                    dyn.fromRgbaComponents(r, g, b, a) as Any
            })
        }

        @JsStatic
        fun clearExternalColorConverter() {
            activeJsConverter = null
            SchemaValueCodec.clearExternalColorConverter()
        }

        @JsStatic
        fun externalColorConverter(): JsSchemaColorConverter? = activeJsConverter

        @JsStatic
        fun tryExternalColorToRgba(value: dynamic): Array<Int>? =
            SchemaValueCodec.tryExternalColorToRgba(jsToKotlinAny(value))?.toTypedArray()

        @JsStatic
        fun tryExternalColorToHex(value: dynamic, forceIncludeAlpha: Boolean = false): String? =
            SchemaValueCodec.tryExternalColorToHex(jsToKotlinAny(value), forceIncludeAlpha)

        @JsStatic
        fun parseColorComponents(rawValue: dynamic): Array<Int>? =
            SchemaValueCodec.parseColorComponents(jsToKotlinAny(rawValue))?.toTypedArray()

        @JsStatic
        fun coerceObjectValues(
            schema: JsObjectSchema,
            values: dynamic,
            preserveUnknownKeys: Boolean = false
        ): dynamic = kotlinMapToJs(
            SchemaValueCodec.coerceObjectValues(
                schema = coerceObjectSchema(schema),
                values = jsToKotlinMap(values),
                preserveUnknownKeys = preserveUnknownKeys
            )
        )

        @JsStatic
        fun coerceNodesValues(nodes: Array<JsSchemaNode>, values: dynamic): dynamic =
            kotlinMapToJs(SchemaValueCodec.coerceNodesValues(nodes.map { coerceSchemaNode(it) }, jsToKotlinMap(values)))

        @JsStatic
        fun defaultFieldValue(field: JsSchemaFieldSpec): dynamic =
            kotlinToJs(SchemaValueCodec.defaultFieldValue(coerceSchemaFieldSpec(field)))

        @JsStatic
        fun coerceValue(field: JsSchemaFieldSpec, rawValue: dynamic): dynamic =
            kotlinToJs(SchemaValueCodec.coerceValue(coerceSchemaFieldSpec(field), jsToKotlinAny(rawValue)))

        @JsStatic
        fun coerceBoolean(rawValue: dynamic, defaultValue: Boolean = false): Boolean =
            SchemaValueCodec.coerceBoolean(jsToKotlinAny(rawValue), defaultValue)

        @JsStatic
        fun coerceInt(field: JsIntFieldSpec, rawValue: dynamic): Double =
            SchemaValueCodec.coerceIntOrLong(
                coerceSchemaFieldSpec(field) as com.nexustools.knode.schema.IntFieldSpec,
                jsToKotlinAny(rawValue)
            ).toDouble()

        @JsStatic
        fun coerceDouble(field: JsDoubleFieldSpec, rawValue: dynamic): Double =
            SchemaValueCodec.coerceDoubleOrFloat(
                coerceSchemaFieldSpec(field) as com.nexustools.knode.schema.DoubleFieldSpec,
                jsToKotlinAny(rawValue)
            ).toDouble()

        @JsStatic
        fun coerceCompoundValue(field: JsCompoundNumberFieldSpec, rawValue: dynamic): dynamic =
            kotlinToJs(
                SchemaValueCodec.coerceCompoundValue(
                    coerceSchemaFieldSpec(field) as com.nexustools.knode.schema.CompoundNumberFieldSpec,
                    jsToKotlinAny(rawValue)
                )
            )

        @JsStatic
        fun coerceColorValue(field: JsColorFieldSpec, rawValue: dynamic): dynamic =
            kotlinToJs(
                SchemaValueCodec.coerceColorValue(
                    coerceSchemaFieldSpec(field) as com.nexustools.knode.schema.ColorFieldSpec,
                    jsToKotlinAny(rawValue)
                )
            )

        @JsStatic
        fun coerceOrderedMultiSelectValue(
            field: JsOrderedMultiSelectFieldSpec,
            rawValue: dynamic
        ): Array<String> = SchemaValueCodec.coerceOrderedMultiSelectValue(
            coerceSchemaFieldSpec(field) as com.nexustools.knode.schema.OrderedMultiSelectFieldSpec,
            jsToKotlinAny(rawValue)
        ).toTypedArray()

        @JsStatic
        fun coercePolymorphicRowsValue(
            field: JsPolymorphicRowListFieldSpec,
            rawValue: dynamic
        ): Array<Array<String?>> = SchemaValueCodec.coercePolymorphicRowsValue(
            coerceSchemaFieldSpec(field) as com.nexustools.knode.schema.PolymorphicRowListFieldSpec,
            jsToKotlinAny(rawValue)
        ).map { it.toTypedArray() }.toTypedArray()

        @JsStatic
        fun coerceCubicBezierValue(
            field: JsCubicBezierFieldSpec,
            rawValue: dynamic
        ): Array<Double> = SchemaValueCodec.coerceCubicBezierValue(
            coerceSchemaFieldSpec(field) as com.nexustools.knode.schema.CubicBezierFieldSpec,
            jsToKotlinAny(rawValue)
        ).map { it.toDouble() }.toTypedArray()

        @JsStatic
        fun coerceObjectListValue(
            field: JsObjectListFieldSpec,
            rawValue: dynamic
        ): Array<dynamic> = SchemaValueCodec.coerceObjectListValue(
            coerceSchemaFieldSpec(field) as com.nexustools.knode.schema.ObjectListFieldSpec,
            jsToKotlinAny(rawValue)
        ).map { kotlinMapToJs(it) }.toTypedArray()

        @JsStatic
        fun coerceIndexedGroupValue(
            node: JsSchemaIndexedGroupSpec,
            rawValue: dynamic
        ): Array<dynamic> = SchemaValueCodec.coerceIndexedGroupValue(
            coerceSchemaNode(node) as com.nexustools.knode.schema.SchemaIndexedGroupSpec,
            jsToKotlinAny(rawValue)
        ).map { kotlinMapToJs(it) }.toTypedArray()

        @JsStatic
        fun toWireString(node: JsSchemaNode?, value: dynamic): String =
            SchemaValueCodec.toWireString(node?.let { coerceSchemaNode(it) }, jsToKotlinAny(value))

        @JsStatic
        fun valuesEqual(node: JsSchemaNode?, a: dynamic, b: dynamic): Boolean =
            SchemaValueCodec.valuesEqual(node?.let { coerceSchemaNode(it) }, jsToKotlinAny(a), jsToKotlinAny(b))
    }
}
