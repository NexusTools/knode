package com.nexustools.knode.schema

/**
 * Marks a Kotlin data/model class for compile-time schema descriptor generation
 * (`<ClassName>SchemaDescriptor`).
 */
@Target(AnnotationTarget.CLASS)
@Retention(AnnotationRetention.BINARY)
annotation class SchemaData(
    val id: String = "",
    val title: String = "",
    val description: String = ""
)
