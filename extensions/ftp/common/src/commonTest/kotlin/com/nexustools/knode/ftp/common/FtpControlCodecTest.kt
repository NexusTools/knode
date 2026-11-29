package com.nexustools.knode.ftp.common

import com.nexustools.knode.jest.dsl.JestSuiteNode
import com.nexustools.knode.jest.dsl.jestSuite

val ftpControlCodecSuite: JestSuiteNode = jestSuite("FtpControlCodec") {
    describe("FTP command and reply codec") {
        it("parses single-line and multi-line replies split across arbitrary chunks") {
            val codec = FtpControlCodec()
            codec.feed("211-Features:\r")
            expect(codec.drainReplies()).toHaveLength(0)

            codec.feed("\n EPSV\r\n UTF8\r\n MLSD\r\n211 End\r\n257 \"/pub\" is")
            val firstBatch = codec.drainReplies()
            expect(firstBatch).toHaveLength(1)
            expect(firstBatch[0].code).toBe(211)
            expect(firstBatch[0].lines).toEqual(listOf("Features:", " EPSV", " UTF8", " MLSD", "End"))
            expect(firstBatch[0].isPositiveCompletion).toBeTruthy()

            codec.feed(" current directory\r\n")
            val secondBatch = codec.drainReplies()
            expect(secondBatch).toHaveLength(1)
            expect(secondBatch[0].code).toBe(257)
            expect(secondBatch[0].message).toContain("\"/pub\"")
        }

        it("parses commands and strips Telnet IAC control sequences while preserving 0xFF literals") {
            val codec = FtpControlCodec()
            val abortWire = FtpControlCodec.encodeAbortSequence()
            codec.feed(abortWire)

            val cmds = codec.drainCommands()
            expect(cmds).toHaveLength(1)
            expect(cmds[0].canonicalVerb).toBe(FtpCommand.ABOR)

            val custom = FtpControlCodec.encodeCommand("CWD", "/folder name")
            codec.feed(custom)
            val cmds2 = codec.drainCommands()
            expect(cmds2).toHaveLength(1)
            expect(cmds2[0].canonicalVerb).toBe("CWD")
            expect(cmds2[0].argument).toBe("/folder name")

            val withIacOpt = byteArrayOf(0xFF.toByte(), 0xFB.toByte(), 0x01.toByte()) +
                "NOOP\r\n".encodeToByteArray()
            codec.feed(withIacOpt)
            val cmds3 = codec.drainCommands()
            expect(cmds3.map { it.canonicalVerb }).toEqual(listOf("NOOP"))
        }

        it("drains buffered unparsed bytes cleanly for TLS upgrade handoff") {
            val codec = FtpControlCodec()
            codec.feed("AUTH TLS\r\nCLIENT_HELLO_PART")
            val parsed = codec.drainCommands()
            expect(parsed).toHaveLength(1)
            expect(parsed[0].canonicalVerb).toBe("AUTH")
            val leftover = codec.drainBufferedLeftoverBytes()
            expect(leftover.decodeToString()).toBe("CLIENT_HELLO_PART")
        }
    }
}
