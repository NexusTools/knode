package com.nexustools.knode.conformance

import com.nexustools.knode.KNode
import com.nexustools.knode.exception.KNodeException
import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.jestSuite
import com.nexustools.knode.modules.url.FileUrlPathOptions
import com.nexustools.knode.modules.url.KNodeUrl
import com.nexustools.knode.modules.url.URL
import com.nexustools.knode.runtime.KNodeModuleId
import com.nexustools.knode.runtime.KNodeModuleRegistry

@JestSuite("UrlConformance")
val urlConformanceSpec = jestSuite("UrlConformance") {
    beforeEach {
        KNodeModuleRegistry.clear()
        ConformancePlatformSupport.installRuntime()
    }

    afterEach {
        KNodeModuleRegistry.clear()
    }

    describe("node:url edge cases mirrored from test-whatwg-url-*.js and test-url-*.js") {
        it("parses WHATWG URL components, default port elision, relative base resolution, and URLSearchParams") {
            val urlMod = KNode.url
            expect(KNode.require(KNodeModuleId.URL.specifier)).toBe(urlMod)

            val parsed = urlMod.parseUrl("https://user:pass@Example.COM:443/a/b/../c?x=1&y=hello+world#sec")
            expect(parsed.protocol).toBe("https:")
            expect(parsed.username).toBe("user")
            expect(parsed.password).toBe("pass")
            expect(parsed.hostname).toBe("example.com")
            expect(parsed.port).toBe("")
            expect(parsed.origin).toBe("https://example.com")
            expect(parsed.pathname).toBe("/a/c")
            expect(parsed.hash).toBe("#sec")
            expect(parsed.searchParams.get("y")).toBe("hello world")

            parsed.searchParams.append("z", "3")
            parsed.searchParams.set("x", "9")
            expect(parsed.search).toBe("?x=9&y=hello+world&z=3")

            val rel = urlMod.parseUrl("../d?k=v", "https://example.com/one/two/three")
            expect(rel.href).toBe("https://example.com/one/d?k=v")

            expect(URL.canParse("https://[::1]:8080/test")).toBe(true)
            expect(URL.canParse("not a valid url")).toBe(false)
            expect(URL.parse("://bad")).toBeNull()
        }

        it("converts file URLs, IDNA domains, and legacy URL parse/format/resolve") {
            val urlMod = KNode.url
            expect(urlMod.domainToASCII("mañana.com")).toBe("xn--maana-pta.com")
            expect(urlMod.domainToUnicode("xn--maana-pta.com")).toBe("mañana.com")

            val posixFileUrl = KNodeUrl.pathToFileURL("/tmp/hello world.txt", FileUrlPathOptions(windows = false))
            expect(posixFileUrl.href).toBe("file:///tmp/hello%20world.txt")
            expect(KNodeUrl.fileURLToPath(posixFileUrl, FileUrlPathOptions(windows = false))).toBe("/tmp/hello world.txt")

            val winFileUrl = KNodeUrl.pathToFileURL("C:\\dir name\\file.txt", FileUrlPathOptions(windows = true))
            expect(winFileUrl.href).toBe("file:///C:/dir%20name/file.txt")
            expect(KNodeUrl.fileURLToPath(winFileUrl, FileUrlPathOptions(windows = true))).toBe("C:\\dir name\\file.txt")

            expect { urlMod.fileURLToPath("https://example.com/foo") }.toThrow(KNodeException::class)

            val legacy = KNodeUrl.parse("http://user@host.com:8080/p/a/t/h?query=string#hash", parseQueryString = true)
            expect(legacy.protocol).toBe("http:")
            expect(legacy.host).toBe("host.com:8080")
            expect(legacy.pathname).toBe("/p/a/t/h")
            expect(KNodeUrl.format(legacy)).toBe("http://user@host.com:8080/p/a/t/h?query=string#hash")
            expect(KNodeUrl.resolve("http://example.com/one", "./two")).toBe("http://example.com/two")
        }
    }
}
