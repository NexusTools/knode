package com.nexustools.knode.gradle

/**
 * Configuration for `knode:jest` multiplatform test integration and execution timeouts.
 */
open class KNodeTestingConfig {
    /**
     * Enables automatic `project(":jest:core")` / `com.nexustools.knode.jest:core` test wiring.
     */
    open var enabled: Boolean = true

    /**
     * Applies the `:jest:gradle-plugin` (`com.nexustools.knode.jest`) conventions automatically if available.
     */
    open var useJestPlugin: Boolean = true

    /**
     * Timeout for individual Jest test runs in milliseconds.
     */
    open var perTestTimeoutMs: Long = 30_000L

    /**
     * Aggregate Gradle test task timeout in seconds.
     */
    open var testTimeoutSeconds: Long = 120L

    /**
     * Fails the build if legacy `org.junit` or `kotlin.test` imports appear in configured test sources.
     */
    open var forbidLegacyJUnit: Boolean = true
}
