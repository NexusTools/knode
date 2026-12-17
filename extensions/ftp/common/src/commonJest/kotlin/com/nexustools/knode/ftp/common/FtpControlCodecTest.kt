package com.nexustools.knode.ftp.common

import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.JestSuiteNode
import com.nexustools.knode.jest.dsl.jestSuite

@JestSuite
val ftpControlCodecSuite: JestSuiteNode = jestSuite("FtpControlCodec") {
    describe("FTP command and reply codec") {
        it("parses single-line and multi-line replies split across arbitrary byte chunks") {
            val codec = FtpControlCodec()
            expect(codec.drainReplies()).toHaveLength(0)
            expect(codec.drainCommands()).toHaveLength(0)
            expect(codec.drainBufferedLeftoverBytes().size).toBe(0)

            // Feed 1 byte at a time across a 220- multiline banner with embedded "220 " line
            val bannerReply = FtpReply(220, listOf("Welcome", "220 embedded line", "Ready"))
            val wireBanner = FtpControlCodec.encodeReply(bannerReply)
            for (b in wireBanner) {
                codec.feed(byteArrayOf(b))
            }
            val bannerOut = codec.drainReplies()
            expect(bannerOut).toHaveLength(1)
            expect(bannerOut[0].code).toBe(220)
            expect(bannerOut[0].lines).toEqual(listOf("Welcome", " 220 embedded line", "Ready"))

            codec.feed("211-Features:\r")
            expect(codec.drainReplies()).toHaveLength(0)

            codec.feed("\n EPSV\r\n UTF8\r\n MLSD\r\n211\r\n257 \"/pub\" is")
            val firstBatch = codec.drainReplies()
            expect(firstBatch).toHaveLength(1)
            expect(firstBatch[0].code).toBe(211)
            expect(firstBatch[0].lines).toEqual(listOf("Features:", " EPSV", " UTF8", " MLSD", ""))
            expect(firstBatch[0].isPositiveCompletion).toBeTruthy()

            codec.feed(KNodeBuffer.from(" current directory\n"))
            val secondBatch = codec.drainReplies()
            expect(secondBatch).toHaveLength(1)
            expect(secondBatch[0].code).toBe(257)
            expect(secondBatch[0].message).toContain("\"/pub\"")
        }

        it("rejects invalid reply codes and handles reset cleanly") {
            val codec = FtpControlCodec()
            codec.feed("XYZ invalid\r\n")
            expect { codec.drainReplies() }.toThrow(FtpException::class)

            codec.reset()
            codec.feed("22\r\n")
            expect { codec.drainReplies() }.toThrow(FtpException::class)

            codec.reset()
            codec.feed("200")
            codec.reset()
            expect(codec.drainBufferedLeftoverBytes().size).toBe(0)
        }

        it("parses commands, ignores blank lines, and strips Telnet IAC control sequences while preserving 0xFF literals") {
            val codec = FtpControlCodec()
            val abortWire = FtpControlCodec.encodeAbortSequence()
            codec.feed(abortWire)

            val cmds = codec.drainCommands()
            expect(cmds).toHaveLength(1)
            expect(cmds[0].canonicalVerb).toBe(FtpCommand.ABOR)

            val custom = FtpControlCodec.encodeCommand("cwd", "/folder name")
            codec.feed(custom)
            val cmds2 = codec.drainCommands()
            expect(cmds2).toHaveLength(1)
            expect(cmds2[0].canonicalVerb).toBe("CWD")
            expect(cmds2[0].argument).toBe("/folder name")

            // IAC WILL/WONT/DO/DONT (3-byte), IAC NOP (2-byte), IAC IAC (escaped 0xFF), and blank lines
            val withIacOpt = byteArrayOf(
                0xFF.toByte(), 0xFB.toByte(), 0x01.toByte(),
                0xFF.toByte(), 0xFC.toByte(), 0x03.toByte(),
                0xFF.toByte(), 0xFD.toByte(), 0x05.toByte(),
                0xFF.toByte(), 0xFE.toByte(), 0x06.toByte(),
                0xFF.toByte(), 0xF1.toByte(),
                0x0D, 0x0A
            ) + FtpControlCodec.encodeCommand("RETR", "file\u00FFname") +
                "NOOP\r\n".encodeToByteArray()
            codec.feed(withIacOpt)
            val cmds3 = codec.drainCommands()
            expect(cmds3.map { it.canonicalVerb }).toEqual(listOf("RETR", "NOOP"))

            // Direct IAC escaping check
            val rawWithFf = byteArrayOf(0x41, 0xFF.toByte(), 0x42)
            val escaped = FtpControlCodec.escapeTelnetIac(rawWithFf)
            expect(escaped.contentEquals(byteArrayOf(0x41, 0xFF.toByte(), 0xFF.toByte(), 0x42))).toBe(true)
            val codecEsc = FtpControlCodec()
            codecEsc.feed(escaped)
            expect(codecEsc.drainBufferedLeftoverBytes().contentEquals(rawWithFf)).toBe(true)
        }

        it("drains buffered unparsed lines and partial bytes cleanly for TLS upgrade handoff") {
            val codec = FtpControlCodec()
            codec.feed("AUTH TLS\r\nEXTRA_LINE\r\nCLIENT_HELLO_PART")
            val leftoverAll = codec.drainBufferedLeftoverBytes()
            expect(leftoverAll.decodeToString()).toBe("AUTH TLS\r\nEXTRA_LINE\r\nCLIENT_HELLO_PART")
        }

        it("encodes replies via static helpers and formats empty-line replies") {
            val single = FtpControlCodec.encodeReply(200, "OK")
            expect(single.decodeToString()).toBe("200 OK\r\n")

            val multi = FtpControlCodec.encodeMultilineReply(214, listOf("Help line 1", "Help end"))
            expect(multi.decodeToString()).toBe("214-Help line 1\r\n214 Help end\r\n")

            val empty = FtpReply(200, emptyList())
            expect(empty.format()).toBe("200 \r\n")
        }
    }
}
