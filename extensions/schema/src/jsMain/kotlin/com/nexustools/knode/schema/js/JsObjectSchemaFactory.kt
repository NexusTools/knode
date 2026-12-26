@file:OptIn(ExperimentalJsExport::class)

package com.nexustools.knode.schema.js

@JsExport
@JsName("objectSchema")
fun objectSchema(
    id: String,
    title: String = "",
    description: String? = null,
    version: Int = 1,
    block: ((JsObjectSchemaBuilder) -> Unit)? = null
): JsObjectSchema = JsObjectSchemaBuilder(
    id = id,
    title = title,
    description = description,
    version = version
).apply { block?.invoke(this) }.build()

@JsExport
@JsName("buildObjectSchema")
fun buildObjectSchema(
    id: String,
    title: String = "",
    description: String? = null,
    version: Int = 1,
    block: ((JsObjectSchemaBuilder) -> Unit)? = null
): JsObjectSchema = objectSchema(
    id = id,
    title = title,
    description = description,
    version = version,
    block = block
)
