package com.nexustools.knode.serial

import com.nexustools.knode.promise.KNodePromise

/**
 * Active open handle to an OS UART, USB-CDC, or WebSerial port supporting non-blocking
 * reads, writes, DTR/RTS modem control lines, and closing.
 */
interface SerialPortHandle {
    val portId: String
    val config: SerialConfig
    val isOpen: Boolean

    fun read(maxBytes: Int = 4096): KNodePromise<ByteArray>

    fun write(data: ByteArray): KNodePromise<Int>

    fun setDtr(enabled: Boolean): KNodePromise<Unit>

    fun setRts(enabled: Boolean): KNodePromise<Unit>

    fun close(): KNodePromise<Unit>
}
