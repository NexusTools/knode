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
    fun fileUrlPathLegacyAndDomainConversionsWork() {
        val posixUrl = KNodeUrl.pathToFileURL("/tmp/hello world.txt", FileUrlPathOptions(windows = false))
        assertEquals("file:///tmp/hello%20world.txt", posixUrl.href)
        assertEquals("/tmp/hello world.txt", KNodeUrl.fileURLToPath(posixUrl, FileUrlPathOptions(windows = false)))

        val winUrl = KNodeUrl.pathToFileURL("C:\\dir name\\file.txt", FileUrlPathOptions(windows = true))
        assertEquals("file:///C:/dir%20name/file.txt", winUrl.href)
        assertEquals("C:\\dir name\\file.txt", KNodeUrl.fileURLToPath(winUrl, FileUrlPathOptions(windows = true)))

        assertFailsWith<KNodeException> {
            KNodeUrl.fileURLToPath("https://example.com/foo")
        }

        assertEquals("xn--maana-pta.com", KNodeUrl.domainToASCII("mañana.com"))
        assertEquals("mañana.com", KNodeUrl.domainToUnicode("xn--maana-pta.com"))

        val legacy = KNodeUrl.parse("http://user@host.com:8080/p/a/t/h?query=string#hash", parseQueryString = true)
        assertEquals("http:", legacy.protocol)
        assertEquals("host.com:8080", legacy.host)
        assertEquals("/p/a/t/h", legacy.pathname)
        assertEquals("http://user@host.com:8080/p/a/t/h?query=string#hash", KNodeUrl.format(legacy))
        assertEquals("http://example.com/two", KNodeUrl.resolve("http://example.com/one", "./two"))

        KNodeModuleRegistry.registerProvider(KNodeUrlModuleProvider)
        assertSame(KNodeUrl, KNode.url)
        assertSame(KNodeUrl, KNode.require(KNodeModuleId.URL.specifier))
    }
}
