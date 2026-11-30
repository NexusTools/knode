package com.nexustools.knode.modules.url

import com.nexustools.knode.KNode
import com.nexustools.knode.exception.KNodeException
import com.nexustools.knode.runtime.KNodeModuleId
import com.nexustools.knode.runtime.KNodeModuleRegistry
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

class KNodeUrlTest {
    @AfterTest
    fun tearDown() {
        KNodeModuleRegistry.clear()
    }

    @Test
    fun whatwgUrlAndSearchParamsSyncAndResolveCorrectly() {
        val u = URL("https://user:pass@Example.COM:443/a/b/../c?x=1&y=hello+world#sec")
        assertEquals("https:", u.protocol)
        assertEquals("user", u.username)
        assertEquals("pass", u.password)
        assertEquals("example.com", u.hostname)
        assertEquals("", u.port)
        assertEquals("example.com", u.host)
        assertEquals("https://example.com", u.origin)
        assertEquals("/a/c", u.pathname)
        assertEquals("?x=1&y=hello+world", u.search)
        assertEquals("#sec", u.hash)
        assertEquals("hello world", u.searchParams.get("y"))
        assertEquals(u.href, u.toJSON())
        assertEquals(u.href, u.toString())

        u.searchParams.append("z", "3")
        u.searchParams.set("x", "9")
        assertEquals("?x=9&y=hello+world&z=3", u.search)

        u.search = "?alpha=a&alpha=b"
        assertEquals(listOf("a", "b"), u.searchParams.getAll("alpha"))

        val rel = URL("../d?k=v", "https://example.com/one/two/three")
        assertEquals("https://example.com/one/d?k=v", rel.href)

        assertTrue(URL.canParse("https://[::1]:8080/test"))
        assertFalse(URL.canParse("not a valid url"))
        assertNull(URL.parse("://bad"))
    }

    @Test
    fun urlSettersIdnaIpv4Ipv6OpaqueAndBlobUrlsWork() {
        // IDN hostname, whitespace/tab/newline trimming, default ports across special schemes
        val idn = URL(" \thttps://münchen.de:443/straße/%2e/sub/%2e%2e/end?a=b c#frag ment\n ")
        assertEquals("xn--mnchen-3ya.de", idn.hostname)
        assertEquals("", idn.port)
        assertEquals("/stra%C3%9Fe/end", idn.pathname)
        assertEquals("?a=b%20c", idn.search)
        assertEquals("#frag%20ment", idn.hash)

        // Mutating all setters
        idn.protocol = "http"
        assertEquals("http:", idn.protocol)
        idn.protocol = "custom:" // special -> non-special ignored
        assertEquals("http:", idn.protocol)
        idn.protocol = "123invalid" // invalid scheme ignored
        assertEquals("http:", idn.protocol)

        idn.username = "a:b@c"
        idn.password = "p/w?"
        assertEquals("a%3Ab%40c", idn.username)
        assertEquals("p%2Fw%3F", idn.password)

        idn.host = "[2001:0db8:0000:0000:0000:0000:0000:0001]:8080"
        assertEquals("[2001:db8::1]:8080", idn.host)
        assertEquals("[2001:db8::1]", idn.hostname)
        assertEquals("8080", idn.port)

        idn.port = "80" // default port for http stripped
        assertEquals("", idn.port)
        idn.port = "9090"
        assertEquals("9090", idn.port)
        idn.port = "bad" // ignored
        assertEquals("9090", idn.port)
        idn.port = "" // cleared
        assertEquals("", idn.port)

        idn.hostname = "example.org"
        assertEquals("example.org", idn.hostname)
        idn.pathname = "\\x\\y\\..\\z"
        assertEquals("/x/z", idn.pathname)
        idn.search = ""
        assertEquals("", idn.search)
        assertEquals(0, idn.searchParams.size)
        idn.hash = "#"
        assertEquals("", idn.hash)

        val copy = URL(idn.href)
        assertEquals(idn, copy)
        assertEquals(idn.hashCode(), copy.hashCode())
        idn.href = "ws://localhost:80/socket"
        assertEquals("ws://localhost/socket", idn.href)
        assertEquals("ws://localhost", idn.origin)
        assertNotEquals(idn, copy)

        // IPv4 normalization (hex, octal, 1/2/3-part, trailing dot) & IPv6 with IPv4 mapped
        assertEquals("http://127.0.0.1/", URL("http://0x7f.0.0.1/").href)
        assertEquals("http://127.0.0.1/", URL("http://0177.0.0.1/").href)
        assertEquals("http://127.0.0.1/", URL("http://127.1/").href)
        assertEquals("http://192.168.0.1/", URL("http://192.168.1/").href)
        assertEquals("http://127.0.0.1/", URL("http://127.0.0.1./").href)
        assertEquals("http://[::ffff:c000:280]/", URL("http://[::ffff:192.0.2.128]/").href)
        assertEquals("[::ffff:c000:280]", URL("http://[::ffff:192.0.2.128]/").hostname)

        // Non-special opaque & hierarchical, blob origin, file origin
        val mailto = URL("mailto:user@example.com?subject=hi#top")
        assertEquals("null", mailto.origin)
        assertEquals("user@example.com", mailto.pathname)
        mailto.host = "ignored.com" // opaque no-op
        mailto.pathname = "ignored"
        mailto.username = "ignored"
        mailto.port = "123"
        assertEquals("user@example.com", mailto.pathname)
        assertEquals("mailto:user@example.com?subject=hi#top", mailto.href)
        assertEquals("mailto:user@example.com?subject=hi#end", URL("#end", mailto.href).href)

        val customHier = URL("custom://host:443/a/b/../c")
        assertEquals("custom://host:443/a/c", customHier.href)
        assertEquals("null", customHier.origin)

        val blobHttp = URL("blob:https://example.com:8443/550e8400-e29b")
        assertEquals("https://example.com:8443", blobHttp.origin)
        val blobInvalid = URL("blob:not-a-special-origin")
        assertEquals("null", blobInvalid.origin)
    }

    @Test
    fun relativeBaseResolutionAndInvalidUrlErrorsAreEnforced() {
        val base = "https://example.com/dir/sub/page.html?a=1#old"
        assertEquals(base, URL("", base).href)
        assertEquals("https://example.com/dir/sub/page.html?a=1#new", URL("#new", base).href)
        assertEquals("https://example.com/dir/sub/page.html?b=2#h", URL("?b=2#h", base).href)
        assertEquals("https://other.org/x/y", URL("//other.org/x/y", base).href)
        assertEquals("https://example.com/root", URL("/root", base).href)
        assertEquals("http://example.com/dir/sub/next", URL("http:next", "http://example.com/dir/sub/old").href)

        // File URLs and relative resolution against file base
        val fileBase = URL("file:///C:/Users/alice/../../bob/doc.txt")
        assertEquals("file:///C:/bob/doc.txt", fileBase.href)
        assertEquals("null", fileBase.origin)
        assertEquals("file:///C:/bob/notes.md", URL("notes.md", fileBase.href).href)
        val fileLocalhost = URL("file://localhost/tmp/a.txt")
        assertEquals("", fileLocalhost.hostname)
        assertEquals("/tmp/a.txt", fileLocalhost.pathname)
        val fileUnc = URL("file://fileserver/share/a.txt")
        assertEquals("fileserver", fileUnc.hostname)
        fileUnc.protocol = "http:" // file with host cannot change protocol
        assertEquals("file:", fileUnc.protocol)

        // Invalid URLs (WHATWG special-scheme slashes like http:///host collapse extra slashes, whereas http:// and http://:80/ fail)
        assertEquals("http://missing-host/", URL("http:///missing-host").href)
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
            val ex = assertFailsWith<KNodeException>("Expected invalid URL failure for $bad") {
                URL(bad)
            }
            assertEquals("ERR_INVALID_URL", ex.code)
        }
        assertFailsWith<KNodeException> { URL("sub", "mailto:user@example.com") }
        assertFailsWith<KNodeException> { URL("/ok", "not a base") }
    }

    @Test
    fun urlSearchParamsCoversAllMutationsSortingAndEncoding() {
        val fromEmpty = URLSearchParams()
        assertEquals(0, fromEmpty.size)
        fromEmpty.append("b", "2")
        fromEmpty.append("a", "1")
        fromEmpty.append("a", "3")
        fromEmpty.append("c", "hello world!")
        assertTrue(fromEmpty.has("a"))
        assertTrue(fromEmpty.has("a", "3"))
        assertFalse(fromEmpty.has("a", "99"))
        assertEquals("1", fromEmpty.get("a"))
        assertNull(fromEmpty.get("missing"))
        assertEquals(listOf("1", "3"), fromEmpty.getAll("a"))

        fromEmpty.set("a", "updated")
        assertEquals(listOf("updated"), fromEmpty.getAll("a"))
        fromEmpty.set("d", "added")
        fromEmpty.sort()
        assertEquals(listOf("a", "b", "c", "d"), fromEmpty.keys())
        assertEquals(listOf("updated", "2", "hello world!", "added"), fromEmpty.values())

        val seen = mutableListOf<String>()
        fromEmpty.forEach { v, k, _ -> seen.add("$k=$v") }
        assertEquals(4, seen.size)

        fromEmpty.delete("b", "wrong") // does not remove
        assertTrue(fromEmpty.has("b"))
        fromEmpty.delete("b", "2")
        assertFalse(fromEmpty.has("b"))
        fromEmpty.delete("d")
        assertEquals("a=updated&c=hello+world%21", fromEmpty.toString())

        val fromStr = URLSearchParams("?emptyKey&&flag&enc=%2B%25%F0%9F%9A%80")
        assertEquals("", fromStr.get("flag"))
        assertEquals("+%🚀", fromStr.get("enc"))
        assertEquals(3, fromStr.size)

        val fromPairs = URLSearchParams(listOf("k" to "v1", "k" to "v2"))
        assertEquals(listOf("v1", "v2"), fromPairs.getAll("k"))

        val fromMap = URLSearchParams(mapOf("m1" to "x", "m2" to "y"))
        assertEquals(listOf("m1" to "x", "m2" to "y"), fromMap.entries())
    }

    @Test
    fun fileUrlPathLegacyAndDomainConversionsWork() {
        val posixUrl = KNodeUrl.pathToFileURL("/tmp/hello world.txt", FileUrlPathOptions(windows = false))
        assertEquals("file:///tmp/hello%20world.txt", posixUrl.href)
        assertEquals("/tmp/hello world.txt", KNodeUrl.fileURLToPath(posixUrl, FileUrlPathOptions(windows = false)))
        assertEquals("/tmp/hello world.txt", KNodeUrl.fileURLToPath(posixUrl.href, FileUrlPathOptions(windows = false)))

        val relPosix = KNodeUrl.pathToFileURL("rel/../sub/file#1?.txt", FileUrlPathOptions(windows = false))
        assertTrue(relPosix.href.startsWith("file:///"))
        assertTrue(relPosix.href.endsWith("/sub/file%231%3F.txt"))

        val winUrl = KNodeUrl.pathToFileURL("C:\\dir name\\file.txt", FileUrlPathOptions(windows = true))
        assertEquals("file:///C:/dir%20name/file.txt", winUrl.href)
        assertEquals("C:\\dir name\\file.txt", KNodeUrl.fileURLToPath(winUrl, FileUrlPathOptions(windows = true)))

        val uncUrl = KNodeUrl.pathToFileURL("\\\\myserver\\share\\folder\\a.txt", FileUrlPathOptions(windows = true))
        assertEquals("file://myserver/share/folder/a.txt", uncUrl.href)
        assertEquals("\\\\myserver\\share\\folder\\a.txt", KNodeUrl.fileURLToPath(uncUrl, FileUrlPathOptions(windows = true)))

        assertFailsWith<KNodeException> {
            KNodeUrl.fileURLToPath("https://example.com/foo")
        }
        assertFailsWith<KNodeException> {
            KNodeUrl.fileURLToPath("file://remotehost/tmp/a", FileUrlPathOptions(windows = false))
        }
        assertFailsWith<KNodeException> {
            KNodeUrl.fileURLToPath("file:///tmp/a%2Fb", FileUrlPathOptions(windows = false))
        }
        assertFailsWith<KNodeException> {
            KNodeUrl.fileURLToPath("file:///C:/a%5Cb", FileUrlPathOptions(windows = true))
        }
        assertFailsWith<KNodeException> {
            KNodeUrl.fileURLToPath("file:///notdrive/a", FileUrlPathOptions(windows = true))
        }
        assertFailsWith<KNodeException> {
            KNodeUrl.pathToFileURL("\\\\onlyhost", FileUrlPathOptions(windows = true))
        }

        assertEquals("xn--maana-pta.com", KNodeUrl.domainToASCII("mañana.com"))
        assertEquals("xn--maana-pta.com.", KNodeUrl.domainToASCII("mañana.com."))
        assertEquals("", KNodeUrl.domainToASCII(""))
        assertEquals("", KNodeUrl.domainToASCII("bad..domain"))
        assertEquals("", KNodeUrl.domainToASCII("a".repeat(64) + ".com"))
        assertEquals("mañana.com", KNodeUrl.domainToUnicode("xn--maana-pta.com"))
        assertEquals("", KNodeUrl.domainToUnicode(""))

        val legacy = KNodeUrl.parse("http://user@host.com:8080/p/a/t/h?query=string&k=v#hash", parseQueryString = true)
        assertEquals("http:", legacy.protocol)
        assertEquals("host.com:8080", legacy.host)
        assertEquals("/p/a/t/h", legacy.pathname)
        assertEquals("http://user@host.com:8080/p/a/t/h?query=string&k=v#hash", KNodeUrl.format(legacy))
        assertEquals("http://user@host.com:8080/p/a/t/h?query=string&k=v#hash", KNodeUrl.format(KNodeUrl.parseUrl(legacy.href!!)))

        val legacyHostless = KNodeUrl.parse("//myhost:9000/abc?x=1", slashesDenoteHost = true)
        assertEquals("myhost", legacyHostless.hostname)
        assertEquals("9000", legacyHostless.port)
        val legacyIpv6 = KNodeUrl.parse("http://[2001:db8::1]:8443/v6", parseQueryString = false)
        assertEquals("2001:db8::1", legacyIpv6.hostname)
        assertEquals("8443", legacyIpv6.port)
        assertEquals("http://[2001:db8::1]:8443/v6", KNodeUrl.format(legacyIpv6.copy(host = null)))
        assertEquals(
            "https://example.com/x?a=1&b=2#h",
            KNodeUrl.format(
                LegacyUrlObject(
                    protocol = "https",
                    hostname = "example.com",
                    pathname = "/x",
                    query = mapOf("a" to "1", "b" to "2"),
                    hash = "h"
                )
            )
        )

        assertEquals("http://example.com/two", KNodeUrl.resolve("http://example.com/one", "./two"))
        assertEquals("/one/two", KNodeUrl.resolve("/one/base", "./two"))
        assertEquals("https://other.org/path", KNodeUrl.resolve("/one/base", "https://other.org/path"))

        KNodeModuleRegistry.registerProvider(KNodeUrlModuleProvider)
        assertSame(KNodeUrl, KNode.url)
        assertSame(KNodeUrl, KNode.require(KNodeModuleId.URL.specifier))
        assertEquals("a=1", KNodeUrl.createSearchParams("a=1").toString())
    }
}
