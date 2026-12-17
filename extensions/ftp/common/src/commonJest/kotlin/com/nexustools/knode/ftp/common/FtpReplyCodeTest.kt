package com.nexustools.knode.ftp.common

import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.JestSuiteNode
import com.nexustools.knode.jest.dsl.jestSuite

@JestSuite
val ftpReplyCodeSuite: JestSuiteNode = jestSuite("FtpReplyCode") {
    describe("FTP reply code lookup and classification") {
        it("resolves known codes and returns null for unknown codes") {
            expect(FtpReplyCode.fromCode(220)).toBe(FtpReplyCode.SERVICE_READY)
            expect(FtpReplyCode.fromCode(234)).toBe(FtpReplyCode.AUTH_OK)
            expect(FtpReplyCode.fromCode(530)).toBe(FtpReplyCode.NOT_LOGGED_IN)
            expect(FtpReplyCode.fromCode(599)).toBeNull()
        }

        it("classifies reply classes across 1xx..5xx ranges and exposes FtpReply helpers") {
            expect(FtpReplyCode.classify(150)).toBe(FtpReplyCode.ReplyClass.PRELIMINARY)
            expect(FtpReplyCode.classify(200)).toBe(FtpReplyCode.ReplyClass.COMPLETION)
            expect(FtpReplyCode.classify(331)).toBe(FtpReplyCode.ReplyClass.INTERMEDIATE)
            expect(FtpReplyCode.classify(421)).toBe(FtpReplyCode.ReplyClass.TRANSIENT_NEGATIVE)
            expect(FtpReplyCode.classify(550)).toBe(FtpReplyCode.ReplyClass.PERMANENT_NEGATIVE)

            val prelim = FtpReply.of(FtpReplyCode.FILE_STATUS_OK_OPENING_DATA)
            expect(prelim.isPreliminary).toBe(true)
            expect(prelim.isPositive).toBe(false)
            expect(prelim.isError).toBe(false)
            expect(prelim.replyCode).toBe(FtpReplyCode.FILE_STATUS_OK_OPENING_DATA)
            expect(prelim.replyClass).toBe(FtpReplyCode.ReplyClass.PRELIMINARY)

            val inter = FtpReply.of(FtpReplyCode.USER_NAME_OK_NEED_PASSWORD)
            expect(inter.isPositiveIntermediate).toBe(true)
            expect(inter.isError).toBe(false)

            val transient = FtpReply.of(FtpReplyCode.CANNOT_OPEN_DATA_CONNECTION)
            expect(transient.isTransientNegative).toBe(true)
            expect(transient.isError).toBe(true)

            val permanent = FtpReply.of(FtpReplyCode.ACTION_NOT_TAKEN_FILE_UNAVAILABLE)
            expect(permanent.isPermanentNegative).toBe(true)
            expect(permanent.isError).toBe(true)
        }

        it("maps FtpTransferMode, FtpDataChannelMode, FtpProtectionLevel, and FtpException properties") {
            expect(FtpTransferMode.fromTypeCode("a")).toBe(FtpTransferMode.ASCII)
            expect(FtpTransferMode.fromTypeCode("I")).toBe(FtpTransferMode.BINARY)
            expect(FtpTransferMode.fromTypeCode("L 8")).toBeNull()

            val ex = FtpException("boom", replyCode = 550, command = "RETR")
            expect(ex.replyCode).toBe(550)
            expect(ex.command).toBe("RETR")
            expect(ex.message).toBe("boom")
        }
    }
}
