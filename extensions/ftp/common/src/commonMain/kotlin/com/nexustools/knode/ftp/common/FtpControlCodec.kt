package com.nexustools.knode.ftp.common

import com.nexustools.knode.buffer.KNodeBuffer

/**
 * Incremental streaming parser and encoder for CRLF FTP commands and single/multi-line replies
 * with Telnet IAC (`0xFF`) escaping and unescaping.
 */
class FtpControlCodec {
    private val rawByteStash = mutableListOf<Byte>()
    private var telnetIacState = 0
    private val lineStash = ArrayDeque<String>()

    private var activeMultilineCode: Int? = null
    private val multilineBuffer = mutableListOf<String>()

    fun feed(buffer: KNodeBuffer) {
        feed(buffer.toByteArray())
    }

    fun feed(text: String) {
        feed(text.encodeToByteArray())
    }

    fun feed(bytes: ByteArray, offset: Int = 0, length: Int = bytes.size - offset) {
        val end = offset + length
        for (i in offset until end) {
            val b = bytes[i].toInt() and 0xFF
            when (telnetIacState) {
                1 -> {
                    when (b) {
                        IAC -> {
                            appendByte(IAC.toByte())
                            telnetIacState = 0
                        }
                        WILL, WONT, DO, DONT -> {
                            telnetIacState = 2
                        }
                        else -> {
                            // 2-byte Telnet command (IP, DM, AYT, etc.) consumed
                            telnetIacState = 0
                        }
                    }
                }
                2 -> {
                    // Option byte for 3-byte Telnet negotiation
                    telnetIacState = 0
                }
                else -> {
                    if (b == IAC) {
                        telnetIacState = 1
                    } else {
                        appendByte(b.toByte())
                    }
                }
            }
        }
    }

    private fun appendByte(byte: Byte) {
        if (byte == '\n'.code.toByte()) {
            val lineLen = if (rawByteStash.isNotEmpty() && rawByteStash.last() == '\r'.code.toByte()) {
                rawByteStash.size - 1
            } else {
                rawByteStash.size
            }
            val lineBytes = ByteArray(lineLen) { idx -> rawByteStash[idx] }
            rawByteStash.clear()
            lineStash.addLast(lineBytes.decodeToString())
        } else {
            rawByteStash.add(byte)
        }
    }

    fun drainBufferedLeftoverBytes(): ByteArray {
        if (lineStash.isEmpty() && rawByteStash.isEmpty()) return ByteArray(0)
        val out = mutableListOf<Byte>()
        while (lineStash.isNotEmpty()) {
            val line = lineStash.removeFirst()
            for (b in line.encodeToByteArray()) out.add(b)
            out.add('\r'.code.toByte())
            out.add('\n'.code.toByte())
        }
        if (rawByteStash.isNotEmpty()) {
            out.addAll(rawByteStash)
            rawByteStash.clear()
        }
        return out.toByteArray()
    }

    fun drainCommands(): List<FtpCommand> {
        if (lineStash.isEmpty()) return emptyList()
        val commands = mutableListOf<FtpCommand>()
        while (lineStash.isNotEmpty()) {
            val line = lineStash.removeFirst()
            if (line.isNotEmpty()) {
                commands.add(FtpCommand.parse(line))
            }
        }
        return commands
    }

    fun drainReplies(): List<FtpReply> {
        if (lineStash.isEmpty()) return emptyList()
        val replies = mutableListOf<FtpReply>()
        while (lineStash.isNotEmpty()) {
            val line = lineStash.removeFirst()
            val currentCode = activeMultilineCode
            if (currentCode == null) {
                if (line.length < 3 || !line[0].isDigit() || !line[1].isDigit() || !line[2].isDigit()) {
                    throw FtpException("Malformed FTP reply line: '$line'")
                }
                val code = line.substring(0, 3).toInt()
                val separator = if (line.length > 3) line[3] else ' '
                val text = if (line.length > 4) line.substring(4) else ""
                if (separator == '-') {
                    activeMultilineCode = code
                    multilineBuffer.clear()
                    multilineBuffer.add(text)
                } else {
                    replies.add(FtpReply.single(code, text))
                }
            } else {
                val expectedPrefix = currentCode.toString().padStart(3, '0')
                val isClosingLine = line.startsWith(expectedPrefix) &&
                    (line.length == 3 || line[3] == ' ')
                if (isClosingLine) {
                    val lastText = if (line.length > 4) line.substring(4) else ""
                    multilineBuffer.add(lastText)
                    val completedLines = multilineBuffer.toList()
                    multilineBuffer.clear()
                    activeMultilineCode = null
                    replies.add(FtpReply(currentCode, completedLines, completedLines.joinToString("\n")))
                } else {
                    multilineBuffer.add(line)
                }
            }
        }
        return replies
    }

    fun reset() {
        rawByteStash.clear()
        lineStash.clear()
        multilineBuffer.clear()
        activeMultilineCode = null
        telnetIacState = 0
    }

    companion object {
        private const val IAC = 255
        private const val DONT = 254
        private const val DO = 253
        private const val WONT = 252
        private const val WILL = 251

        fun encodeCommand(command: FtpCommand): ByteArray =
            escapeTelnetIac(command.serialize().encodeToByteArray())

        fun encodeCommand(verb: String, argument: String? = null): ByteArray =
            encodeCommand(FtpCommand(verb, argument))

        fun encodeReply(reply: FtpReply): ByteArray =
            escapeTelnetIac(reply.format().encodeToByteArray())

        fun encodeReply(code: Int, message: String): ByteArray =
            encodeReply(FtpReply.single(code, message))

        fun encodeMultilineReply(code: Int, lines: List<String>): ByteArray =
            encodeReply(FtpReply(code, lines))

        fun encodeAbortSequence(): ByteArray =
            byteArrayOf(0xFF.toByte(), 0xF4.toByte(), 0xFF.toByte(), 0xF2.toByte()) +
                encodeCommand(FtpCommand.ABOR)

        fun escapeTelnetIac(raw: ByteArray): ByteArray {
            var iacCount = 0
            for (b in raw) {
                if ((b.toInt() and 0xFF) == IAC) iacCount++
            }
            if (iacCount == 0) return raw
            val out = ByteArray(raw.size + iacCount)
            var idx = 0
            for (b in raw) {
                out[idx++] = b
                if ((b.toInt() and 0xFF) == IAC) {
                    out[idx++] = IAC.toByte()
                }
            }
            return out
        }
    }
}
