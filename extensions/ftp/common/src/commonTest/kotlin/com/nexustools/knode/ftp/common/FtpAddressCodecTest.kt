package com.nexustools.knode.ftp.common

import com.nexustools.knode.jest.dsl.JestSuiteNode
import com.nexustools.knode.jest.dsl.jestSuite

val ftpAddressCodecSuite: JestSuiteNode = jestSuite("FtpAddressCodec") {
    describe("PASV and PORT IPv4 address encoding and decoding") {
        it("encodes and decodes PASV tuples across 8-bit port boundaries") {
            val encoded = FtpAddressCodec.encodePasv("192.168.1.42", 50123)
            expect(encoded).toBe("192,168,1,42,195,203")

            val reply = FtpAddressCodec.formatPasvReply("127.0.0.1", 2121)
            expect(reply.code).toBe(227)
            val parsed = FtpAddressCodec.decodePasv(reply.message)
            expect(parsed).toEqual(FtpAddressCodec.Endpoint("127.0.0.1", 2121, family = 1))

            val portParsed = FtpAddressCodec.decodePort(FtpAddressCodec.encodePort("10.0.0.5", 65535))
            expect(portParsed).toEqual(FtpAddressCodec.Endpoint("10.0.0.5", 65535, family = 1))
        }

        it("rejects out-of-range octets and ports") {
            expect { FtpAddressCodec.encodePasv("999.0.0.1", 21) }.toThrow(FtpException::class)
            expect { FtpAddressCodec.encodePasv("127.0.0.1", 0) }.toThrow(FtpException::class)
            expect { FtpAddressCodec.decodePasv("invalid response text") }.toThrow(FtpException::class)
        }
    }

    describe("EPSV and EPRT RFC 2428 IPv4 and IPv6 endpoints") {
        it("encodes and decodes EPSV extended passive replies with default and custom delimiters") {
            val token = FtpAddressCodec.encodeEpsv(49152)
            expect(token).toBe("|||49152|")

            val reply = FtpAddressCodec.formatEpsvReply(49152)
            expect(reply.code).toBe(229)
            expect(FtpAddressCodec.decodeEpsv(reply.message)).toBe(49152)
            expect(FtpAddressCodec.decodeEpsv("229 Entering Extended Passive Mode (#1##61234#)")).toBe(61234)
        }

        it("encodes and decodes EPRT for IPv4 (family 1) and IPv6 (family 2)") {
            val ipv4Arg = FtpAddressCodec.encodeEprt("127.0.0.1", 5500)
            expect(ipv4Arg).toBe("|1|127.0.0.1|5500|")
            expect(FtpAddressCodec.decodeEprt(ipv4Arg))
                .toEqual(FtpAddressCodec.Endpoint("127.0.0.1", 5500, family = 1))

            val ipv6Arg = FtpAddressCodec.encodeEprt("2001:db8::42", 6001)
            expect(ipv6Arg).toBe("|2|2001:db8::42|6001|")
            expect(FtpAddressCodec.decodeEprt(ipv6Arg))
                .toEqual(FtpAddressCodec.Endpoint("2001:db8::42", 6001, family = 2))
        }
    }
}
