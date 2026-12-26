package com.nexustools.knode.model

/**
 * Standard zlib flush, strategy, and compression level constants.
 */
object KNodeZlibConstants {
    const val Z_NO_FLUSH: Int = 0
    const val Z_PARTIAL_FLUSH: Int = 1
    const val Z_SYNC_FLUSH: Int = 2
    const val Z_FULL_FLUSH: Int = 3
    const val Z_FINISH: Int = 4
    const val Z_BLOCK: Int = 5

    const val Z_NO_COMPRESSION: Int = 0
    const val Z_BEST_SPEED: Int = 1
    const val Z_BEST_COMPRESSION: Int = 9
    const val Z_DEFAULT_COMPRESSION: Int = -1

    const val Z_FILTERED: Int = 1
    const val Z_HUFFMAN_ONLY: Int = 2
    const val Z_RLE: Int = 3
    const val Z_FIXED: Int = 4
    const val Z_DEFAULT_STRATEGY: Int = 0

    const val ZSTD_e_continue: Int = 0
    const val ZSTD_e_flush: Int = 1
    const val ZSTD_e_end: Int = 2

    const val ZSTD_CLEVEL_DEFAULT: Int = 3

    const val ZSTD_fast: Int = 1
    const val ZSTD_dfast: Int = 2
    const val ZSTD_greedy: Int = 3
    const val ZSTD_lazy: Int = 4
    const val ZSTD_lazy2: Int = 5
    const val ZSTD_btlazy2: Int = 6
    const val ZSTD_btopt: Int = 7
    const val ZSTD_btultra: Int = 8
    const val ZSTD_btultra2: Int = 9

    const val ZSTD_c_compressionLevel: Int = 100
    const val ZSTD_c_windowLog: Int = 101
    const val ZSTD_c_hashLog: Int = 102
    const val ZSTD_c_chainLog: Int = 103
    const val ZSTD_c_searchLog: Int = 104
    const val ZSTD_c_minMatch: Int = 105
    const val ZSTD_c_targetLength: Int = 106
    const val ZSTD_c_strategy: Int = 107
    const val ZSTD_c_enableLongDistanceMatching: Int = 160
    const val ZSTD_c_ldmHashLog: Int = 161
    const val ZSTD_c_ldmMinMatch: Int = 162
    const val ZSTD_c_ldmBucketSizeLog: Int = 163
    const val ZSTD_c_ldmHashRateLog: Int = 164
    const val ZSTD_c_contentSizeFlag: Int = 200
    const val ZSTD_c_checksumFlag: Int = 201
    const val ZSTD_c_dictIDFlag: Int = 202
    const val ZSTD_c_nbWorkers: Int = 400
    const val ZSTD_c_jobSize: Int = 401
    const val ZSTD_c_overlapLog: Int = 402

    const val ZSTD_d_windowLogMax: Int = 100

    const val ZSTD_error_no_error: Int = 0
    const val ZSTD_error_GENERIC: Int = 1
    const val ZSTD_error_prefix_unknown: Int = 10
    const val ZSTD_error_version_unsupported: Int = 12
    const val ZSTD_error_frameParameter_unsupported: Int = 14
    const val ZSTD_error_frameParameter_windowTooLarge: Int = 16
    const val ZSTD_error_corruption_detected: Int = 20
    const val ZSTD_error_checksum_wrong: Int = 22
    const val ZSTD_error_literals_headerWrong: Int = 24
    const val ZSTD_error_dictionary_corrupted: Int = 30
    const val ZSTD_error_dictionary_wrong: Int = 32
    const val ZSTD_error_dictionaryCreation_failed: Int = 34
    const val ZSTD_error_parameter_unsupported: Int = 40
    const val ZSTD_error_parameter_combination_unsupported: Int = 41
    const val ZSTD_error_parameter_outOfBound: Int = 42
    const val ZSTD_error_tableLog_tooLarge: Int = 44
    const val ZSTD_error_maxSymbolValue_tooLarge: Int = 46
    const val ZSTD_error_maxSymbolValue_tooSmall: Int = 48
    const val ZSTD_error_stabilityCondition_notRespected: Int = 50
    const val ZSTD_error_stage_wrong: Int = 60
    const val ZSTD_error_init_missing: Int = 62
    const val ZSTD_error_memory_allocation: Int = 64
    const val ZSTD_error_workSpace_tooSmall: Int = 66
    const val ZSTD_error_dstSize_tooSmall: Int = 70
    const val ZSTD_error_srcSize_wrong: Int = 72
    const val ZSTD_error_dstBuffer_null: Int = 74
    const val ZSTD_error_noForwardProgress_destFull: Int = 80
    const val ZSTD_error_noForwardProgress_inputEmpty: Int = 82
}
