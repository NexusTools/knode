package com.nexustools.knode.api

import com.nexustools.knode.io.KNodeDisposable
import com.nexustools.knode.io.KNodeWritable

/**
 * Writable TTY stream exposing terminal dimensions, cursor control, and color depth.
 */
interface KNodeTtyWriteStream : KNodeWritable {
    val isTTY: Boolean
    val columns: Int
    val rows: Int

    fun clearLine(dir: Int): Boolean
    fun clearScreenDown(): Boolean
    fun cursorTo(x: Int, y: Int? = null): Boolean
    fun moveCursor(dx: Int, dy: Int): Boolean
    fun getColorDepth(): Int
    fun hasColors(count: Int = 16): Boolean
    fun onResize(listener: () -> Unit): KNodeDisposable
}
