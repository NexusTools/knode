package com.nexustools.knode.gradle.spi

/**
 * Optional adapter enabling framework plugins to bind a custom color model type (beyond plain hex
 * `String` or `Int`/`UInt` ARGB values) to generated `@SchemaData` descriptors without coupling
 * KNode to external UI color libraries.
 */
data class KNodeSchemaColorTypeAdapter(
    val simpleName: String,
    val qualifiedName: String,
    val defaultExpr: String,
    val nullableExprTemplate: (rawExpr: String, defaultRef: String) -> String,
    val nonNullExprTemplate: (rawExpr: String, defaultRef: String) -> String,
    val defaultHexTemplate: (defaultRef: String, isNullable: Boolean) -> String = { defaultRef, isNullable ->
        if (isNullable) "($defaultRef?.toString() ?: \"#000000\")" else "$defaultRef.toString()"
    },
    val fieldSpecExtraArgs: String = "",
    val toMapExprTemplate: ((instanceExpr: String, isNullable: Boolean) -> String)? = null
)
