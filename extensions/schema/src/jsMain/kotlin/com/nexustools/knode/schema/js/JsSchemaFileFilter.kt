@file:OptIn(ExperimentalJsExport::class)

package com.nexustools.knode.schema.js

import com.nexustools.knode.schema.SchemaFileFilter

@JsExport
@JsName("SchemaFileFilter")
class JsSchemaFileFilter(
    description: String,
    extensions: Array<String> = emptyArray()
) {
    @JsExport.Ignore
    val raw: SchemaFileFilter = JsSchemaRawSlots.fileFilter.consume()
        ?: SchemaFileFilter(description = description, extensions = extensions.toList())

    val description: String get() = raw.description
    val extensions: Array<String> get() = raw.extensions.toTypedArray()
}
