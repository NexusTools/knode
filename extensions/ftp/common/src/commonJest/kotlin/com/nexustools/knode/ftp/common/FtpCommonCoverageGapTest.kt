package com.nexustools.knode.ftp.common

import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.JestSuiteNode
import com.nexustools.knode.jest.dsl.expect
import com.nexustools.knode.jest.dsl.jestSuite

@JestSuite("FtpCommonCoverageGap")
val ftpCommonCoverageGapSuite: JestSuiteNode = jestSuite("FtpCommonCoverageGapTest") {

    it("covers FtpAddressCodec IPv6 EPRT/EPSV & errors, FtpCommand, FtpProtectionLevel, FtpReplyCode, and FtpListParser variants") {
        // EPSV & EPRT IPv4/IPv6
        expect(FtpAddressCodec.decodeEpsv("229 Entering Extended Passive Mode (|||61234|)")).toBe(61234)
        expect(FtpAddressCodec.encodeEprt("::1", 4040)).toBe("|2|::1|4040|")
        expect(FtpAddressCodec.decodeEprt("|2|::1|4040|")).toEqual(FtpAddressCodec.Endpoint("::1", 4040, family = 2))
        expect(FtpAddressCodec.encodeEprt("127.0.0.1", 5050)).toBe("|1|127.0.0.1|5050|")

        var badEprt = false
        try {
            FtpAddressCodec.decodeEprt("bad")
        } catch (err: FtpException) {
            badEprt = err.message?.isNotEmpty() == true
        }
        expect(badEprt).toBe(true)

        // Enums & model helpers
        for (prot in FtpProtectionLevel.entries) {
            expect(FtpProtectionLevel.fromProtCode(prot.protCode)).toBe(prot)
        }
        expect(FtpReplyCode.fromCode(220)).toBe(FtpReplyCode.SERVICE_READY)
        expect(FtpReplyCode.fromCode(9999)).toBeNull()

        val cmd = FtpCommand("APPE", "file.txt")
        expect(cmd.canonicalVerb).toBe("APPE")
        expect(cmd.argument).toBe("file.txt")

        // MLSD + DOS + Unix symlink list parsing
        val mlsdLine = "type=file;size=512;modify=20261214010203;unix.mode=0644; hello.txt"
        val mlsdEntry = FtpListParser.parseMlsxLine(mlsdLine)
        expect(mlsdEntry?.name).toBe("hello.txt")
        expect(mlsdEntry?.size).toBe(512L)
        expect(mlsdEntry?.type).toBe(FtpFileType.FILE)

        val dosLine = "12-14-26  01:02PM       <DIR>          subdir"
        val dosEntry = FtpListParser.parseDosLine(dosLine)
        expect(dosEntry?.name).toBe("subdir")
        expect(dosEntry?.type).toBe(FtpFileType.DIRECTORY)

        val symlinkLine = "lrwxrwxrwx 1 user group 11 Dec 14 01:02 linkname -> target.txt"
        val symEntry = FtpListParser.parseUnixLine(symlinkLine)
        expect(symEntry?.name).toBe("linkname")
        expect(symEntry?.type).toBe(FtpFileType.SYMLINK)
        expect(symEntry?.symlinkTarget).toBe("target.txt")
    }
}
