package com.nexustools.knode.schema

/**
 * Widget presentation hint for schema fields rendered by downstream UI frameworks.
 */
enum class SchemaWidgetHint {
    AUTO,
    SWITCH,
    CHECKBOX,
    SELECT_ZERO_ONE,
    EDITABLE_SELECT,
    SLIDER_WITH_FIELD,
    NUMBER_FIELD,
    STEPPER,
    ANGLE,
    PERCENT,
    FILE_PATH,
    FOLDER_PATH,
    COLOR,
    MULTILINE,
    SECRET
}
