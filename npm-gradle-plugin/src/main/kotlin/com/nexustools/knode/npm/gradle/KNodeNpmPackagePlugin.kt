package com.nexustools.knode.npm.gradle

import org.gradle.api.Plugin
import org.gradle.api.Project

/**
 * Gradle plugin (`com.nexustools.knode.npm`) registering the `knodeNpm` DSL extension
 * and configuring KNode Kotlin/JS modules for standalone npm packaging and verification.
 */
open class KNodeNpmPackagePlugin : Plugin<Project> {
    override fun apply(project: Project) {
        val config = project.extensions.findByType(KNodeNpmPackageConfig::class.java)
            ?: project.extensions.create(EXTENSION_NAME, KNodeNpmPackageConfig::class.java)

        project.afterEvaluate {
            if (config.enabled) {
                KNodeNpmPackageConfigurator.configure(project, config)
            }
        }
    }

    companion object {
        const val EXTENSION_NAME = "knodeNpm"
    }
}
