@file:OptIn(ExperimentalJsExport::class)

package com.nexustools.knode.schema.js

import com.nexustools.knode.schema.SchemaWidgetHint

@JsExport
@JsName("SchemaWidgetHint")
enum class JsSchemaWidgetHint {
    AUTO,
    SWITCH,
    CHECKBOX,
    SELECT_ZERO_ONE,
    SLIDER_WITH_FIELD,
    NUMBER_FIELD,
    STEPPER,
    ANGLE,
    PERCENT,
    FILE_PATH,
    FOLDER_PATH,
    COLOR,
    MULTILINE,
    SECRET;

    @JsExport.Ignore
    fun toCommon(): SchemaWidgetHint = SchemaWidgetHint.valueOf(name)

    @JsExport.Ignore
    companion object {
        fun fromCommon(value: SchemaWidgetHint): JsSchemaWidgetHint = valueOf(value.name)
    }
}
