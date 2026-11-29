package com.nexustools.knode.mysql

import com.nexustools.knode.exception.KNodeException

/**
 * Exception raised by MySQL protocol framing, authentication, queries, and connection pooling.
 */
open class MysqlException(
    message: String,
    val errorCode: Int = 0,
    val sqlState: String? = null,
    cause: Throwable? = null
) : KNodeException(
    message = message,
    code = if (errorCode != 0) "MYSQL_$errorCode" else "ERR_MYSQL",
    cause = cause
)
