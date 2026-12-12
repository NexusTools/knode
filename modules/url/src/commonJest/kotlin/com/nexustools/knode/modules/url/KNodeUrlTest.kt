package com.nexustools.knode.modules.url

import com.nexustools.knode.KNode
import com.nexustools.knode.exception.KNodeException
import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.jestSuite
import com.nexustools.knode.runtime.KNodeModuleId
import com.nexustools.knode.runtime.KNodeModuleRegistry

@JestSuite("KNodeUrl")
val knodeUrlSuite = jestSuite("KNodeUrl") {
    afterEach {
        KNodeModuleRegistry.clear()
    }

    describe("KNodeUrl") {
        it("whatwgUrlAndSearchParamsSyncAndResolveCorrectly") {
            val u = URL("https://user:pass@Example.COM:443/a/b/../c?x=1&y=hello+world#sec")
            expect(u.protocol).toBe("https:")
            expect(u.username).toBe("user")
            expect(u.password).toBe("pass")
            expect(u.hostname).toBe("example.com")
            expect(u.port).toBe("")
            expect(u.host).toBe("example.com")
            expect(u.origin).toBe("https://example.com")
            expect(u.pathname).toBe("/a/c")
            expect(u.search).toBe("?x=1&y=hello+world")
            expect(u.hash).toBe("#sec")
            expect(u.searchParams.get("y")).toBe("hello world")
            expect(u.toJSON()).toBe(u.href)
            expect(u.toString()).toBe(u.href)

            u.searchParams.append("z", "3")
            u.searchParams.set("x", "9")
            expect(u.search).toBe("?x=9&y=hello+world&z=3")

            u.search = "?alpha=a&alpha=b"
            expect(u.searchParams.getAll("alpha")).toEqual(listOf("a", "b"))

            val rel = URL("../d?k=v", "https://example.com/one/two/three")
            expect(rel.href).toBe("https://example.com/one/d?k=v")

            expect(URL.canParse("https://[::1]:8080/test")).toBe(true)
            expect(URL.canParse("not a valid url")).toBe(false)
            expect(URL.parse("://bad")).toBeNull()
        }

        it("urlSettersIdnaIpv4Ipv6OpaqueAndBlobUrlsWork") {
            // IDN hostname, whitespace/tab/newline trimming, default ports across special schemes
            val idn = URL(" \thttps://münchen.de:443/straße/%2e/sub/%2e%2e/end?a=b c#frag ment\n ")
            expect(idn.hostname).toBe("xn--mnchen-3ya.de")
            expect(idn.port).toBe("")
            expect(idn.pathname).toBe("/stra%C3%9Fe/end")
            expect(idn.search).toBe("?a=b%20c")
            expect(idn.hash).toBe("#frag%20ment")

            // Mutating all setters
            idn.protocol = "http"
            expect(idn.protocol).toBe("http:")
            idn.protocol = "custom:" // special -> non-special ignored
            expect(idn.protocol).toBe("http:")
            idn.protocol = "123invalid" // invalid scheme ignored
            expect(idn.protocol).toBe("http:")

            idn.username = "a:b@c"
            idn.password = "p/w?"
            expect(idn.username).toBe("a%3Ab%40c")
            expect(idn.password).toBe("p%2Fw%3F")

            idn.host = "[2001:0db8:0000:0000:0000:0000:0000:0001]:8080"
            expect(idn.host).toBe("[2001:db8::1]:8080")
            expect(idn.hostname).toBe("[2001:db8::1]")
            expect(idn.port).toBe("8080")

            idn.port = "80" // default port for http stripped
            expect(idn.port).toBe("")
            idn.port = "9090"
            expect(idn.port).toBe("9090")
            idn.port = "bad" // ignored
            expect(idn.port).toBe("9090")
            idn.port = "" // cleared
            expect(idn.port).toBe("")

            idn.hostname = "example.org"
            expect(idn.hostname).toBe("example.org")
            idn.pathname = "\\x\\y\\..\\z"
            expect(idn.pathname).toBe("/x/z")
            idn.search = ""
            expect(idn.search).toBe("")
            expect(idn.searchParams.size).toBe(0)
            idn.hash = "#"
            expect(idn.hash).toBe("")

            val copy = URL(idn.href)
            expect(copy).toEqual(idn)
            expect(copy.hashCode()).toBe(idn.hashCode())
            idn.href = "ws://localhost:80/socket"
            expect(idn.href).toBe("ws://localhost/socket")
            expect(idn.origin).toBe("ws://localhost")
            expect(copy).not.toEqual(idn)

            // IPv4 normalization (hex, octal, 1/2/3-part, trailing dot) & IPv6 with IPv4 mapped
            expect(URL("http://0x7f.0.0.1/").href).toBe("http://127.0.0.1/")
            expect(URL("http://0177.0.0.1/").href).toBe("http://127.0.0.1/")
            expect(URL("http://127.1/").href).toBe("http://127.0.0.1/")
            expect(URL("http://192.168.1/").href).toBe("http://192.168.0.1/")
            expect(URL("http://127.0.0.1./").href).toBe("http://127.0.0.1/")
            expect(URL("http://[::ffff:192.0.2.128]/").href).toBe("http://[::ffff:c000:280]/")
            expect(URL("http://[::ffff:192.0.2.128]/").hostname).toBe("[::ffff:c000:280]")

            // Non-special opaque & hierarchical, blob origin, file origin
            val mailto = URL("mailto:user@example.com?subject=hi#top")
            expect(mailto.origin).toBe("null")
            expect(mailto.pathname).toBe("user@example.com")
            mailto.host = "ignored.com" // opaque no-op
            mailto.pathname = "ignored"
            mailto.username = "ignored"
            mailto.port = "123"
            expect(mailto.pathname).toBe("user@example.com")
            expect(mailto.href).toBe("mailto:user@example.com?subject=hi#top")
            expect(URL("#end", mailto.href).href).toBe("mailto:user@example.com?subject=hi#end")

            val customHier = URL("custom://host:443/a/b/../c")
            expect(customHier.href).toBe("custom://host:443/a/c")
            expect(customHier.origin).toBe("null")

            val blobHttp = URL("blob:https://example.com:8443/550e8400-e29b")
            expect(blobHttp.origin).toBe("https://example.com:8443")
            val blobInvalid = URL("blob:not-a-special-origin")
            expect(blobInvalid.origin).toBe("null")
        }

        it("relativeBaseResolutionAndInvalidUrlErrorsAreEnforced") {
            val base = "https://example.com/dir/sub/page.html?a=1#old"
            expect(URL("", base).href).toBe(base)
            expect(URL("#new", base).href).toBe("https://example.com/dir/sub/page.html?a=1#new")
            expect(URL("?b=2#h", base).href).toBe("https://example.com/dir/sub/page.html?b=2#h")
            expect(URL("//other.org/x/y", base).href).toBe("https://other.org/x/y")
            expect(URL("/root", base).href).toBe("https://example.com/root")
            expect(URL("http:next", "http://example.com/dir/sub/old").href).toBe("http://example.com/dir/sub/next")

            // File URLs and relative resolution against file base
            val fileBase = URL("file:///C:/Users/alice/../../bob/doc.txt")
            expect(fileBase.href).toBe("file:///C:/bob/doc.txt")
            expect(fileBase.origin).toBe("null")
            expect(URL("notes.md", fileBase.href).href).toBe("file:///C:/bob/notes.md")
            val fileLocalhost = URL("file://localhost/tmp/a.txt")
            expect(fileLocalhost.hostname).toBe("")
            expect(fileLocalhost.pathname).toBe("/tmp/a.txt")
            val fileUnc = URL("file://fileserver/share/a.txt")
            expect(fileUnc.hostname).toBe("fileserver")
            fileUnc.protocol = "http:" // file with host cannot change protocol
            expect(fileUnc.protocol).toBe("file:")

            // Invalid URLs (WHATWG special-scheme slashes like http:///host collapse extra slashes, whereas http:// and http://:80/ fail)
            expect(URL("http:///missing-host").href).toBe("http://missing-host/")
            val invalidInputs = listOf(
                "relative/without/base",
                "http://",
                "http://:80/",
                "http://[::1::2]/",
                "http://[::1/",
                "http://[gggg::1]/",
                "http://[1:2:3]/",
                "http://[::ffff:999.0.0.1]/",
                "http://example.com:65536/",
                "http://example.com:abc/",
                "http://bad host.com/",
                "http://256.256.256.256/"
            )
            for (bad in invalidInputs) {
                var ex: KNodeException? = null
                try {
                    URL(bad)
                } catch (err: KNodeException) {
                    ex = err
                }
                expect(ex).toBeNotNull()
                expect(ex!!.code).toBe("ERR_INVALID_URL")
            }
            expect { URL("sub", "mailto:user@example.com") }.toThrow(KNodeException::class)
            expect { URL("/ok", "not a base") }.toThrow(KNodeException::class)
        }

        it("urlSearchParamsCoversAllMutationsSortingAndEncoding") {
            val fromEmpty = URLSearchParams()
            expect(fromEmpty.size).toBe(0)
            fromEmpty.append("b", "2")
            fromEmpty.append("a", "1")
            fromEmpty.append("a", "3")
            fromEmpty.append("c", "hello world!")
            expect(fromEmpty.has("a")).toBe(true)
            expect(fromEmpty.has("a", "3")).toBe(true)
            expect(fromEmpty.has("a", "99")).toBe(false)
            expect(fromEmpty.get("a")).toBe("1")
            expect(fromEmpty.get("missing")).toBeNull()
            expect(fromEmpty.getAll("a")).toEqual(listOf("1", "3"))

            fromEmpty.set("a", "updated")
            expect(fromEmpty.getAll("a")).toEqual(listOf("updated"))
            fromEmpty.set("d", "added")
            fromEmpty.sort()
            expect(fromEmpty.keys()).toEqual(listOf("a", "b", "c", "d"))
            expect(fromEmpty.values()).toEqual(listOf("updated", "2", "hello world!", "added"))

            val seen = mutableListOf<String>()
            fromEmpty.forEach { v, k, _ -> seen.add("$k=$v") }
            expect(seen.size).toBe(4)

            fromEmpty.delete("b", "wrong") // does not remove
            expect(fromEmpty.has("b")).toBe(true)
            fromEmpty.delete("b", "2")
            expect(fromEmpty.has("b")).toBe(false)
            fromEmpty.delete("d")
            expect(fromEmpty.toString()).toBe("a=updated&c=hello+world%21")

            val fromStr = URLSearchParams("?emptyKey&&flag&enc=%2B%25%F0%9F%9A%80")
            expect(fromStr.get("flag")).toBe("")
            expect(fromStr.get("enc")).toBe("+%🚀")
            expect(fromStr.size).toBe(3)

            val fromPairs = URLSearchParams(listOf("k" to "v1", "k" to "v2"))
            expect(fromPairs.getAll("k")).toEqual(listOf("v1", "v2"))

            val fromMap = URLSearchParams(mapOf("m1" to "x", "m2" to "y"))
            expect(fromMap.entries()).toEqual(listOf("m1" to "x", "m2" to "y"))
        }

        it("fileUrlPathLegacyAndDomainConversionsWork") {
            val posixUrl = KNodeUrl.pathToFileURL("/tmp/hello world.txt", FileUrlPathOptions(windows = false))
            expect(posixUrl.href).toBe("file:///tmp/hello%20world.txt")
            expect(KNodeUrl.fileURLToPath(posixUrl, FileUrlPathOptions(windows = false))).toBe("/tmp/hello world.txt")
            expect(KNodeUrl.fileURLToPath(posixUrl.href, FileUrlPathOptions(windows = false))).toBe("/tmp/hello world.txt")

            val relPosix = KNodeUrl.pathToFileURL("rel/../sub/file#1?.txt", FileUrlPathOptions(windows = false))
            expect(relPosix.href.startsWith("file:///")).toBe(true)
            expect(relPosix.href.endsWith("/sub/file%231%3F.txt")).toBe(true)

            val winUrl = KNodeUrl.pathToFileURL("C:\\dir name\\file.txt", FileUrlPathOptions(windows = true))
            expect(winUrl.href).toBe("file:///C:/dir%20name/file.txt")
            expect(KNodeUrl.fileURLToPath(winUrl, FileUrlPathOptions(windows = true))).toBe("C:\\dir name\\file.txt")

            val uncUrl = KNodeUrl.pathToFileURL("\\\\myserver\\share\\folder\\a.txt", FileUrlPathOptions(windows = true))
            expect(uncUrl.href).toBe("file://myserver/share/folder/a.txt")
            expect(KNodeUrl.fileURLToPath(uncUrl, FileUrlPathOptions(windows = true))).toBe("\\\\myserver\\share\\folder\\a.txt")

            expect {
                KNodeUrl.fileURLToPath("https://example.com/foo")
            }.toThrow(KNodeException::class)
            expect {
                KNodeUrl.fileURLToPath("file://remotehost/tmp/a", FileUrlPathOptions(windows = false))
            }.toThrow(KNodeException::class)
            expect {
                KNodeUrl.fileURLToPath("file:///tmp/a%2Fb", FileUrlPathOptions(windows = false))
            }.toThrow(KNodeException::class)
            expect {
                KNodeUrl.fileURLToPath("file:///C:/a%5Cb", FileUrlPathOptions(windows = true))
            }.toThrow(KNodeException::class)
            expect {
                KNodeUrl.fileURLToPath("file:///notdrive/a", FileUrlPathOptions(windows = true))
            }.toThrow(KNodeException::class)
            expect {
                KNodeUrl.pathToFileURL("\\\\onlyhost", FileUrlPathOptions(windows = true))
            }.toThrow(KNodeException::class)

            expect(KNodeUrl.domainToASCII("mañana.com")).toBe("xn--maana-pta.com")
            expect(KNodeUrl.domainToASCII("mañana.com.")).toBe("xn--maana-pta.com.")
            expect(KNodeUrl.domainToASCII("")).toBe("")
            expect(KNodeUrl.domainToASCII("bad..domain")).toBe("")
            expect(KNodeUrl.domainToASCII("a".repeat(64) + ".com")).toBe("")
            expect(KNodeUrl.domainToUnicode("xn--maana-pta.com")).toBe("mañana.com")
            expect(KNodeUrl.domainToUnicode("")).toBe("")

            val legacy = KNodeUrl.parse("http://user@host.com:8080/p/a/t/h?query=string&k=v#hash", parseQueryString = true)
            expect(legacy.protocol).toBe("http:")
            expect(legacy.host).toBe("host.com:8080")
            expect(legacy.pathname).toBe("/p/a/t/h")
            expect(KNodeUrl.format(legacy)).toBe("http://user@host.com:8080/p/a/t/h?query=string&k=v#hash")
            expect(KNodeUrl.format(KNodeUrl.parseUrl(legacy.href!!))).toBe("http://user@host.com:8080/p/a/t/h?query=string&k=v#hash")

            val legacyHostless = KNodeUrl.parse("//myhost:9000/abc?x=1", slashesDenoteHost = true)
            expect(legacyHostless.hostname).toBe("myhost")
            expect(legacyHostless.port).toBe("9000")
            val legacyIpv6 = KNodeUrl.parse("http://[2001:db8::1]:8443/v6", parseQueryString = false)
            expect(legacyIpv6.hostname).toBe("2001:db8::1")
            expect(legacyIpv6.port).toBe("8443")
            expect(KNodeUrl.format(legacyIpv6.copy(host = null))).toBe("http://[2001:db8::1]:8443/v6")
            expect(
                KNodeUrl.format(
                    LegacyUrlObject(
                        protocol = "https",
                        hostname = "example.com",
                        pathname = "/x",
                        query = mapOf("a" to "1", "b" to "2"),
                        hash = "h"
                    )
                )
            ).toBe("https://example.com/x?a=1&b=2#h")

            expect(KNodeUrl.resolve("http://example.com/one", "./two")).toBe("http://example.com/two")
            expect(KNodeUrl.resolve("/one/base", "./two")).toBe("/one/two")
            expect(KNodeUrl.resolve("/one/base", "https://other.org/path")).toBe("https://other.org/path")

            KNodeModuleRegistry.registerProvider(KNodeUrlModuleProvider)
            expect(KNode.url).toBe(KNodeUrl)
            expect(KNode.require(KNodeModuleId.URL.specifier)).toBe(KNodeUrl)
            expect(KNodeUrl.createSearchParams("a=1").toString()).toBe("a=1")
        }
    }
}
