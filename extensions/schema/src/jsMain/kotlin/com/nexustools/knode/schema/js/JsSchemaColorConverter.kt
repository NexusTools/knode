@file:OptIn(ExperimentalJsExport::class)

package com.nexustools.knode.schema.js

@JsExport
@JsName("SchemaColorConverter")
interface JsSchemaColorConverter {
    fun canConvert(value: dynamic): Boolean
    fun toRgbaComponents(value: dynamic): Array<Int>?
    fun fromRgbaComponents(r: Int, g: Int, b: Int, a: Int): dynamic
}
