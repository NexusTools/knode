package com.nexustools.knode.jest.gradle

import org.gradle.api.model.ObjectFactory
import org.gradle.api.provider.ListProperty
import org.gradle.api.provider.Property
import javax.inject.Inject

/**
 * Gradle DSL configuration block (`kjest { ... }`) controlling test registration, task naming,
 * discovery, filtering, snapshots, concurrency, JUnit XML reports, and coverage.
 */
abstract class KJestExtension @Inject constructor(objects: ObjectFactory) {
    val enabled: Property<Boolean> = objects.property(Boolean::class.java).convention(true)
    val taskPrefix: Property<String> = objects.property(String::class.java).convention("jest")
    val autoDiscoverSuites: Property<Boolean> = objects.property(Boolean::class.java).convention(true)
    val testNamePattern: Property<String> = objects.property(String::class.java)
    val testPathPattern: Property<String> = objects.property(String::class.java)
    val updateSnapshots: Property<Boolean> = objects.property(Boolean::class.java).convention(false)
    val bail: Property<Int> = objects.property(Int::class.java).convention(0)
    val verbose: Property<Boolean> = objects.property(Boolean::class.java).convention(false)
    val teamcity: Property<Boolean> = objects.property(Boolean::class.java).convention(false)
    val jsonReport: Property<Boolean> = objects.property(Boolean::class.java).convention(false)
    val htmlReport: Property<Boolean> = objects.property(Boolean::class.java).convention(false)
    val junitXmlEnabled: Property<Boolean> = objects.property(Boolean::class.java).convention(true)
    val forbidLegacyJUnit: Property<Boolean> = objects.property(Boolean::class.java).convention(true)
    val runInBand: Property<Boolean> = objects.property(Boolean::class.java).convention(false)
    val maxWorkers: Property<Int> = objects.property(Int::class.java).convention(4)
    val timeoutMs: Property<Long> = objects.property(Long::class.java).convention(5000L)
    val taskTimeoutSeconds: Property<Long> = objects.property(Long::class.java).convention(120L)
    val outputFile: Property<String> = objects.property(String::class.java)
    val snapshotDir: Property<String> = objects.property(String::class.java)
    val coverage: Property<Boolean> = objects.property(Boolean::class.java).convention(false)
    val sourceSetTreeName: Property<String> = objects.property(String::class.java).convention("jest")
    val allowLegacyTestSourceSets: Property<Boolean> = objects.property(Boolean::class.java).convention(false)
    val autoCreateCompilationTree: Property<Boolean> = objects.property(Boolean::class.java).convention(true)
    val allowSkipModifierSelfTests: Property<Boolean> = objects.property(Boolean::class.java).convention(false)
    val allowedSourceSetTreeSuffixes: ListProperty<String> = objects.listProperty(String::class.java).convention(emptyList())
    val extraSuiteFactoryPatterns: ListProperty<String> = objects.listProperty(String::class.java).convention(emptyList())
    val enforceAntiCheat: Property<Boolean> = objects.property(Boolean::class.java).convention(true)
    val enforceMainSourceHygiene: Property<Boolean> = objects.property(Boolean::class.java).convention(false)
    val autoAddJestCoreDependency: Property<Boolean> = objects.property(Boolean::class.java).convention(true)
    val androidBootstrapMainClass: Property<String> = objects.property(String::class.java)
    val androidExtraJvmArgs: ListProperty<String> = objects.listProperty(String::class.java).convention(emptyList())
    val nativeCoverage: Property<Boolean> = objects.property(Boolean::class.java).convention(false)
    val jsCoverage: Property<Boolean> = objects.property(Boolean::class.java).convention(false)
}
