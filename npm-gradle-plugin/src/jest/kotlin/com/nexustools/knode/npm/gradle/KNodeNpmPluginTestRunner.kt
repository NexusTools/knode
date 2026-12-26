package com.nexustools.knode.npm.gradle

import kotlin.system.exitProcess

fun main() {
    KNodeNpmPackagePluginTest.runAll()
    val code = KNodeNpmPluginTestHarness.finishAndReport()
    exitProcess(code)
}
