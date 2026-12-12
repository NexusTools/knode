package com.nexustools.knode.schema.dsl

/**
 * DSL scope marker annotation for KNode's pure schema builder DSL.
 */
@DslMarker
@Target(AnnotationTarget.CLASS, AnnotationTarget.TYPE, AnnotationTarget.FUNCTION)
annotation class SchemaDslMarker
