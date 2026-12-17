package com.nexustools.knode.modules.url

import com.nexustools.knode.api.KNodeUrlModule
import com.nexustools.knode.api.KNodeUrlObject
import com.nexustools.knode.api.KNodeUrlSearchParams
import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.jestSuite
import com.nexustools.knode.runtime.KNodeModuleId
import com.nexustools.knode.runtime.KNodeModuleRegistry

private class FakeUrlModule : KNodeUrlModule {
    override fun parseUrl(input: String, base: String?): KNodeUrlObject = URL("https://fake.test/$input")
    override fun createSearchParams(init: String): KNodeUrlSearchParams = URLSearchParams("fake=$init")
    override fun format(url: KNodeUrlObject): String = "fake-fmt:${url.href}"
    override fun fileURLToPath(url: String): String = "/fake/path/$url"
    override fun pathToFileURL(path: String): KNodeUrlObject = URL("file:///fake/$path")
    override fun domainToASCII(domain: String): String = "ascii:$domain"
    override fun domainToUnicode(domain: String): String = "unicode:$domain"
}

@JestSuite("UrlJsDelegation")
val urlJsDelegationSuite = jestSuite("UrlJsDelegation") {
    afterEach { KNodeModuleRegistry.clear() }

    describe("UrlJsDelegation") {
        it("fallsBackWhenUnregisteredOrSelfAndDelegatesWhenRegistered") {
            expect(KNodeUrl.parseUrl("https://example.com/a").pathname).toBe("/a")
            expect(KNodeUrl.parse("https://example.com/a").pathname).toBe("/a")
            expect(KNodeUrl.format(LegacyUrlObject(protocol = "https:", hostname = "a.com", pathname = "/"))).toBe("https://a.com/")
            expect(KNodeUrl.resolve("https://a.com/x/y", "../z")).toBe("https://a.com/z")
            expect(KNodeUrl.fileURLToPath("file:///tmp/x", FileUrlPathOptions(windows = false))).toBe("/tmp/x")
            expect(KNodeUrl.fileURLToPath(URL("file:///tmp/x"), FileUrlPathOptions(windows = false))).toBe("/tmp/x")
            expect(KNodeUrl.pathToFileURL("/tmp/x", FileUrlPathOptions(windows = false)).href).toBe("file:///tmp/x")

            KNodeModuleRegistry.registerProvider(KNodeUrlModuleProvider)
            expect(KNodeUrl.domainToASCII("example.com")).toBe("example.com")

            KNodeModuleRegistry.registerInstance(KNodeModuleId.URL, FakeUrlModule())
            val parsed = KNodeUrl.parseUrl("sub", null)
            expect(parsed.href).toBe("https://fake.test/sub")
            expect(KNodeUrl.createSearchParams("1").get("fake")).toBe("1")
            expect(KNodeUrl.format(parsed)).toBe("fake-fmt:https://fake.test/sub")
            expect(KNodeUrl.fileURLToPath("x")).toBe("/fake/path/x")
            expect(KNodeUrl.pathToFileURL("y").href).toBe("file:///fake/y")
            expect(KNodeUrl.domainToASCII("d")).toBe("ascii:d")
            expect(KNodeUrl.domainToUnicode("d")).toBe("unicode:d")
        }
    }
}
