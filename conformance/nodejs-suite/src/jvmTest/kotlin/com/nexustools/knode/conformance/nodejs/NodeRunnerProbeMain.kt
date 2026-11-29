package com.nexustools.knode.conformance.nodejs

/**
 * Isolated JVM probe process entrypoint used strictly by harness self-tests to verify
 * [NodeOfficialTestSuiteRunner] environment isolation (`NODE_OPTIONS=""`, `TEST_SERIAL_ID`,
 * `NODE_TEST_DIR`), `1..0 # Skipped:` capture, and watchdog timeout termination without touching
 * or invoking host `node.exe`.
 */
object NodeRunnerProbeMain {
    @JvmStatic
    fun main(args: Array<String>) {
        val mode = args.firstOrNull() ?: "pass"
        when (mode) {
            "pass" -> {
                println("SERIAL=${System.getenv("TEST_SERIAL_ID")}")
                println("PARALLEL=${System.getenv("TEST_PARALLEL")}")
                println("NODE_OPTIONS=${System.getenv("NODE_OPTIONS")}")
                println("NODE_PATH_PRESENT=${System.getenv("NODE_PATH") != null}")
                println("NODE_TEST_DIR=${System.getenv("NODE_TEST_DIR")}")
                println("ARGS=${args.drop(1).joinToString(",")}")
            }
            "skip" -> {
                println("1..0 # Skipped: POSIX chmod semantics unavailable on host")
            }
            "fail" -> {
                System.err.println("AssertionError [ERR_ASSERTION]: deliberate probe failure")
                kotlin.system.exitProcess(1)
            }
            "sleep" -> {
                Thread.sleep(10_000L)
            }
            "golden" -> {
                println("node:assert:123")
                println("Error: expected mismatch demo")
            }
        }
    }
}
