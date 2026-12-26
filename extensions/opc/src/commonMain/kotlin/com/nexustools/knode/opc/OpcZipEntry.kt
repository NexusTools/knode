package com.nexustools.knode.opc

/**
 * Immutable PKZIP entry metadata and uncompressed payload.
 */
class OpcZipEntry(
    val path: String,
    data: ByteArray,
    val compressionMethod: Int = OpcCompressionAlgorithm.ZSTD.zipMethod,
    val crc32: UInt = OpcCrc32.compute(data),
    val compressedSize: Long = data.size.toLong(),
    val uncompressedSize: Long = data.size.toLong(),
    val dosTime: Int = 0,
    val dosDate: Int = DEFAULT_DOS_DATE
) {
    private val payload: ByteArray = data.copyOf()

    val data: ByteArray
        get() = payload.copyOf()

    fun copy(
        path: String = this.path,
        data: ByteArray = this.payload,
        compressionMethod: Int = this.compressionMethod,
        crc32: UInt = this.crc32,
        compressedSize: Long = this.compressedSize,
        uncompressedSize: Long = this.uncompressedSize,
        dosTime: Int = this.dosTime,
        dosDate: Int = this.dosDate
    ): OpcZipEntry = OpcZipEntry(
        path = path,
        data = data,
        compressionMethod = compressionMethod,
        crc32 = crc32,
        compressedSize = compressedSize,
        uncompressedSize = uncompressedSize,
        dosTime = dosTime,
        dosDate = dosDate
    )

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is OpcZipEntry) return false
        return path == other.path &&
            compressionMethod == other.compressionMethod &&
            crc32 == other.crc32 &&
            compressedSize == other.compressedSize &&
            uncompressedSize == other.uncompressedSize &&
            dosTime == other.dosTime &&
            dosDate == other.dosDate &&
            payload.contentEquals(other.payload)
    }

    override fun hashCode(): Int {
        var result = path.hashCode()
        result = 31 * result + payload.contentHashCode()
        result = 31 * result + compressionMethod
        result = 31 * result + crc32.hashCode()
        result = 31 * result + compressedSize.hashCode()
        result = 31 * result + uncompressedSize.hashCode()
        result = 31 * result + dosTime
        result = 31 * result + dosDate
        return result
    }

    companion object {
        const val DEFAULT_DOS_DATE: Int = 0x5421 // 2022-01-01
    }
}
