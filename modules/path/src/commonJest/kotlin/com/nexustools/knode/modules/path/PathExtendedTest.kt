package com.nexustools.knode.modules.path

import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.jestSuite
import com.nexustools.knode.model.KNodeParsedPath

@JestSuite("PathExtended")
val pathExtendedSuite = jestSuite("PathExtended") {
    describe("PathExtended") {
        it("win32EngineCoversUncDrivesMixedSlashesRelativeNamespacedParseFormat") {
            val w = Win32PathEngine
            expect(w.posix).toBe(PosixPathEngine)
            expect(w.win32).toBe(Win32PathEngine)

            // normalize edge cases
            expect(w.normalize("")).toBe(".")
            expect(w.normalize("/")).toBe("\\")
            expect(w.normalize("a")).toBe("a")
            expect(w.normalize("//server/share")).toBe("\\\\server\\share\\")
            expect(w.normalize("\\\\server\\share\\a\\..\\b")).toBe("\\\\server\\share\\b")
            expect(w.normalize("C:foo\\..\\bar")).toBe("C:bar")
            expect(w.normalize("C:foo\\..")).toBe("C:.")
            expect(w.normalize("C:/a//b/")).toBe("C:\\a\\b\\")
            expect(w.normalize("/a/b/")).toBe("\\a\\b\\")

            // resolve edge cases (drive switch, UNC, mixed slashes, empty)
            expect(w.resolve("C:\\a", "D:\\b", "c")).toBe("D:\\b\\c")
            expect(w.resolve("C:\\a", "\\\\server\\share\\x\\..\\sub", "file")).toBe("\\\\server\\share\\sub\\file")
            expect(w.resolve("C:\\dir", "", "sub")).toBe("C:\\dir\\sub")
            val relDriveResolved = w.resolve("C:sub")
            expect(relDriveResolved).toContain("sub")

            // isAbsolute
            expect(w.isAbsolute("")).toBe(false)
            expect(w.isAbsolute("C:foo")).toBe(false)
            expect(w.isAbsolute("C:/foo")).toBe(true)
            expect(w.isAbsolute("/")).toBe(true)
            expect(w.isAbsolute("\\\\srv\\shr")).toBe(true)

            // join
            expect(w.join()).toBe(".")
            expect(w.join("", "")).toBe(".")
            expect(w.join("///a", "b")).toBe("\\a\\b")
            expect(w.join("\\\\server\\share", "a", "b")).toBe("\\\\server\\share\\a\\b")
            expect(w.join("a", "b", "..", "c")).toBe("a\\c")

            // relative (identical, case-insensitive, cross-drive, parent/child, root, UNC)
            expect(w.relative("C:\\foo\\bar", "C:\\foo\\bar")).toBe("")
            expect(w.relative("C:\\FOO\\BAR", "c:\\foo\\bar")).toBe("")
            expect(w.relative("C:\\foo", "D:\\bar")).toBe("D:\\bar")
            expect(w.relative("C:\\a", "C:\\a\\b\\c")).toBe("b\\c")
            expect(w.relative("C:\\a\\b\\c", "C:\\a")).toBe("..\\..")
            expect(w.relative("C:\\", "C:\\foo")).toBe("foo")
            expect(w.relative("C:\\foo", "C:\\")).toBe("..")
            expect(w.relative("\\\\server\\share\\dir", "\\\\server\\share\\other")).toBe("..\\other")

            // toNamespacedPath
            expect(w.toNamespacedPath("")).toBe("")
            expect(w.toNamespacedPath("\\\\?\\C:\\already")).toBe("\\\\?\\C:\\already")
            expect(w.toNamespacedPath("\\\\.\\pipe\\my-pipe")).toBe("\\\\.\\pipe\\my-pipe")
            expect(w.toNamespacedPath("//server/share/file.txt")).toBe("\\\\?\\UNC\\server\\share\\file.txt")
            expect(w.toNamespacedPath("C:/Windows/win.ini")).toBe("\\\\?\\C:\\Windows\\win.ini")

            // dirname
            expect(w.dirname("")).toBe(".")
            expect(w.dirname("/")).toBe("/")
            expect(w.dirname("a")).toBe(".")
            expect(w.dirname("C:")).toBe("C:")
            expect(w.dirname("C:\\")).toBe("C:\\")
            expect(w.dirname("C:file.txt")).toBe("C:")
            expect(w.dirname("\\\\server\\share")).toBe("\\\\server\\share")
            expect(w.dirname("\\\\server\\share\\file.txt")).toBe("\\\\server\\share\\")
            expect(w.dirname("C:\\a\\b\\")).toBe("C:\\a")

            // basename
            expect(w.basename("")).toBe("")
            expect(w.basename("C:")).toBe("")
            expect(w.basename("C:\\")).toBe("")
            expect(w.basename("C:file.txt")).toBe("file.txt")
            expect(w.basename("C:\\dir\\file.txt\\")).toBe("file.txt")
            expect(w.basename("C:\\dir\\file.txt", ".md")).toBe("file.txt")
            expect(w.basename("C:\\dir\\file.txt", ".txt")).toBe("file")

            // extname
            expect(w.extname("")).toBe("")
            expect(w.extname("C:.dot")).toBe("")
            expect(w.extname("C:a.b")).toBe(".b")
            expect(w.extname("C:\\dir\\..")).toBe("")
            expect(w.extname("C:\\dir\\a..b")).toBe(".b")
            expect(w.extname("C:\\dir\\.a.")).toBe(".")

            // parse & format
            expect(w.parse("")).toEqual(KNodeParsedPath())
            expect(w.parse("\\")).toEqual(KNodeParsedPath(root = "\\", dir = "\\"))
            expect(w.parse("a")).toEqual(KNodeParsedPath(base = "a", name = "a"))
            expect(w.parse("C:")).toEqual(KNodeParsedPath(root = "C:", dir = "C:"))
            expect(w.parse("C:\\")).toEqual(KNodeParsedPath(root = "C:\\", dir = "C:\\"))
            expect(w.parse("C:f.txt")).toEqual(KNodeParsedPath(root = "C:", dir = "C:", base = "f.txt", ext = ".txt", name = "f"))
            expect(w.parse("\\\\srv\\shr")).toEqual(KNodeParsedPath(root = "\\\\srv\\shr", dir = "\\\\srv\\shr"))
            expect(
                w.parse("\\\\srv\\shr\\sub\\a.kt")
            ).toEqual(
                KNodeParsedPath(root = "\\\\srv\\shr\\", dir = "\\\\srv\\shr\\sub", base = "a.kt", ext = ".kt", name = "a")
            )
            expect(w.parse("C:\\..")).toEqual(KNodeParsedPath(root = "C:\\", dir = "C:\\", base = "..", ext = "", name = ".."))
            expect(w.format(KNodeParsedPath(name = "file", ext = ".kt"))).toBe("file.kt")
            expect(w.format(KNodeParsedPath(root = "C:\\", base = "file.kt"))).toBe("C:\\file.kt")
            expect(w.format(KNodeParsedPath(dir = "C:\\dir", name = "file", ext = ".kt"))).toBe("C:\\dir\\file.kt")
        }

        it("posixEngineCoversAllBranches") {
            val p = PosixPathEngine
            expect(p.posix).toBe(PosixPathEngine)
            expect(p.win32).toBe(Win32PathEngine)

            // normalize
            expect(p.normalize("")).toBe(".")
            expect(p.normalize("/")).toBe("/")
            expect(p.normalize("/..")).toBe("/")
            expect(p.normalize("./")).toBe("./")
            expect(p.normalize("../a/b/../c/")).toBe("../a/c/")
            expect(p.normalize("../a/b/../../c/")).toBe("../c/")
            expect(p.normalize("a/b/../../..")).toBe("..")

            // resolve
            expect(p.resolve("/a", "", "/b", "c")).toBe("/b/c")
            val relResolved = p.resolve("rel/sub")
            expect(relResolved.endsWith("/rel/sub")).toBe(true)

            // join
            expect(p.join()).toBe(".")
            expect(p.join("", "")).toBe(".")
            expect(p.join("a", "", "b")).toBe("a/b")

            // relative
            expect(p.relative("/a/b", "/a/b")).toBe("")
            expect(p.relative("/a", "/a/b/c")).toBe("b/c")
            expect(p.relative("/a/b/c", "/a")).toBe("../..")
            expect(p.relative("/", "/a")).toBe("a")
            expect(p.relative("/a", "/")).toBe("..")

            // dirname
            expect(p.dirname("")).toBe(".")
            expect(p.dirname("/")).toBe("/")
            expect(p.dirname("//a")).toBe("//")
            expect(p.dirname("foo")).toBe(".")
            expect(p.dirname("a/b/")).toBe("a")

            // basename
            expect(p.basename("")).toBe("")
            expect(p.basename("/")).toBe("")
            expect(p.basename("///")).toBe("")
            expect(p.basename("a/b/")).toBe("b")
            expect(p.basename("a/b.txt", ".md")).toBe("b.txt")

            // extname
            expect(p.extname("")).toBe("")
            expect(p.extname(".")).toBe("")
            expect(p.extname("..")).toBe("")
            expect(p.extname("/.hidden")).toBe("")
            expect(p.extname("a/b..")).toBe(".")
            expect(p.extname("a/.b.c")).toBe(".c")

            // parse & format
            expect(p.parse("")).toEqual(KNodeParsedPath())
            expect(p.parse("/")).toEqual(KNodeParsedPath(root = "/", dir = "/"))
            expect(p.parse("/file")).toEqual(KNodeParsedPath(root = "/", dir = "/", base = "file", name = "file"))
            expect(p.parse("file")).toEqual(KNodeParsedPath(base = "file", name = "file"))
            expect(p.parse("a/..")).toEqual(KNodeParsedPath(dir = "a", base = "..", name = ".."))
            expect(p.parse("/a.b/")).toEqual(KNodeParsedPath(root = "/", dir = "/", base = "a.b", ext = ".b", name = "a"))
            expect(p.format(KNodeParsedPath(name = "a", ext = ".kt"))).toBe("a.kt")
            expect(p.format(KNodeParsedPath(root = "/", base = "a.kt"))).toBe("/a.kt")
            expect(p.format(KNodeParsedPath(dir = "/x", name = "a", ext = ".kt"))).toBe("/x/a.kt")
        }

        it("globMatcherCoversWildcardsCharClassesBracesEscapingAndEdgeCases") {
            // Basic wildcards & multi-segment **
            expect(PathGlobMatcher.matches("", "", windows = false)).toBe(true)
            expect(PathGlobMatcher.matches("a/b/c", "a/**/**/c", windows = false)).toBe(true)
            expect(PathGlobMatcher.matches("a/b/c", "a/**", windows = false)).toBe(true)
            expect(PathGlobMatcher.matches("a", "**", windows = false)).toBe(true)
            expect(PathGlobMatcher.matches("a/b", "a/*", windows = false)).toBe(true)
            expect(PathGlobMatcher.matches("a/b/c", "a/*", windows = false)).toBe(false)
            expect(PathGlobMatcher.matches("file1.kt", "file?.kt", windows = false)).toBe(true)
            expect(PathGlobMatcher.matches("file12.kt", "file?.kt", windows = false)).toBe(false)
            expect(PathGlobMatcher.matches("abc", "a*c", windows = false)).toBe(true)
            expect(PathGlobMatcher.matches("ac", "a**c", windows = false)).toBe(true)

            // Character classes: ranges, negation (! and ^), literal ']', empty class, unclosed '['
            expect(PathGlobMatcher.matches("b", "[a-z]", windows = false)).toBe(true)
            expect(PathGlobMatcher.matches("5", "[a-z]", windows = false)).toBe(false)
            expect(PathGlobMatcher.matches("5", "[!a-z]", windows = false)).toBe(true)
            expect(PathGlobMatcher.matches("b", "[^a-z]", windows = false)).toBe(false)
            expect(PathGlobMatcher.matches("]", "[]a]", windows = false)).toBe(true)
            expect(PathGlobMatcher.matches("a", "[]", windows = false)).toBe(false)
            expect(PathGlobMatcher.matches("[abc", "[abc", windows = false)).toBe(true)
            expect(PathGlobMatcher.matches("x", "[a-z", windows = false)).toBe(false)

            // Brace expansion (nested, single literal brace, escaped brace)
            expect(PathGlobMatcher.matches("src/a/x.kt", "src/{a,{b,c}}/*.kt", windows = false)).toBe(true)
            expect(PathGlobMatcher.matches("src/c/x.kt", "src/{a,{b,c}}/*.kt", windows = false)).toBe(true)
            expect(PathGlobMatcher.matches("src/d/x.kt", "src/{a,{b,c}}/*.kt", windows = false)).toBe(false)
            expect(PathGlobMatcher.matches("{single}", "{single}", windows = false)).toBe(true)
            expect(PathGlobMatcher.matches("{a,b}", "\\{a,b\\}", windows = false)).toBe(true)

            // Escaping on POSIX vs slash normalization & case-insensitivity on Windows
            expect(PathGlobMatcher.matches("a*b", "a\\*b", windows = false)).toBe(true)
            expect(PathGlobMatcher.matches("axb", "a\\*b", windows = false)).toBe(false)
            expect(PathGlobMatcher.matches("a\\", "a\\", windows = false)).toBe(true)
            expect(PathGlobMatcher.matches("C:\\Src\\Main.KT", "c:/src/[a-z]*.kt", windows = true)).toBe(true)
            expect(PathGlobMatcher.matches("a//b/c", "a/b/c", windows = false)).toBe(true)
        }

        it("fastJoinOverloadsMatchVarargSemanticsAcrossPosixWin32AndKNodePath") {
            val p = PosixPathEngine
            expect(p.join("", "")).toBe(".")
            expect(p.join("", "b")).toBe("b")
            expect(p.join("a", "")).toBe("a")
            expect(p.join("/foo", "bar/..")).toBe("/foo")
            expect(p.join("", "", "")).toBe(".")
            expect(p.join("", "b", "")).toBe("b")
            expect(p.join("", "", "c")).toBe("c")
            expect(p.join("a", "", "c")).toBe("a/c")
            expect(p.join("/foo", "bar", "baz/..")).toBe("/foo/bar")

            val w = Win32PathEngine
            expect(w.join("", "")).toBe(".")
            expect(w.join("", "b")).toBe("b")
            expect(w.join("a", "")).toBe("a")
            expect(w.join("///a", "b")).toBe("\\a\\b")
            expect(w.join("", "", "")).toBe(".")
            expect(w.join("", "b", "")).toBe("b")
            expect(w.join("", "", "c")).toBe("c")
            expect(w.join("a", "", "c")).toBe("a\\c")
            expect(w.join("\\\\server\\share", "a", "b")).toBe("\\\\server\\share\\a\\b")

            val expectedSep = KNodePath.sep
            expect(KNodePath.join("alpha", "beta")).toBe("alpha${expectedSep}beta")
            expect(KNodePath.join("alpha", "beta", "gamma")).toBe("alpha${expectedSep}beta${expectedSep}gamma")
            expect(KNodePath.join("", "")).toBe(".")
            expect(KNodePath.join("", "", "")).toBe(".")
        }
    }
}
