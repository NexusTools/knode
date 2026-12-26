package com.nexustools.knode.modules.zlib

internal enum class ZlibStreamKind {
    GZIP,
    GUNZIP,
    DEFLATE,
    INFLATE,
    DEFLATE_RAW,
    INFLATE_RAW,
    BROTLI_COMPRESS,
    BROTLI_DECOMPRESS,
    ZSTD_COMPRESS,
    ZSTD_DECOMPRESS
}
