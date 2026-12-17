package com.nexustools.knode.ftp.common

import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.JestSuiteNode
import com.nexustools.knode.jest.dsl.jestSuite

@JestSuite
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

        it("rejects out-of-range octets, malformed strings, and invalid ports") {
            expect { FtpAddressCodec.encodePasv("999.0.0.1", 21) }.toThrow(FtpException::class)
            expect { FtpAddressCodec.encodePasv("127.0.0", 21) }.toThrow(FtpException::class)
            expect { FtpAddressCodec.encodePasv("127.0.0.abc", 21) }.toThrow(FtpException::class)
            expect { FtpAddressCodec.encodePasv("127.0.0.1", 0) }.toThrow(FtpException::class)
            expect { FtpAddressCodec.encodePasv("127.0.0.1", 65536) }.toThrow(FtpException::class)
            expect { FtpAddressCodec.decodePasv("invalid response text") }.toThrow(FtpException::class)
            expect { FtpAddressCodec.decodePasv("227 (300,0,0,1,0,21)") }.toThrow(FtpException::class)
            expect { FtpAddressCodec.decodePasv("227 (127,0,0,1,300,21)") }.toThrow(FtpException::class)
            expect { FtpAddressCodec.decodePasv("227 (127,0,0,1,0,999)") }.toThrow(FtpException::class)
        }
    }

    describe("EPSV and EPRT RFC 2428 IPv4 and IPv6 endpoints") {
        it("encodes and decodes EPSV extended passive replies with default and custom delimiters") {
            val token = FtpAddressCodec.encodeEpsv(49152)
            expect(token).toBe("|||49152|")
            expect(FtpAddressCodec.encodeEpsv(1, '#')).toBe("###1#")

            val reply = FtpAddressCodec.formatEpsvReply(49152)
            expect(reply.code).toBe(229)
            expect(FtpAddressCodec.decodeEpsv(reply.message)).toBe(49152)
            expect(FtpAddressCodec.decodeEpsv("229 Entering Extended Passive Mode (#1##61234#)")).toBe(61234)
            expect(FtpAddressCodec.decodeEpsv("|||5000|")).toBe(5000)

            expect { FtpAddressCodec.encodeEpsv(0) }.toThrow(FtpException::class)
            expect { FtpAddressCodec.encodeEpsv(70000) }.toThrow(FtpException::class)
            expect { FtpAddressCodec.decodeEpsv("bad") }.toThrow(FtpException::class)
            expect { FtpAddressCodec.decodeEpsv("||123") }.toThrow(FtpException::class)
            expect { FtpAddressCodec.decodeEpsv("|||notaport|") }.toThrow(FtpException::class)
            expect { FtpAddressCodec.decodeEpsv("|||0|") }.toThrow(FtpException::class)
            expect { FtpAddressCodec.decodeEpsv("|||70000|") }.toThrow(FtpException::class)
        }

        it("encodes and decodes EPRT for IPv4 (family 1) and IPv6 (family 2) and rejects invalid syntax") {
            val ipv4Arg = FtpAddressCodec.encodeEprt("127.0.0.1", 5500)
            expect(ipv4Arg).toBe("|1|127.0.0.1|5500|")
            expect(FtpAddressCodec.decodeEprt(ipv4Arg))
                .toEqual(FtpAddressCodec.Endpoint("127.0.0.1", 5500, family = 1))

            val ipv6Arg = FtpAddressCodec.encodeEprt("2001:db8::42", 6001)
            expect(ipv6Arg).toBe("|2|2001:db8::42|6001|")
            expect(FtpAddressCodec.decodeEprt(ipv6Arg))
                .toEqual(FtpAddressCodec.Endpoint("2001:db8::42", 6001, family = 2))

            expect(FtpAddressCodec.encodeEprt("10.0.0.1", 8080, family = 1, delimiter = '#'))
                .toBe("#1#10.0.0.1#8080#")

            expect { FtpAddressCodec.encodeEprt("127.0.0.1", 21, family = 3) }.toThrow(FtpException::class)
            expect { FtpAddressCodec.encodeEprt("127.0.0.1", 0) }.toThrow(FtpException::class)
            expect { FtpAddressCodec.encodeEprt("127.0.0.1", 65536) }.toThrow(FtpException::class)

            expect { FtpAddressCodec.decodeEprt("|1|a|") }.toThrow(FtpException::class)
            expect { FtpAddressCodec.decodeEprt("|1|127.0.0.1") }.toThrow(FtpException::class)
            expect { FtpAddressCodec.decodeEprt("|x|127.0.0.1|21|") }.toThrow(FtpException::class)
            expect { FtpAddressCodec.decodeEprt("|3|127.0.0.1|21|") }.toThrow(FtpException::class)
            expect { FtpAddressCodec.decodeEprt("|1|   |21|") }.toThrow(FtpException::class)
            expect { FtpAddressCodec.decodeEprt("|1|127.0.0.1|abc|") }.toThrow(FtpException::class)
            expect { FtpAddressCodec.decodeEprt("|1|127.0.0.1|0|") }.toThrow(FtpException::class)
            expect { FtpAddressCodec.decodeEprt("|1|127.0.0.1|99999|") }.toThrow(FtpException::class)
        }
    }
}
