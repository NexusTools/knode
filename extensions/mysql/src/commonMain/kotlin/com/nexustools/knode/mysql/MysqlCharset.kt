package com.nexustools.knode.mysql

/**
 * Common MySQL character set and collation identifiers transmitted during HandshakeResponse41 and ColumnDefinition41.
 */
enum class MysqlCharset(
    val id: Int,
    val collationName: String,
    val charsetName: String
) {
    LATIN1_SWEDISH_CI(8, "latin1_swedish_ci", "latin1"),
    ASCII_GENERAL_CI(11, "ascii_general_ci", "ascii"),
    UTF8_GENERAL_CI(33, "utf8_general_ci", "utf8"),
    UTF8MB4_GENERAL_CI(45, "utf8mb4_general_ci", "utf8mb4"),
    UTF8MB4_BIN(46, "utf8mb4_bin", "utf8mb4"),
    BINARY(63, "binary", "binary"),
    UTF8MB4_UNICODE_CI(224, "utf8mb4_unicode_ci", "utf8mb4"),
    UTF8MB4_0900_AI_CI(255, "utf8mb4_0900_ai_ci", "utf8mb4");

    companion object {
        fun fromId(id: Int): MysqlCharset? = entries.firstOrNull { it.id == id }
    }
}
