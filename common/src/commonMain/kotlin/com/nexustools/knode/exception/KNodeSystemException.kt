package com.nexustools.knode.exception

/**
 * Typed system error mirroring Node.js `SystemError` diagnostics (`ENOENT`, `EACCES`, `ECONNREFUSED`, etc.).
 */
open class KNodeSystemException(
    override val code: String,
    val errno: Int,
    val syscall: String,
    val path: String? = null,
    val dest: String? = null,
    message: String = formatSystemErrorMessage(code, errno, syscall, path, dest),
    cause: Throwable? = null
) : KNodeException(message, cause, code)

private fun formatSystemErrorMessage(
    code: String,
    errno: Int,
    syscall: String,
    path: String?,
    dest: String?
): String = buildString {
    append(code)
    append(": ")
    append(syscall)
    append(" (errno=")
    append(errno)
    append(')')
    if (path != null) {
        append(", '")
        append(path)
        append('\'')
    }
    if (dest != null) {
        append(" -> '")
        append(dest)
        append('\'')
    }
}
