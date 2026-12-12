package com.nexustools.knode.gradle

import org.gradle.api.Action

/**
 * DSL container exposing per-target source set blocks (`common`, `jvm`, `windows`, `macos`, `linux`,
 * `android`, `ios`, `ipados`, `web`, `nodejs`, plus test source sets) inside `knode { sourceSets { ... } }`.
 */
open class KNodeSourceSetsConfig {
    private val specsByName = linkedMapOf<String, KNodeSourceSetSpec>()

    open fun common(action: Action<KNodeSourceSetSpec>) = configure("commonMain", action)
    open fun commonTest(action: Action<KNodeSourceSetSpec>) = configure("commonTest", action)
    open fun commonJest(action: Action<KNodeSourceSetSpec>) = configure("commonJest", action)
    open fun system(action: Action<KNodeSourceSetSpec>) = configure("systemMain", action)
    open fun desktopCommon(action: Action<KNodeSourceSetSpec>) = configure("desktopCommonMain", action)
    open fun nativeDesktop(action: Action<KNodeSourceSetSpec>) = configure("nativeDesktopMain", action)
    open fun jvm(action: Action<KNodeSourceSetSpec>) = configure("jvmMain", action)
    open fun jvmTest(action: Action<KNodeSourceSetSpec>) = configure("jvmTest", action)
    open fun jvmJest(action: Action<KNodeSourceSetSpec>) = configure("jvmJest", action)
    open fun android(action: Action<KNodeSourceSetSpec>) = configure("androidMain", action)
    open fun androidHostTest(action: Action<KNodeSourceSetSpec>) = configure("androidHostTest", action)
    open fun androidJest(action: Action<KNodeSourceSetSpec>) = configure("androidJest", action)
    open fun nativeJest(action: Action<KNodeSourceSetSpec>) = configure("nativeJest", action)
    open fun appleJest(action: Action<KNodeSourceSetSpec>) = configure("appleJest", action)
    open fun webJest(action: Action<KNodeSourceSetSpec>) = configure("webJest", action)
    open fun mingwJest(action: Action<KNodeSourceSetSpec>) = configure("mingwJest", action)
    open fun linuxJest(action: Action<KNodeSourceSetSpec>) = configure("linuxJest", action)
    open fun windows(action: Action<KNodeSourceSetSpec>) = configure("mingwMain", action)
    open fun macos(action: Action<KNodeSourceSetSpec>) = configure("macosMain", action)
    open fun linux(action: Action<KNodeSourceSetSpec>) = configure("linuxMain", action)
    open fun ios(action: Action<KNodeSourceSetSpec>) = configure("iosMain", action)
    open fun ipados(action: Action<KNodeSourceSetSpec>) = configure("ipadosMain", action)
    open fun web(action: Action<KNodeSourceSetSpec>) = configure("webMain", action)
    open fun nodejs(action: Action<KNodeSourceSetSpec>) = configure("nodejsMain", action)

    open fun named(sourceSetName: String, action: Action<KNodeSourceSetSpec>) =
        configure(sourceSetName, action)

    open fun configuredSpecs(): Map<String, KNodeSourceSetSpec> =
        specsByName.toMap()

    protected fun configure(sourceSetName: String, action: Action<KNodeSourceSetSpec>) {
        val spec = specsByName.getOrPut(sourceSetName) { KNodeSourceSetSpec() }
        action.execute(spec)
    }
}
