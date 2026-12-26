@file:OptIn(ExperimentalJsExport::class)

package com.nexustools.knode.schema.js

import com.nexustools.knode.schema.dsl.ObjectSchemaBuilder

@JsExport
@JsName("ObjectSchemaBuilder")
open class JsObjectSchemaBuilder(
    id: String,
    title: String = "",
    description: String? = null,
    version: Int = 1
) : JsSchemaBuilderNodeScope() {
    @JsExport.Ignore
    override val rawScope: ObjectSchemaBuilder = ObjectSchemaBuilder(
        id = id,
        title = title,
        description = description,
        version = version
    )

    fun section(
        id: String,
        title: String = id,
        description: String? = null,
        icon: String? = null
    ) {
        rawScope.section(
            id = id,
            title = title,
            description = description,
            icon = icon
        )
    }

    fun preset(
        id: String,
        label: String = id,
        description: String? = null,
        values: dynamic = null
    ) {
        rawScope.preset(
            id = id,
            label = label,
            description = description,
            values = jsToKotlinMap(values)
        )
    }

    fun build(): JsObjectSchema = wrapObjectSchema(rawScope.build())
}
