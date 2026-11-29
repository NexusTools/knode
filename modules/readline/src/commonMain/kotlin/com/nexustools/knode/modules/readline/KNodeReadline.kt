package com.nexustools.knode.modules.readline

import com.nexustools.knode.api.KNodeReadlineInterface
import com.nexustools.knode.api.KNodeReadlineModule
import com.nexustools.knode.api.KNodeTtyWriteStream
import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.io.KNodeDisposable
import com.nexustools.knode.io.KNodeReadable
import com.nexustools.knode.io.KNodeWritable
import com.nexustools.knode.loop.KNodeEventLoop
import com.nexustools.knode.model.KNodeReadlineOptions

/**
 * Built-in `node:readline` module implementation providing line-buffered [ReadlineInterface],
 * `readline/promises`, cursor/clear ANSI operations, and keypress event parsing.
 */
object KNodeReadline : KNodeReadlineModule {
    val promises: ReadlinePromises
        get() = ReadlinePromises

    override fun createInterface(options: KNodeReadlineOptions): KNodeReadlineInterface =
        ReadlineInterface(options, KNodeEventLoop.current())

    override fun clearLine(stream: KNodeWritable, dir: Int): Boolean {
        if (stream is KNodeTtyWriteStream) {
            return stream.clearLine(dir)
        }
        val code = when {
            dir < 0 -> "\u001B[1K"
            dir > 0 -> "\u001B[0K"
            else -> "\u001B[2K"
        }
        return stream.write(KNodeBuffer.from(code))
    }

    override fun clearScreenDown(stream: KNodeWritable): Boolean {
        if (stream is KNodeTtyWriteStream) {
            return stream.clearScreenDown()
        }
        return stream.write(KNodeBuffer.from("\u001B[0J"))
    }

    override fun cursorTo(stream: KNodeWritable, x: Int, y: Int?): Boolean {
        if (stream is KNodeTtyWriteStream) {
            return stream.cursorTo(x, y)
        }
        val col = (x.coerceAtLeast(0)) + 1
        val seq = if (y == null) {
            "\u001B[${col}G"
        } else {
            val row = (y.coerceAtLeast(0)) + 1
            "\u001B[${row};${col}H"
        }
        return stream.write(KNodeBuffer.from(seq))
    }

    override fun moveCursor(stream: KNodeWritable, dx: Int, dy: Int): Boolean {
        if (stream is KNodeTtyWriteStream) {
            return stream.moveCursor(dx, dy)
        }
        val sb = StringBuilder()
        if (dx < 0) sb.append("\u001B[${-dx}D")
        else if (dx > 0) sb.append("\u001B[${dx}C")
        if (dy < 0) sb.append("\u001B[${-dy}A")
        else if (dy > 0) sb.append("\u001B[${dy}B")
        if (sb.isEmpty()) return true
        return stream.write(KNodeBuffer.from(sb.toString()))
    }

    fun emitKeypressEvents(
        stream: KNodeReadable,
        onKeypress: (str: String?, key: KeyEvent) -> Unit
    ): KNodeDisposable {
        return stream.onData { chunk ->
            val text = chunk.toString()
            parseKeySequence(text, onKeypress)
        }
    }

    private fun parseKeySequence(
        text: String,
        onKeypress: (str: String?, key: KeyEvent) -> Unit
    ) {
        var i = 0
        while (i < text.length) {
            val ch = text[i]
            if (ch == '\u001B' && i + 2 < text.length && text[i + 1] == '[') {
                val code = text[i + 2]
                val seq = text.substring(i, i + 3)
                val name = when (code) {
                    'A' -> "up"
                    'B' -> "down"
                    'C' -> "right"
                    'D' -> "left"
                    'H' -> "home"
                    'F' -> "end"
                    else -> "escape"
                }
                onKeypress(null, KeyEvent(sequence = seq, name = name))
                i += 3
                continue
            }
            if (ch == '\u001B' && i + 1 < text.length) {
                val next = text[i + 1]
                val seq = text.substring(i, i + 2)
                onKeypress(next.toString(), KeyEvent(sequence = seq, name = next.lowercase(), meta = true))
                i += 2
                continue
            }
            when (ch) {
                '\r' -> onKeypress("\r", KeyEvent(sequence = "\r", name = "return"))
                '\n' -> onKeypress("\n", KeyEvent(sequence = "\n", name = "enter"))
                '\t' -> onKeypress("\t", KeyEvent(sequence = "\t", name = "tab"))
                '\u0008', '\u007F' -> onKeypress(null, KeyEvent(sequence = ch.toString(), name = "backspace"))
                '\u001B' -> onKeypress(null, KeyEvent(sequence = "\u001B", name = "escape"))
                else -> {
                    val code = ch.code
                    if (code in 1..26) {
                        val letter = ('a'.code + code - 1).toChar().toString()
                        onKeypress(ch.toString(), KeyEvent(sequence = ch.toString(), name = letter, ctrl = true))
                    } else {
                        val s = ch.toString()
                        val upper = ch in 'A'..'Z'
                        onKeypress(s, KeyEvent(sequence = s, name = s.lowercase(), shift = upper))
                    }
                }
            }
            i++
        }
    }
}
