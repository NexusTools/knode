package com.nexustools.knode.modules.path

import com.nexustools.knode.KNode
import com.nexustools.knode.model.KNodeParsedPath
import com.nexustools.knode.runtime.KNodeModuleId
import com.nexustools.knode.runtime.KNodeModuleRegistry
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertSame
import kotlin.test.assertTrue

class KNodePathTest {
    @AfterTest
    fun tearDown() {
        KNodeModuleRegistry.clear()
    }

    @Test
    fun posixEngineHandlesCoreOperations() {
        val p = KNodePath.posix
        assertEquals("/", p.sep)
        assertEquals(":", p.delimiter)
        assertEquals("/foo/bar/baz/asdf", p.join("/foo", "bar", "baz/asdf", "quux", ".."))
        assertEquals("/foo/bar/baz/asdf", p.normalize("/foo/bar//baz/asdf/quux/.."))
        assertEquals("/wwwroot/static_files/gif/image.gif", p.resolve("/foo/bar", "/tmp/file/", "..", "/wwwroot", "static_files/png/", "../gif/image.gif"))
        assertTrue(p.isAbsolute("/foo/bar"))
        assertFalse(p.isAbsolute("foo/bar"))
        assertEquals("../../impl/bbb", p.relative("/data/orandea/test/aaa", "/data/orandea/impl/bbb"))
        assertEquals("/foo/bar/baz/asdf", p.dirname("/foo/bar/baz/asdf/quux"))
        assertEquals("quux.html", p.basename("/foo/bar/baz/asdf/quux.html"))
        assertEquals("quux", p.basename("/foo/bar/baz/asdf/quux.html", ".html"))
        assertEquals(".html", p.extname("index.html"))
        assertEquals("", p.extname(".index"))
        assertEquals(".md", p.extname(".index.md"))
        assertEquals(".", p.extname("index."))
        assertEquals("/a/b", p.toNamespacedPath("/a/b"))

        val parsed = p.parse("/home/user/dir/file.txt")
        assertEquals(KNodeParsedPath("/", "/home/user/dir", "file.txt", ".txt", "file"), parsed)
        assertEquals("/home/user/dir/file.txt", p.format(parsed))
        assertTrue(p.matchesGlob("/foo/bar/baz.kt", "/foo/**/*.kt"))
        assertTrue(p.matchesGlob("src/main/App.kt", "src/{main,test}/*.kt"))
        assertFalse(p.matchesGlob("src/other/App.kt", "src/{main,test}/*.kt"))
    }

    @Test
    fun win32EngineHandlesDriveAndUncPaths() {
        val w = KNodePath.win32
        assertEquals("\\", w.sep)
        assertEquals(";", w.delimiter)
        assertEquals("C:\\temp\\foo\\bar", w.normalize("C:\\temp\\\\foo\\bar\\..\\bar"))
        assertEquals("C:\\foo\\bar\\baz", w.join("C:\\foo", "bar", "baz\\quux", ".."))
        assertEquals("D:\\dir\\file.txt", w.resolve("C:\\ignore", "D:\\dir\\sub\\..\\file.txt"))
        assertTrue(w.isAbsolute("C:\\foo"))
        assertTrue(w.isAbsolute("\\\\server\\share\\file"))
        assertFalse(w.isAbsolute("foo\\bar"))
        assertEquals("..\\..\\impl\\bbb", w.relative("C:\\orandea\\test\\aaa", "C:\\orandea\\impl\\bbb"))
        assertEquals("\\\\?\\C:\\Windows\\System32", w.toNamespacedPath("C:\\Windows\\System32"))
        assertEquals("\\\\?\\UNC\\server\\share\\file", w.toNamespacedPath("\\\\server\\share\\file"))
        assertEquals("C:\\home\\user\\dir", w.dirname("C:\\home\\user\\dir\\file.txt"))
        assertEquals("file", w.basename("C:\\home\\user\\dir\\file.txt", ".txt"))
        assertEquals(".txt", w.extname("C:\\home\\user\\dir\\file.txt"))

        val parsed = w.parse("C:\\path\\dir\\file.txt")
        assertEquals(KNodeParsedPath("C:\\", "C:\\path\\dir", "file.txt", ".txt", "file"), parsed)
        assertEquals("C:\\path\\dir\\file.txt", w.format(parsed))
        assertTrue(w.matchesGlob("C:\\src\\Main.kt", "c:\\src\\*.kt"))
    }

    @Test
    fun providerRegistersAndIntegratesWithKNodeRegistry() {
        KNodeModuleRegistry.registerProvider(KNodePathModuleProvider)
        assertSame(KNodePath, KNode.path)
        assertTrue(KNode.isModuleLoaded(KNodeModuleId.PATH))
    }
}
