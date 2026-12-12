package com.nexustools.knode.jest.gradle

import kotlin.system.exitProcess

fun main() {
    KJestTestDiscoveryTaskTest.runAll()
    KJestGradlePluginTest.runAll()
    KJestExecTaskTest.runAll()
    KJestSourceVerificationTaskTest.runAll()
    KJestV8CoverageConverterTest.runAll()
    val code = KJestPluginTestHarness.finishAndReport()
    exitProcess(code)
}
