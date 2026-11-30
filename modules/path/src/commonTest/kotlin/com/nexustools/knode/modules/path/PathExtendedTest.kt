package com.nexustools.knode.modules.path

import com.nexustools.knode.model.KNodeParsedPath
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class PathExtendedTest {
    @Test
    fun win32EngineCoversUncDrivesMixedSlashesRelativeNamespacedParseFormat() {
        val w = Win32PathEngine
        assertEquals(PosixPathEngine, w.posix)
        assertEquals(Win32PathEngine, w.win32)

        // normalize edge cases
        assertEquals(".", w.normalize(""))
        assertEquals("\\", w.normalize("/"))
        assertEquals("a", w.normalize("a"))
        assertEquals("\\\\server\\share\\", w.normalize("//server/share"))
        assertEquals("\\\\server\\share\\b", w.normalize("\\\\server\\share\\a\\..\\b"))
        assertEquals("C:bar", w.normalize("C:foo\\..\\bar"))
        assertEquals("C:.", w.normalize("C:foo\\.."))
        assertEquals("C:\\a\\b\\", w.normalize("C:/a//b/"))
        assertEquals("\\a\\b\\", w.normalize("/a/b/"))

        // resolve edge cases (drive switch, UNC, mixed slashes, empty)
        assertEquals("D:\\b\\c", w.resolve("C:\\a", "D:\\b", "c"))
        assertEquals("\\\\server\\share\\sub\\file", w.resolve("C:\\a", "\\\\server\\share\\x\\..\\sub", "file"))
        assertEquals("C:\\dir\\sub", w.resolve("C:\\dir", "", "sub"))
        val relDriveResolved = w.resolve("C:sub")
        assertTrue(relDriveResolved.contains("sub"))

        // isAbsolute
        assertFalse(w.isAbsolute(""))
        assertFalse(w.isAbsolute("C:foo"))
        assertTrue(w.isAbsolute("C:/foo"))
        assertTrue(w.isAbsolute("/"))
        assertTrue(w.isAbsolute("\\\\srv\\shr"))

        // join
        assertEquals(".", w.join())
        assertEquals(".", w.join("", ""))
        assertEquals("\\a\\b", w.join("///a", "b"))
        assertEquals("\\\\server\\share\\a\\b", w.join("\\\\server\\share", "a", "b"))
        assertEquals("a\\c", w.join("a", "b", "..", "c"))

        // relative (identical, case-insensitive, cross-drive, parent/child, root, UNC)
        assertEquals("", w.relative("C:\\foo\\bar", "C:\\foo\\bar"))
        assertEquals("", w.relative("C:\\FOO\\BAR", "c:\\foo\\bar"))
        assertEquals("D:\\bar", w.relative("C:\\foo", "D:\\bar"))
        assertEquals("b\\c", w.relative("C:\\a", "C:\\a\\b\\c"))
        assertEquals("..\\..", w.relative("C:\\a\\b\\c", "C:\\a"))
        assertEquals("foo", w.relative("C:\\", "C:\\foo"))
        assertEquals("..", w.relative("C:\\foo", "C:\\"))
        assertEquals("..\\other", w.relative("\\\\server\\share\\dir", "\\\\server\\share\\other"))

        // toNamespacedPath
        assertEquals("", w.toNamespacedPath(""))
        assertEquals("\\\\?\\C:\\already", w.toNamespacedPath("\\\\?\\C:\\already"))
        assertEquals("\\\\.\\pipe\\my-pipe", w.toNamespacedPath("\\\\.\\pipe\\my-pipe"))
        assertEquals("\\\\?\\UNC\\server\\share\\file.txt", w.toNamespacedPath("//server/share/file.txt"))
        assertEquals("\\\\?\\C:\\Windows\\win.ini", w.toNamespacedPath("C:/Windows/win.ini"))

        // dirname
        assertEquals(".", w.dirname(""))
        assertEquals("/", w.dirname("/"))
        assertEquals(".", w.dirname("a"))
        assertEquals("C:", w.dirname("C:"))
        assertEquals("C:\\", w.dirname("C:\\"))
        assertEquals("C:", w.dirname("C:file.txt"))
        assertEquals("\\\\server\\share", w.dirname("\\\\server\\share"))
        assertEquals("\\\\server\\share\\", w.dirname("\\\\server\\share\\file.txt"))
        assertEquals("C:\\a", w.dirname("C:\\a\\b\\"))

        // basename
        assertEquals("", w.basename(""))
        assertEquals("", w.basename("C:"))
        assertEquals("", w.basename("C:\\"))
        assertEquals("file.txt", w.basename("C:file.txt"))
        assertEquals("file.txt", w.basename("C:\\dir\\file.txt\\"))
        assertEquals("file.txt", w.basename("C:\\dir\\file.txt", ".md"))
        assertEquals("file", w.basename("C:\\dir\\file.txt", ".txt"))

        // extname
        assertEquals("", w.extname(""))
        assertEquals("", w.extname("C:.dot"))
        assertEquals(".b", w.extname("C:a.b"))
        assertEquals("", w.extname("C:\\dir\\.."))
        assertEquals(".b", w.extname("C:\\dir\\a..b"))
        assertEquals(".", w.extname("C:\\dir\\.a."))

        // parse & format
        assertEquals(KNodeParsedPath(), w.parse(""))
        assertEquals(KNodeParsedPath(root = "\\", dir = "\\"), w.parse("\\"))
        assertEquals(KNodeParsedPath(base = "a", name = "a"), w.parse("a"))
        assertEquals(KNodeParsedPath(root = "C:", dir = "C:"), w.parse("C:"))
        assertEquals(KNodeParsedPath(root = "C:\\", dir = "C:\\"), w.parse("C:\\"))
        assertEquals(KNodeParsedPath(root = "C:", dir = "C:", base = "f.txt", ext = ".txt", name = "f"), w.parse("C:f.txt"))
        assertEquals(KNodeParsedPath(root = "\\\\srv\\shr", dir = "\\\\srv\\shr"), w.parse("\\\\srv\\shr"))
        assertEquals(
            KNodeParsedPath(root = "\\\\srv\\shr\\", dir = "\\\\srv\\shr\\sub", base = "a.kt", ext = ".kt", name = "a"),
            w.parse("\\\\srv\\shr\\sub\\a.kt")
        )
        assertEquals(KNodeParsedPath(root = "C:\\", dir = "C:\\", base = "..", ext = "", name = ".."), w.parse("C:\\.."))
        assertEquals("file.kt", w.format(KNodeParsedPath(name = "file", ext = ".kt")))
        assertEquals("C:\\file.kt", w.format(KNodeParsedPath(root = "C:\\", base = "file.kt")))
        assertEquals("C:\\dir\\file.kt", w.format(KNodeParsedPath(dir = "C:\\dir", name = "file", ext = ".kt")))
    }

    @Test
    fun posixEngineCoversAllBranches() {
        val p = PosixPathEngine
        assertEquals(PosixPathEngine, p.posix)
        assertEquals(Win32PathEngine, p.win32)

        // normalize
        assertEquals(".", p.normalize(""))
        assertEquals("/", p.normalize("/"))
        assertEquals("/", p.normalize("/.."))
        assertEquals("./", p.normalize("./"))
        assertEquals("../a/c/", p.normalize("../a/b/../c/"))
        assertEquals("../c/", p.normalize("../a/b/../../c/"))
        assertEquals("..", p.normalize("a/b/../../.."))

        // resolve
        assertEquals("/b/c", p.resolve("/a", "", "/b", "c"))
        val relResolved = p.resolve("rel/sub")
        assertTrue(relResolved.endsWith("/rel/sub"))

        // join
        assertEquals(".", p.join())
        assertEquals(".", p.join("", ""))
        assertEquals("a/b", p.join("a", "", "b"))

        // relative
        assertEquals("", p.relative("/a/b", "/a/b"))
        assertEquals("b/c", p.relative("/a", "/a/b/c"))
        assertEquals("../..", p.relative("/a/b/c", "/a"))
        assertEquals("a", p.relative("/", "/a"))
        assertEquals("..", p.relative("/a", "/"))

        // dirname
        assertEquals(".", p.dirname(""))
        assertEquals("/", p.dirname("/"))
        assertEquals("//", p.dirname("//a"))
        assertEquals(".", p.dirname("foo"))
        assertEquals("a", p.dirname("a/b/"))

        // basename
        assertEquals("", p.basename(""))
        assertEquals("", p.basename("/"))
        assertEquals("", p.basename("///"))
        assertEquals("b", p.basename("a/b/"))
        assertEquals("b.txt", p.basename("a/b.txt", ".md"))

        // extname
        assertEquals("", p.extname(""))
        assertEquals("", p.extname("."))
        assertEquals("", p.extname(".."))
        assertEquals("", p.extname("/.hidden"))
        assertEquals(".", p.extname("a/b.."))
        assertEquals(".c", p.extname("a/.b.c"))

        // parse & format
        assertEquals(KNodeParsedPath(), p.parse(""))
        assertEquals(KNodeParsedPath(root = "/", dir = "/"), p.parse("/"))
        assertEquals(KNodeParsedPath(root = "/", dir = "/", base = "file", name = "file"), p.parse("/file"))
        assertEquals(KNodeParsedPath(base = "file", name = "file"), p.parse("file"))
        assertEquals(KNodeParsedPath(dir = "a", base = "..", name = ".."), p.parse("a/.."))
        assertEquals(KNodeParsedPath(root = "/", dir = "/", base = "a.b", ext = ".b", name = "a"), p.parse("/a.b/"))
        assertEquals("a.kt", p.format(KNodeParsedPath(name = "a", ext = ".kt")))
        assertEquals("/a.kt", p.format(KNodeParsedPath(root = "/", base = "a.kt")))
        assertEquals("/x/a.kt", p.format(KNodeParsedPath(dir = "/x", name = "a", ext = ".kt")))
    }

    @Test
    fun globMatcherCoversWildcardsCharClassesBracesEscapingAndEdgeCases() {
        // Basic wildcards & multi-segment **
        assertTrue(PathGlobMatcher.matches("", "", windows = false))
        assertTrue(PathGlobMatcher.matches("a/b/c", "a/**/**/c", windows = false))
        assertTrue(PathGlobMatcher.matches("a/b/c", "a/**", windows = false))
        assertTrue(PathGlobMatcher.matches("a", "**", windows = false))
        assertTrue(PathGlobMatcher.matches("a/b", "a/*", windows = false))
        assertFalse(PathGlobMatcher.matches("a/b/c", "a/*", windows = false))
        assertTrue(PathGlobMatcher.matches("file1.kt", "file?.kt", windows = false))
        assertFalse(PathGlobMatcher.matches("file12.kt", "file?.kt", windows = false))
        assertTrue(PathGlobMatcher.matches("abc", "a*c", windows = false))
        assertTrue(PathGlobMatcher.matches("ac", "a**c", windows = false))

        // Character classes: ranges, negation (! and ^), literal ']', empty class, unclosed '['
        assertTrue(PathGlobMatcher.matches("b", "[a-z]", windows = false))
        assertFalse(PathGlobMatcher.matches("5", "[a-z]", windows = false))
        assertTrue(PathGlobMatcher.matches("5", "[!a-z]", windows = false))
        assertFalse(PathGlobMatcher.matches("b", "[^a-z]", windows = false))
        assertTrue(PathGlobMatcher.matches("]", "[]a]", windows = false))
        assertFalse(PathGlobMatcher.matches("a", "[]", windows = false))
        assertTrue(PathGlobMatcher.matches("[abc", "[abc", windows = false))
        assertFalse(PathGlobMatcher.matches("x", "[a-z", windows = false))

        // Brace expansion (nested, single literal brace, escaped brace)
        assertTrue(PathGlobMatcher.matches("src/a/x.kt", "src/{a,{b,c}}/*.kt", windows = false))
        assertTrue(PathGlobMatcher.matches("src/c/x.kt", "src/{a,{b,c}}/*.kt", windows = false))
        assertFalse(PathGlobMatcher.matches("src/d/x.kt", "src/{a,{b,c}}/*.kt", windows = false))
        assertTrue(PathGlobMatcher.matches("{single}", "{single}", windows = false))
        assertTrue(PathGlobMatcher.matches("{a,b}", "\\{a,b\\}", windows = false))

        // Escaping on POSIX vs slash normalization & case-insensitivity on Windows
        assertTrue(PathGlobMatcher.matches("a*b", "a\\*b", windows = false))
        assertFalse(PathGlobMatcher.matches("axb", "a\\*b", windows = false))
        assertTrue(PathGlobMatcher.matches("a\\", "a\\", windows = false))
        assertTrue(PathGlobMatcher.matches("C:\\Src\\Main.KT", "c:/src/[a-z]*.kt", windows = true))
        assertTrue(PathGlobMatcher.matches("a//b/c", "a/b/c", windows = false))
    }
}
