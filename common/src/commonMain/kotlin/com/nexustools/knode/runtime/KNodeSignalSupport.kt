package com.nexustools.knode.runtime

import com.nexustools.knode.exception.KNodeException

/**
 * Shared POSIX / Node.js signal parser and validator used across JVM, Android, Win32,
 * Darwin, and Linux process backends.
 */
object KNodeSignalSupport {
    private val KNOWN_LINUX_SIGNAL_NUMBERS: Map<String, Int> = mapOf(
        "SIGHUP" to 1,
        "SIGINT" to 2,
        "SIGQUIT" to 3,
        "SIGILL" to 4,
        "SIGTRAP" to 5,
        "SIGABRT" to 6,
        "SIGBUS" to 7,
        "SIGFPE" to 8,
        "SIGKILL" to 9,
        "SIGUSR1" to 10,
        "SIGSEGV" to 11,
        "SIGUSR2" to 12,
        "SIGPIPE" to 13,
        "SIGALRM" to 14,
        "SIGTERM" to 15,
        "SIGCHLD" to 17,
        "SIGCONT" to 18,
        "SIGSTOP" to 19,
        "SIGTSTP" to 20,
        "SIGWINCH" to 28
    )

    private val KNOWN_DARWIN_SIGNAL_NUMBERS: Map<String, Int> = mapOf(
        "SIGHUP" to 1,
        "SIGINT" to 2,
        "SIGQUIT" to 3,
        "SIGILL" to 4,
        "SIGTRAP" to 5,
        "SIGABRT" to 6,
        "SIGBUS" to 10,
        "SIGFPE" to 8,
        "SIGKILL" to 9,
        "SIGUSR1" to 30,
        "SIGSEGV" to 11,
        "SIGUSR2" to 31,
        "SIGPIPE" to 13,
        "SIGALRM" to 14,
        "SIGTERM" to 15,
        "SIGCHLD" to 20,
        "SIGCONT" to 19,
        "SIGSTOP" to 17,
        "SIGTSTP" to 18,
        "SIGWINCH" to 28
    )

    /**
     * Parses [signal] into a canonical POSIX signal number (using Darwin numbering when [darwin] is `true`,
     * or Linux/Android standard numbering otherwise), throwing `KNodeException(..., code = "ERR_UNKNOWN_SIGNAL")`
     * for unknown signal names or invalid numeric signals.
     */
    fun parsePosixSignalNumber(signal: String, darwin: Boolean = false): Int {
        val norm = signal.trim().uppercase()
        if (norm.isEmpty() || norm == "0") return 0
        val table = if (darwin) KNOWN_DARWIN_SIGNAL_NUMBERS else KNOWN_LINUX_SIGNAL_NUMBERS
        table[norm]?.let { return it }
        val numeric = norm.toIntOrNull()
        if (numeric != null && numeric in 0..64) {
            return numeric
        }
        throw KNodeException("Unknown POSIX signal: '$signal'", code = "ERR_UNKNOWN_SIGNAL")
    }
}
