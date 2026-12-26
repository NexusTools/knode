@file:OptIn(ExperimentalJsExport::class)

package com.nexustools.knode.schema.js

import com.nexustools.knode.schema.SchemaConstraintTarget

@JsExport
@JsName("SchemaConstraintTarget")
enum class JsSchemaConstraintTarget {
    MIN,
    MAX,
    STEP,
    DEFAULT_VALUE,
    OPTIONS,
    QUERY_FILTER,
    ITEM_SEPARATOR,
    VISIBLE,
    ENABLED,
    LABEL,
    PLACEHOLDER,
    DESCRIPTION,
    CUSTOM;

    @JsExport.Ignore
    fun toCommon(): SchemaConstraintTarget = SchemaConstraintTarget.valueOf(name)

    @JsExport.Ignore
    companion object {
        fun fromCommon(value: SchemaConstraintTarget): JsSchemaConstraintTarget = valueOf(value.name)
    }
}
