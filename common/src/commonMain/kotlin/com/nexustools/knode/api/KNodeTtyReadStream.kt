package com.nexustools.knode.api

import com.nexustools.knode.io.KNodeReadable

/**
 * Readable TTY stream supporting raw terminal mode.
 */
interface KNodeTtyReadStream : KNodeReadable {
    val isTTY: Boolean
    val isRaw: Boolean

    fun setRawMode(mode: Boolean): KNodeTtyReadStream
}
