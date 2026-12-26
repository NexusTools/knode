@file:OptIn(ExperimentalJsExport::class, ExperimentalJsStatic::class)

package com.nexustools.knode.schema.js

import com.nexustools.knode.schema.SchemaRegistry
import kotlin.js.ExperimentalJsStatic
import kotlin.js.JsStatic

@JsExport
@JsName("SchemaRegistry")
class JsSchemaRegistry private constructor() {
    companion object {
        @JsStatic
        fun register(descriptor: JsSchemaDescriptor) {
            SchemaRegistry.register(coerceSchemaDescriptor(descriptor), modelClass = null)
        }

        @JsStatic
        fun unregister(id: String) {
            SchemaRegistry.unregister(id)
        }

        @JsStatic
        fun getById(id: String): JsSchemaDescriptor? =
            SchemaRegistry.getById(id)?.let { wrapSchemaDescriptor(it) }

        @JsStatic
        fun allDescriptors(): Array<JsSchemaDescriptor> =
            SchemaRegistry.allDescriptors().map { wrapSchemaDescriptor(it) }.toTypedArray()

        @JsStatic
        fun clear() {
            SchemaRegistry.clear()
        }
    }
}
