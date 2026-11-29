package com.nexustools.knode.jest.dsl

/**
 * Marks a test class, object, top-level function, or top-level property as a Jest suite
 * for compile-time discovery by `:jest:gradle-plugin`.
 */
@Target(
    AnnotationTarget.CLASS,
    AnnotationTarget.FUNCTION,
    AnnotationTarget.PROPERTY
)
@Retention(AnnotationRetention.RUNTIME)
annotation class JestSuite(
    val name: String = ""
)
