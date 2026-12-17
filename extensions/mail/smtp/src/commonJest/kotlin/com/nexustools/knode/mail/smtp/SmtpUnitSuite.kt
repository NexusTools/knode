package com.nexustools.knode.mail.smtp

import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.JestSuiteNode
import com.nexustools.knode.jest.dsl.jestSuite
import com.nexustools.knode.mail.common.MailException
import com.nexustools.knode.mail.common.MailMessage

@JestSuite
val smtpUnitSuite: JestSuiteNode = jestSuite("SmtpUnitSuite") {
    describe("SmtpResponse formatting and enhanced status code extraction") {
        it("formats single, empty, and multiline SMTP replies and classifies codes") {
            val ok = SmtpResponse.single(250, "2.0.0 Ok: queued")
            expect(ok.isPositive).toBe(true)
            expect(ok.isError).toBe(false)
            expect(ok.enhancedCode).toBe("2.0.0")
            expect(ok.format()).toBe("250 2.0.0 Ok: queued\r\n")

            val inter = SmtpResponse.single(334, "VXNlcm5hbWU6")
            expect(inter.isPositiveIntermediate).toBe(true)
            expect(inter.enhancedCode).toBeNull()

            val trans = SmtpResponse.single(451, "4.3.0 Temporary error")
            expect(trans.isTransientNegative).toBe(true)
            expect(trans.isError).toBe(true)
            expect(trans.enhancedCode).toBe("4.3.0")

            val perm = SmtpResponse(550, listOf("5.1.1 User unknown", "Try again"))
            expect(perm.isPermanentNegative).toBe(true)
            expect(perm.enhancedCode).toBe("5.1.1")
            expect(perm.format()).toBe("550-5.1.1 User unknown\r\n550 Try again\r\n")

            val empty = SmtpResponse(250, emptyList())
            expect(empty.format()).toBe("250 \r\n")
        }

        it("builds SmtpEnvelope from MailMessage and validates recipients") {
            val msg = MailMessage.Builder()
                .from("sender@example.com")
                .to("a@example.com")
                .cc("b@example.com")
                .bcc("c@example.com")
                .subject("Test")
                .text("Hi")
                .build()
            val env = SmtpEnvelope.fromMessage(msg)
            expect(env.mailFrom).toBe("sender@example.com")
            expect(env.rcptTo).toEqual(listOf("a@example.com", "b@example.com", "c@example.com"))

            val emptyMsg = MailMessage.Builder().from("s@example.com").subject("None").text("x").build()
            val emptyEnv = SmtpEnvelope.fromMessage(emptyMsg)
            expect(emptyEnv.rcptTo).toEqual(emptyList<String>())
        }
    }
}
