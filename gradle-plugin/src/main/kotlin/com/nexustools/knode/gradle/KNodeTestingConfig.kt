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

    /**
     * Canonical task-name prefix for Jest tasks registered by [com.nexustools.knode.jest.gradle.KJestGradlePlugin].
     */
    open var taskPrefix: String = "jest"

    /**
     * Suppresses raw `jest*` task registration when a subclass plugin registers custom runner tasks.
     */
    open var suppressRawJestTasks: Boolean = false

    /**
     * Kotlin Multiplatform source set tree name used for Jest test compilations.
     */
    open var sourceSetTreeName: String = "jest"

    /**
     * Allows bridging legacy `*Test` source sets onto the `jest` compilation tree.
     */
    open var allowLegacyTestSourceSets: Boolean = false

    /**
     * Rejects skipped tests (`xit`/`it.skip`), `TODO()`, and tautological assertions in test sources.
     */
    open var enforceAntiCheat: Boolean = true

    /**
     * Enables static hygiene verification (`runCatching`, empty `catch (_: ...)`, CAS spinlocks,
     * `system()`/`popen()`) on `*Main`/`main` production sources when explicitly configured.
     * Defaults to `true` on `knode` modules and `false` on downstream projects.
     */
    open var enforceMainSourceHygiene: Boolean? = null

    /**
     * Automatically wires `com.nexustools.knode.jest:core` onto the `commonJest` / `jest` source set.
     */
    open var autoAddJestCoreDependency: Boolean = true

    /**
     * Enables aggregate coverage collection across JVM/Android/JS/Native Jest targets.
     */
    open var coverage: Boolean = false

    /**
     * Enables V8/CDP coverage collection for Node.js and Browser Jest targets.
     */
    open var jsCoverage: Boolean = false

    /**
     * Enables LLVM source-based coverage collection for Kotlin/Native Jest targets.
     */
    open var nativeCoverage: Boolean = false

    /**
     * Optional bootstrap main class override for Android host Jest execution.
     */
    open var androidBootstrapMainClass: String? = null

    /**
     * Extra JVM arguments passed to Android host Jest execution.
     */
    open var androidExtraJvmArgs: MutableList<String> = mutableListOf()
}
