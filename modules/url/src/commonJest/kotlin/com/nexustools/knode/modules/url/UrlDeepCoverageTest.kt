package com.nexustools.knode.modules.url

import com.nexustools.knode.exception.KNodeException
import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.jestSuite

@JestSuite("UrlDeepCoverage")
val urlDeepCoverageSuite = jestSuite("UrlDeepCoverage") {
    describe("URL, URLSearchParams, and DefaultUrlModule comprehensive edge cases") {
        it("validates origins, mutators, special/non-special schemes, and equality on URL") {
            expect(URL("https://example.com:443/path").origin).toBe("https://example.com")
            expect(URL("http://example.com:8080/path").origin).toBe("http://example.com:8080")
            expect(URL("ws://example.com:80/ws").origin).toBe("ws://example.com")
            expect(URL("ftp://example.com:21/pub").origin).toBe("ftp://example.com")
            expect(URL("blob:https://example.com/uuid-1").origin).toBe("https://example.com")
            expect(URL("blob:invalid-url").origin).toBe("null")
            expect(URL("mailto:user@example.com").origin).toBe("null")

            val u = URL("http://user:pass@example.com:8080/a/b?k=1#frag")
            expect(u.toJSON()).toBe(u.href)
            expect(u.toString()).toBe(u.href)
            expect(u == URL(u.href)).toBe(true)
            expect(u.hashCode()).toBe(URL(u.href).hashCode())

            // Protocol setter transitions & guards
            u.protocol = ""
            u.protocol = "123bad"
            u.protocol = "custom" // special -> non-special ignored
            expect(u.protocol).toBe("http:")
            u.protocol = "https"
            expect(u.protocol).toBe("https:")
            u.port = "443"
            expect(u.port).toBe("") // default port cleared
            u.port = "invalid"
            expect(u.port).toBe("")
            u.port = "70000"
            expect(u.port).toBe("")
            u.port = "8443"
            expect(u.port).toBe("8443")
            u.port = ""
            expect(u.port).toBe("")

            // Host, hostname, username, password mutators
            u.username = "alice@bob"
            u.password = "p:w/d"
            expect(u.username).toBe("alice%40bob")
            expect(u.password).toBe("p%3Aw%2Fd")
            u.host = "[2001:db8::1]:443"
            expect(u.host).toBe("[2001:db8::1]")
            u.hostname = "sub.example.org"
            expect(u.hostname).toBe("sub.example.org")

            // Pathname, search, hash setters + sync
            u.pathname = "\\foo\\bar\\..\\baz"
            expect(u.pathname).toBe("/foo/baz")
            u.search = "?a=hello world&b=1"
            expect(u.searchParams.get("a")).toBe("hello world")
            u.search = "?"
            expect(u.search).toBe("")
            expect(u.searchParams.size).toBe(0)
            u.hash = "#top section"
            expect(u.hash).toBe("#top%20section")
            u.hash = "#"
            expect(u.hash).toBe("")
            u.href = "https://other.example/new?x=9#z"
            expect(u.hostname).toBe("other.example")
            expect(u.searchParams.get("x")).toBe("9")

            // Opaque non-special URLs ignore host/pathname/credentials mutations
            val opaque = URL("mailto:alice@example.com?subject=hi#id")
            opaque.username = "ignored"
            opaque.password = "ignored"
            opaque.host = "ignored.com"
            opaque.hostname = "ignored.com"
            opaque.port = "80"
            opaque.pathname = "/ignored"
            expect(opaque.href).toBe("mailto:alice@example.com?subject=hi#id")
            expect(URL("urn://opaque.host/path").host).toBe("opaque.host")

            // Base URL relative resolutions
            expect(URL("http:sub/page", "http://example.com/dir/index.html").href)
                .toBe("http://example.com/dir/sub/page")
            expect(URL("", "https://example.com/a?b=1#c").href).toBe("https://example.com/a?b=1#c")
            expect(URL("#new", "https://example.com/a?b=1#c").href).toBe("https://example.com/a?b=1#new")
            expect(URL("?q=2#h", "https://example.com/a?b=1#c").href).toBe("https://example.com/a?q=2#h")
            expect(URL("//cdn.example.com/x", "https://example.com/a").href).toBe("https://cdn.example.com/x")

            expect(URL.canParse("https://example.com")).toBe(true)
            expect(URL.canParse("not a url")).toBe(false)
            expect { URL("/relative-only") }.toThrow(KNodeException::class)
            expect { URL("sub", "mailto:opaque@example.com") }.toThrow(KNodeException::class)
            expect { URL("https://") }.toThrow(KNodeException::class)
            expect { URL("https://user@") }.toThrow(KNodeException::class)
        }

        it("parses IPv4 shorthands, IPv6 forms, file URLs, and URLSearchParams") {
            expect(URL("http://2130706433/").hostname).toBe("127.0.0.1")
            expect(URL("http://127.1/").hostname).toBe("127.0.0.1")
            expect(URL("http://127.0.1/").hostname).toBe("127.0.0.1")
            expect(URL("http://0177.0.0.1/").hostname).toBe("127.0.0.1")
            expect(URL("http://0x7f.0x0.0x0.0x1/").hostname).toBe("127.0.0.1")
            expect(URL("http://127.0.0.1./").hostname).toBe("127.0.0.1")
            expect(URL("http://[::]/").host).toBe("[::]")
            expect(URL("http://[::ffff:192.0.2.128]/").host).toBe("[::ffff:c000:280]")
            expect(URL("http://[2001:db8:1:0:2:0:3:4]/").host).toBe("[2001:db8:1:0:2:0:3:4]")

            expect(URL.parse("http://[::1::2]/")).toBeNull()
            expect(URL.parse("http://[::ffff:256.0.0.1]/")).toBeNull()
            expect(URL.parse("http://[::ffff:01.0.0.1]/")).toBeNull()
            expect(URL.parse("http://[bad-v6]/")).toBeNull()
            expect(URL.parse("http://[]/")).toBeNull()
            expect(URL.parse("http://example.com/a/%2e%2e/b").toString()).toBe("http://example.com/b")

            // File URL variants
            expect(URL("file://localhost/etc/hosts").href).toBe("file:///etc/hosts")
            expect(URL("file:///C:/dir/../file.txt").href).toBe("file:///C:/file.txt")
            expect(URL("file:///C:/../../stay").href).toBe("file:///C:/stay")
            expect(URL("sub.txt", "file:///var/log/app.log").href).toBe("file:///var/log/sub.txt")

            val fileU = URL("file:///etc/hosts")
            fileU.protocol = "http" // allowed when host is empty
            expect(fileU.protocol).toBe("http:")
            val hostFileU = URL("file://fileserver/share")
            hostFileU.protocol = "http" // blocked when file URL has non-empty host
            expect(hostFileU.protocol).toBe("file:")

            // URLSearchParams constructors & mutators
            val fromPairs = URLSearchParams(listOf("b" to "2", "a" to "1", "b" to "3", "emoji" to "🚀"))
            val fromMap = URLSearchParams(mapOf("k" to "v"))
            expect(fromMap.get("k")).toBe("v")
            expect(fromPairs.has("b", "3")).toBe(true)
            expect(fromPairs.has("b", "99")).toBe(false)
            expect(fromPairs.getAll("b")).toEqual(listOf("2", "3"))
            fromPairs.set("b", "only")
            expect(fromPairs.getAll("b")).toEqual(listOf("only"))
            fromPairs.delete("b", "wrong")
            expect(fromPairs.has("b")).toBe(true)
            fromPairs.delete("b", "only")
            expect(fromPairs.has("b")).toBe(false)
            fromPairs.sort()
            expect(fromPairs.keys().first()).toBe("a")
            expect(fromPairs.values().isNotEmpty()).toBe(true)
            val seen = mutableListOf<String>()
            fromPairs.forEach { v, n, _ -> seen.add("$n=$v") }
            expect(seen.isNotEmpty()).toBe(true)
            expect(URLSearchParams.decodeFormComponent("%ZZ%E2%82%AC+🚀")).toBe("%ZZ€ 🚀")
        }

        it("covers DefaultUrlModule legacy parse/format/resolve, file paths, and IDNA") {
            val legacy = DefaultUrlModule.parse(
                "https://u:p@[::1]:8443/p/q?x=1&y=two#sec",
                parseQueryString = true
            )
            expect(legacy.protocol).toBe("https:")
            expect(legacy.auth).toBe("u:p")
            expect(legacy.hostname).toBe("::1")
            expect(legacy.port).toBe("8443")
            expect(legacy.pathname).toBe("/p/q")
            expect(legacy.query).toEqual(mapOf("x" to "1", "y" to "two"))
            expect(DefaultUrlModule.format(legacy)).toBe("https://u:p@[::1]:8443/p/q?x=1&y=two#sec")

            val slashesHost = DefaultUrlModule.parse("//example.org/foo", slashesDenoteHost = true)
            expect(slashesHost.hostname).toBe("example.org")
            expect(slashesHost.pathname).toBe("/foo")

            val formattedMap = DefaultUrlModule.format(
                LegacyUrlObject(
                    protocol = "HTTP",
                    hostname = "2001:db8::1",
                    port = "8080",
                    pathname = "/x",
                    query = mapOf("a" to "b c"),
                    hash = "h"
                )
            )
            expect(formattedMap).toBe("http://[2001:db8::1]:8080/x?a=b+c#h")

            expect(DefaultUrlModule.resolve("/dir/sub/page", "../other?k=1#f")).toBe("/dir/other?k=1#f")
            expect(DefaultUrlModule.resolve("/dir/page", "https://example.org/abs")).toBe("https://example.org/abs")

            val winOpts = FileUrlPathOptions(windows = true)
            val posixOpts = FileUrlPathOptions(windows = false)
            expect(DefaultUrlModule.fileURLToPath("file:///C:/Users/Test%20User/a.txt", winOpts))
                .toBe("C:\\Users\\Test User\\a.txt")
            expect(DefaultUrlModule.fileURLToPath("file://server/share/dir/f.txt", winOpts))
                .toBe("\\\\server\\share\\dir\\f.txt")
            expect(DefaultUrlModule.pathToFileURL("C:\\dir\\sub\\..\\f.txt", winOpts).href)
                .toBe("file:///C:/dir/f.txt")
            expect(DefaultUrlModule.pathToFileURL("\\\\server\\share\\a b.txt", winOpts).href)
                .toBe("file://server/share/a%20b.txt")
            expect(DefaultUrlModule.pathToFileURL("/tmp/a/../b%20c/", posixOpts).href)
                .toBe("file:///tmp/b%2520c/")
            expect(DefaultUrlModule.fileURLToPath("file:///tmp/b%20c", posixOpts))
                .toBe("/tmp/b c")

            expect { DefaultUrlModule.fileURLToPath("https://example.com/a", posixOpts) }.toThrow(KNodeException::class)
            expect { DefaultUrlModule.fileURLToPath("file://remotehost/a", posixOpts) }.toThrow(KNodeException::class)
            expect { DefaultUrlModule.fileURLToPath("file:///a%2Fb", posixOpts) }.toThrow(KNodeException::class)
            expect { DefaultUrlModule.fileURLToPath("file:///a%2Fb", winOpts) }.toThrow(KNodeException::class)
            expect { DefaultUrlModule.fileURLToPath("file:///ab/cd", winOpts) }.toThrow(KNodeException::class)
            expect { DefaultUrlModule.pathToFileURL("\\\\onlyhost", winOpts) }.toThrow(KNodeException::class)

            expect(DefaultUrlModule.domainToASCII("")).toBe("")
            expect(DefaultUrlModule.domainToASCII("example.com.")).toBe("example.com.")
            expect(DefaultUrlModule.domainToASCII("a..b")).toBe("")
            expect(DefaultUrlModule.domainToASCII("x".repeat(64) + ".com")).toBe("")
            expect(DefaultUrlModule.domainToASCII("ab--bad.com")).toBe("")
            expect(DefaultUrlModule.domainToUnicode("")).toBe("")
            expect(DefaultUrlModule.domainToUnicode("xn--bcher-kva.example")).toBe("bücher.example")

            // Additional URL edge branches: tab/newline stripping, IPv6 zero runs, IPv4 errors, IDNA, non-special schemes
            expect(URL("  \thttps://e\rx\na\tmple.com/a  ").href).toBe("https://example.com/a")
            expect(URL("https://bücher.example/p").hostname).toBe("xn--bcher-kva.example")
            expect(URL("http://[1:0:0:2:0:0:0:3]/").host).toBe("[1:0:0:2::3]")
            expect(URL("http://[1:2:3:4:5:6:7:8]/").host).toBe("[1:2:3:4:5:6:7:8]")
            expect(URL("http://[1:2:3:4:5:6:192.0.2.1]/").host).toBe("[1:2:3:4:5:6:c000:201]")
            expect(URL("http://example.com:/").port).toBe("")
            expect(URL("http://example.com:0/").port).toBe("0")
            expect(URL("#frag", "mailto:user@example.com").href).toBe("mailto:user@example.com#frag")
            expect(URL("//other/x", "http://a.com/b").href).toBe("http://other/x")
            expect(URL("//filesrv/share/a", "file:///etc/hosts").href).toBe("file://filesrv/share/a")
            expect(URL("file:///C|/dir/file.txt").href).toBe("file:///C:/dir/file.txt")
            expect(URL("file://C:/dir/file.txt").href).toBe("file:///C:/dir/file.txt")
            expect(URL("file:\\\\server\\share\\file.txt").href).toBe("file://server/share/file.txt")
            expect(URL("sub.txt", "file:///C:/dir/app.txt").href).toBe("file:///C:/dir/sub.txt")
            expect(URL("custom:/nonopaque/a/../b?q=1#f").pathname).toBe("/nonopaque/b")
            expect(URL("custom://user:pw@opaque%20host:9090/p").host).toBe("opaque%20host:9090")

            expect(URL.parse("http://[1:2:3:4:5:6:7:8:9]/")).toBeNull()
            expect(URL.parse("http://[1::2:]/")).toBeNull()
            expect(URL.parse("http://[1:2:3:4:5:6:7:192.0.2.1]/")).toBeNull()
            expect(URL.parse("http://[::ffff:1.2.3]/")).toBeNull()
            expect(URL.parse("http://[::1]extra/")).toBeNull()
            expect(URL.parse("http://[::1]:bad/")).toBeNull()
            expect(URL.parse("http://256.1.1.1/")).toBeNull()
            expect(URL.parse("http://127.08/")).toBeNull()
            expect(URL.parse("http://1.2.3.4.5/")).toBeNull()
            expect(URL.parse("http://1.2.9999999/")).toBeNull()
            expect(URL.parse("https://bad host/")).toBeNull()
            expect(URL.parse("custom://bad[host/")).toBeNull()
            expect(URL.parse("a", "not-a-valid-base")).toBeNull()

            // SearchParams bidirectional sync + mutator no-op paths
            val mut = URL("http://example.com:80/a/b")
            mut.protocol = "ws"
            expect(mut.protocol).toBe("ws:")
            mut.host = "[bad"
            mut.hostname = ""
            mut.search = "k=v"
            mut.hash = "sec"
            expect(mut.href).toBe("ws://example.com/a/b?k=v#sec")
            mut.searchParams.append("z", "9")
            expect(mut.search).toBe("?k=v&z=9")
            mut.searchParams.delete("k")
            mut.searchParams.delete("z")
            expect(mut.search).toBe("")
            expect { mut.href = "relative-invalid" }.toThrow(KNodeException::class)

            // Additional DefaultUrlModule paths
            expect(DefaultUrlModule.format(LegacyUrlObject(protocol = "mailto", slashes = false, pathname = "a@b", query = "s=1", hash = "#h")))
                .toBe("mailto:a@b?s=1#h")
            expect(DefaultUrlModule.format(LegacyUrlObject(protocol = "http:", query = emptyMap<String, String>(), pathname = "/")))
                .toBe("http:/")
            expect(DefaultUrlModule.parse("   mailto:u@e.com?x=1&&#f   ", parseQueryString = true).pathname).toBe("u@e.com")
            val unclosedIpv6 = DefaultUrlModule.parse("https://[::1/p")
            expect(unclosedIpv6.hostname).toBe("[::1")
            expect(unclosedIpv6.pathname).toBe("/p")
            expect(DefaultUrlModule.parse("https://hostonly").hostname).toBe("hostonly")
            expect(DefaultUrlModule.fileURLToPath(URL("file:///tmp/x"), posixOpts)).toBe("/tmp/x")
            expect(DefaultUrlModule.pathToFileURL("C:", winOpts).href).toBe("file:///C:/")
            expect(DefaultUrlModule.pathToFileURL("rel/sub", posixOpts).href).toContain("/rel/sub")
        }
    }
}
