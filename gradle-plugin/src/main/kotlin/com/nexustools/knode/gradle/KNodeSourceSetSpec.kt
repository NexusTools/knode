package com.nexustools.knode.gradle

import org.gradle.api.Action
import org.gradle.api.artifacts.dsl.DependencyHandler

/**
 * Dependency configuration block attached to a custom or built-in KMP source set via [KNodeSourceSetsConfig].
 */
open class KNodeSourceSetSpec {
    private val dependencyActions = mutableListOf<Action<DependencyHandler>>()
    private val extraKotlinSrcDirs = mutableListOf<Any>()
    private val extraResourceDirs = mutableListOf<Any>()

    open fun dependencies(action: Action<DependencyHandler>) {
        dependencyActions.add(action)
    }

    open fun kotlinSrcDir(path: Any) {
        extraKotlinSrcDirs.add(path)
    }

    open fun resourcesSrcDir(path: Any) {
        extraResourceDirs.add(path)
    }

    open fun configuredDependencyActions(): List<Action<DependencyHandler>> =
        dependencyActions.toList()

    open fun configuredKotlinSrcDirs(): List<Any> =
        extraKotlinSrcDirs.toList()

    open fun configuredResourceDirs(): List<Any> =
        extraResourceDirs.toList()
}
