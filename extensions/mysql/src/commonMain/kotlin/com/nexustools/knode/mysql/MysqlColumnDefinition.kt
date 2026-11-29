package com.nexustools.knode.mysql

/**
 * Column metadata decoded from a MySQL `ColumnDefinition41` packet.
 */
data class MysqlColumnDefinition(
    val catalog: String,
    val schema: String,
    val table: String,
    val orgTable: String,
    val name: String,
    val orgName: String,
    val characterSet: Int,
    val columnLength: Long,
    val columnType: MysqlColumnType,
    val flags: Int,
    val decimals: Int,
    val defaultValues: ByteArray? = null
) {
    val isNotNull: Boolean get() = (flags and NOT_NULL_FLAG) != 0
    val isPrimaryKey: Boolean get() = (flags and PRI_KEY_FLAG) != 0
    val isUnsigned: Boolean get() = (flags and UNSIGNED_FLAG) != 0
    val isBinary: Boolean get() = (flags and BINARY_FLAG) != 0 || characterSet == MysqlCharset.BINARY.id
    val isAutoIncrement: Boolean get() = (flags and AUTO_INCREMENT_FLAG) != 0

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is MysqlColumnDefinition) return false
        val defEq = when {
            defaultValues == null && other.defaultValues == null -> true
            defaultValues != null && other.defaultValues != null -> defaultValues.contentEquals(other.defaultValues)
            else -> false
        }
        return catalog == other.catalog &&
            schema == other.schema &&
            table == other.table &&
            orgTable == other.orgTable &&
            name == other.name &&
            orgName == other.orgName &&
            characterSet == other.characterSet &&
            columnLength == other.columnLength &&
            columnType == other.columnType &&
            flags == other.flags &&
            decimals == other.decimals &&
            defEq
    }

    override fun hashCode(): Int {
        var result = catalog.hashCode()
        result = 31 * result + schema.hashCode()
        result = 31 * result + table.hashCode()
        result = 31 * result + orgTable.hashCode()
        result = 31 * result + name.hashCode()
        result = 31 * result + orgName.hashCode()
        result = 31 * result + characterSet
        result = 31 * result + columnLength.hashCode()
        result = 31 * result + columnType.hashCode()
        result = 31 * result + flags
        result = 31 * result + decimals
        result = 31 * result + (defaultValues?.contentHashCode() ?: 0)
        return result
    }

    companion object {
        const val NOT_NULL_FLAG = 0x0001
        const val PRI_KEY_FLAG = 0x0002
        const val UNIQUE_KEY_FLAG = 0x0004
        const val MULTIPLE_KEY_FLAG = 0x0008
        const val BLOB_FLAG = 0x0010
        const val UNSIGNED_FLAG = 0x0020
        const val ZEROFILL_FLAG = 0x0040
        const val BINARY_FLAG = 0x0080
        const val ENUM_FLAG = 0x0100
        const val AUTO_INCREMENT_FLAG = 0x0200
        const val TIMESTAMP_FLAG = 0x0400
        const val SET_FLAG = 0x0800
    }
}
