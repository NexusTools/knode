package com.nexustools.knode.mysql

/**
 * Result of a MySQL query or prepared statement execution containing metadata, decoded rows,
 * DML counters (`affectedRows`, `lastInsertId`), and any additional multi-result sets.
 */
data class MysqlResultSet(
    val columns: List<MysqlColumnDefinition> = emptyList(),
    val rows: List<MysqlRow> = emptyList(),
    val affectedRows: Long = 0L,
    val lastInsertId: Long = 0L,
    val serverStatus: Int = 0,
    val warningCount: Int = 0,
    val info: String = "",
    val moreResults: List<MysqlResultSet> = emptyList()
) {
    val size: Int get() = rows.size
    val isEmpty: Boolean get() = rows.isEmpty()
}
