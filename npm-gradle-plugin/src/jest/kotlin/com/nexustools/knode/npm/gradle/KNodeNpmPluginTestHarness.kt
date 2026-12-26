package com.nexustools.knode.npm.gradle

import java.io.File
import java.nio.file.Files

object KNodeNpmPluginTestHarness {
    private var passedCount = 0
    private var failedCount = 0
    private val failures = mutableListOf<String>()

    fun test(name: String, block: () -> Unit) {
        try {
            block()
            passedCount++
            println("  PASS: $name")
        } catch (t: Throwable) {
            failedCount++
            val msg = "$name -> ${t::class.simpleName}: ${t.message}"
            failures.add(msg)
            println("  FAIL: $msg")
            t.printStackTrace(System.out)
        }
    }

    fun assertTrue(condition: Boolean, message: String = "Expected condition to be true") {
        if (!condition) throw AssertionError(message)
    }

    fun assertFalse(condition: Boolean, message: String = "Expected condition to be false") {
        if (condition) throw AssertionError(message)
    }

    fun <T> assertEquals(expected: T, actual: T, message: String = "") {
        if (expected != actual) {
            val prefix = if (message.isNotEmpty()) "$message: " else ""
            throw AssertionError("${prefix}expected <$expected> but was <$actual>")
        }
    }

    fun assertNotNull(value: Any?, message: String = "Expected non-null value") {
        if (value == null) throw AssertionError(message)
    }

    fun assertNull(value: Any?, message: String = "Expected null value but got <$value>") {
        if (value != null) throw AssertionError(message)
    }

    fun assertContains(haystack: String, needle: String, message: String = "") {
        if (!haystack.contains(needle)) {
            val prefix = if (message.isNotEmpty()) "$message: " else ""
            throw AssertionError("${prefix}expected text to contain <$needle>\nActual:\n$haystack")
        }
    }

    fun assertNotContains(haystack: String, needle: String, message: String = "") {
        if (haystack.contains(needle)) {
            val prefix = if (message.isNotEmpty()) "$message: " else ""
            throw AssertionError("${prefix}expected text NOT to contain <$needle>\nActual:\n$haystack")
        }
    }

    inline fun <reified T : Throwable> assertFailsWith(block: () -> Unit): T {
        try {
            block()
        } catch (t: Throwable) {
            if (t is T) return t
            throw AssertionError("Expected ${T::class.simpleName}, but threw ${t::class.simpleName}: ${t.message}", t)
        }
        throw AssertionError("Expected ${T::class.simpleName} to be thrown, but nothing was thrown")
    }

    fun withTempDir(prefix: String = "knode-npm-plugin-test-", block: (File) -> Unit) {
        val dir = Files.createTempDirectory(prefix).toFile()
        try {
            block(dir)
        } finally {
            dir.deleteRecursively()
        }
    }

    fun finishAndReport(): Int {
        println("KNodeNpmPluginTestRunner summary: $passedCount passed, $failedCount failed")
        if (failures.isNotEmpty()) {
            System.err.println("Failures:")
            failures.forEach { System.err.println(" - $it") }
            return 1
        }
        return 0
    }
}
