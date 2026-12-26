@file:OptIn(ExperimentalJsExport::class, ExperimentalJsStatic::class)

package com.nexustools.knode.schema.js

import com.nexustools.knode.schema.SchemaJsonCodec
import kotlin.js.ExperimentalJsStatic
import kotlin.js.JsStatic

@JsExport
@JsName("SchemaJsonCodec")
class JsSchemaJsonCodec private constructor() {
    companion object {
        @JsStatic
        fun encodeValues(schema: JsObjectSchema, values: dynamic, pretty: Boolean = false): String =
            SchemaJsonCodec.encodeValues(coerceObjectSchema(schema), jsToKotlinMap(values), pretty = pretty)

        @JsStatic
        fun decodeValues(schema: JsObjectSchema, json: String): dynamic =
            kotlinMapToJs(SchemaJsonCodec.decodeValues(coerceObjectSchema(schema), json))

        @JsStatic
        fun toJson(value: dynamic, pretty: Boolean = false): String =
            SchemaJsonCodec.toJson(jsToKotlinAny(value), pretty = pretty)

        @JsStatic
        fun parseJsonObject(json: String): dynamic =
            kotlinMapToJs(SchemaJsonCodec.parseJsonObject(json))

        @JsStatic
        fun parseJsonArray(json: String): Array<dynamic> =
            SchemaJsonCodec.parseJsonArray(json).map { kotlinToJs(it) }.toTypedArray()

        @JsStatic
        fun parseJson(json: String): dynamic =
            kotlinToJs(SchemaJsonCodec.parseJson(json))

        @JsStatic
        fun toJsonSchema(
            schema: JsObjectSchema,
            includeUiMetadata: Boolean = true,
            pretty: Boolean = true
        ): String = SchemaJsonCodec.toJsonSchema(coerceObjectSchema(schema), includeUiMetadata = includeUiMetadata, pretty = pretty)

        @JsStatic
        fun toJsonSchemaMap(
            schema: JsObjectSchema,
            includeUiMetadata: Boolean = true
        ): dynamic = kotlinMapToJs(SchemaJsonCodec.toJsonSchemaMap(coerceObjectSchema(schema), includeUiMetadata = includeUiMetadata))

        @JsStatic
        fun fromJsonSchema(json: String, id: String = ""): JsObjectSchema =
            wrapObjectSchema(SchemaJsonCodec.fromJsonSchema(json, id = id))

        @JsStatic
        fun fromJsonSchemaMap(root: dynamic, id: String = ""): JsObjectSchema =
            wrapObjectSchema(SchemaJsonCodec.fromJsonSchemaMap(jsToKotlinMap(root), id = id))
    }
}
