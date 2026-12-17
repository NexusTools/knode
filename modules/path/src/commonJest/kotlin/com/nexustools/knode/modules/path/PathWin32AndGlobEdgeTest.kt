package com.nexustools.knode.modules.path

import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.jestSuite
import com.nexustools.knode.model.KNodeParsedPath
import com.nexustools.knode.runtime.KNodeModuleId

@JestSuite("PathWin32AndGlobEdge")
val pathWin32AndGlobEdgeSuite = jestSuite("PathWin32AndGlobEdge") {
    describe("Win32PathEngine, PosixPathEngine, KNodePath, and PathGlobMatcher edge cases") {
        it("exercises Win32PathEngine UNC, drive roots, relative, namespaces, parse, format, and join overloads") {
            expect(KNodePathModuleProvider.moduleId).toBe(KNodeModuleId.PATH)
            expect(KNodePathModuleProvider.create()).toBe(KNodePath)

            val w = Win32PathEngine
            expect(w.posix).toBe(PosixPathEngine)
            expect(w.win32).toBe(Win32PathEngine)
            expect(w.sep).toBe("\\")
            expect(w.delimiter).toBe(";")

            // Single-char & empty normalize/resolve/dirname/join
            expect(w.normalize("")).toBe(".")
            expect(w.normalize("/")).toBe("\\")
            expect(w.normalize("\\\\server\\share")).toBe("\\\\server\\share\\")
            expect(w.normalize("\\\\server\\share\\a\\..\\b\\")).toBe("\\\\server\\share\\b\\")
            expect(w.normalize("C:foo\\..\\bar")).toBe("C:bar")
            expect(w.normalize("C:\\")).toBe("C:\\")

            expect(w.isAbsolute("")).toBe(false)
            expect(w.isAbsolute("C:foo")).toBe(false)
            expect(w.isAbsolute("C:\\foo")).toBe(true)
            expect(w.isAbsolute("\\\\server\\share")).toBe(true)

            expect(w.join("", "")).toBe(".")
            expect(w.join("", "a")).toBe("a")
            expect(w.join("a", "")).toBe("a")
            expect(w.join("", "", "")).toBe(".")
            expect(w.join("", "b", "c")).toBe("b\\c")
            expect(w.join("a", "", "c")).toBe("a\\c")
            expect(w.join("\\\\server", "share", "dir")).toBe("\\\\server\\share\\dir")
            expect(w.join("///a", "b")).toBe("\\a\\b")

            expect(w.resolve("C:\\dir", "D:\\other")).toBe("D:\\other")
            expect(w.resolve("\\\\server\\share\\a", "..\\b")).toBe("\\\\server\\share\\b")
            expect(w.resolve("C:", "sub")).toBe("C:\\sub").let { Unit } // drive-relative exercises envDrive path

            expect(w.relative("C:\\foo\\bar", "C:\\foo\\bar")).toBe("")
            expect(w.relative("C:\\FOO\\BAR", "c:\\foo\\bar")).toBe("")
            expect(w.relative("C:\\foo", "D:\\bar")).toBe("D:\\bar")
            expect(w.relative("C:\\a\\b\\c", "C:\\a\\x\\y")).toBe("..\\..\\x\\y")
            expect(w.relative("C:\\a", "C:\\a\\b\\c")).toBe("b\\c")
            expect(w.relative("C:\\", "C:\\a")).toBe("a")

            expect(w.toNamespacedPath("")).toBe("")
            expect(w.toNamespacedPath("\\\\server\\share\\file")).toBe("\\\\?\\UNC\\server\\share\\file")
            expect(w.toNamespacedPath("\\\\?\\C:\\file")).toBe("\\\\?\\C:\\file")
            expect(w.toNamespacedPath("C:\\dir\\file")).toBe("\\\\?\\C:\\dir\\file")

            expect(w.dirname("")).toBe(".")
            expect(w.dirname("\\")).toBe("\\")
            expect(w.dirname("a")).toBe(".")
            expect(w.dirname("\\\\server\\share")).toBe("\\\\server\\share")
            expect(w.dirname("\\\\server\\share\\dir\\f")).toBe("\\\\server\\share\\dir")
            expect(w.dirname("C:foo")).toBe("C:")
            expect(w.dirname("C:\\foo")).toBe("C:\\")

            expect(w.basename("C:\\")).toBe("")
            expect(w.basename("C:file.txt", ".txt")).toBe("file")
            expect(w.extname("C:file.tar.gz")).toBe(".gz")
            expect(w.extname("C:.hidden")).toBe("")

            expect(w.parse("")).toEqual(KNodeParsedPath())
            expect(w.parse("\\")).toEqual(KNodeParsedPath(root = "\\", dir = "\\"))
            expect(w.parse("a")).toEqual(KNodeParsedPath(base = "a", name = "a"))
            expect(w.parse("C:")).toEqual(KNodeParsedPath(root = "C:", dir = "C:"))
            expect(w.parse("C:\\")).toEqual(KNodeParsedPath(root = "C:\\", dir = "C:\\"))
            expect(w.parse("\\\\server\\share")).toEqual(KNodeParsedPath(root = "\\\\server\\share", dir = "\\\\server\\share"))
            expect(w.parse("C:\\dir\\file.txt")).toEqual(
                KNodeParsedPath(root = "C:\\", dir = "C:\\dir", base = "file.txt", ext = ".txt", name = "file")
            )
            expect(w.format(KNodeParsedPath(root = "C:\\", name = "a", ext = ".kt"))).toBe("C:\\a.kt")
            expect(w.format(KNodeParsedPath(dir = "C:\\dir", base = "b.txt"))).toBe("C:\\dir\\b.txt")
            expect(w.format(KNodeParsedPath(base = "rel.txt"))).toBe("rel.txt")

            // Additional Win32 UNC, drive-relative, trailing dots/separators, and relative overlap branches
            expect(w.normalize("C:.")).toBe("C:.")
            expect(w.normalize("\\\\server\\share\\a\\")).toBe("\\\\server\\share\\a\\")
            expect(w.resolve("C:\\a", "D:sub")).toBe("D:\\sub")
            expect(w.resolve("\\\\server\\share\\a", "\\\\other\\share\\b")).toBe("\\\\other\\share\\b")
            expect(w.relative("C:\\ab", "C:\\abc")).toBe("..\\abc")
            expect(w.relative("C:\\a\\b", "C:\\")).toBe("..\\..")
            expect(w.relative("\\\\server\\share\\a", "\\\\server\\share\\a\\b\\c")).toBe("b\\c")
            val resolvedDot = w.resolve(".")
            val expectedDot = if (resolvedDot.length >= 3 && resolvedDot[1] == ':' && resolvedDot[2] == '\\') "\\\\?\\$resolvedDot" else "."
            expect(w.toNamespacedPath(".")).toBe(expectedDot)
            expect(w.toNamespacedPath("\\\\.\\pipe\\foo")).toBe("\\\\.\\pipe\\foo")
            expect(w.dirname("\\\\")).toBe("\\")
            expect(w.dirname("//server/share/")).toBe("//server/share/")
            expect(w.dirname("C:\\\\")).toBe("C:\\")
            expect(w.basename("C:\\dir\\sub\\")).toBe("sub")
            expect(w.basename("\\\\server\\share\\file.kt", ".kt")).toBe("file")
            expect(w.extname("C:\\dir\\a.")).toBe(".")
            expect(w.extname("C:\\dir\\.dot.")).toBe(".")
            expect(w.parse("///a/b").root).toBe("/")
            expect(w.parse("C:foo.txt")).toEqual(
                KNodeParsedPath(root = "C:", dir = "C:", base = "foo.txt", ext = ".txt", name = "foo")
            )
            expect(w.parse("\\\\server\\share\\dir\\file.txt")).toEqual(
                KNodeParsedPath(
                    root = "\\\\server\\share\\",
                    dir = "\\\\server\\share\\dir",
                    base = "file.txt",
                    ext = ".txt",
                    name = "file"
                )
            )
        }

        it("exercises PosixPathEngine join overloads and PathGlobMatcher classes, escapes, braces, and **") {
            val p = PosixPathEngine
            expect(p.join("", "")).toBe(".")
            expect(p.join("", "b")).toBe("b")
            expect(p.join("a", "")).toBe("a")
            expect(p.join("", "", "")).toBe(".")
            expect(p.join("", "b", "c")).toBe("b/c")
            expect(p.join("a", "", "c")).toBe("a/c")
            expect(p.join("a", "b", "c")).toBe("a/b/c")

            // PathGlobMatcher brace expansion (including nested, single-literal, escaped), char classes, ?, **
            expect(PathGlobMatcher.matches("src/foo.kt", "src/{a,{b,foo}}.kt", windows = false)).toBe(true)
            expect(PathGlobMatcher.matches("src/{single}.kt", "src/{single}.kt", windows = false)).toBe(true)
            expect(PathGlobMatcher.matches("src/a,b.kt", "src/a\\,b.kt", windows = false)).toBe(true)
            expect(PathGlobMatcher.matches("a/b/c/d.txt", "a/**/**/d.txt", windows = false)).toBe(true)
            expect(PathGlobMatcher.matches("a/b/c", "a/**", windows = false)).toBe(true)
            expect(PathGlobMatcher.matches("a/b", "a/b/c", windows = false)).toBe(false)
            expect(PathGlobMatcher.matches("file1.txt", "file[0-9].txt", windows = false)).toBe(true)
            expect(PathGlobMatcher.matches("filea.txt", "file[!0-9].txt", windows = false)).toBe(true)
            expect(PathGlobMatcher.matches("file[a", "file[a", windows = false)).toBe(true) // unclosed '[' treated literally
            expect(PathGlobMatcher.matches("filea", "file[]", windows = false)).toBe(false)
            expect(PathGlobMatcher.matches("a*b", "a\\*b", windows = false)).toBe(true)
            expect(PathGlobMatcher.matches("a/", "a\\", windows = false)).toBe(false)
            expect(PathGlobMatcher.matches("SRC\\Foo.KT", "src/**/*.kt", windows = true)).toBe(true)
        }
    }
}
