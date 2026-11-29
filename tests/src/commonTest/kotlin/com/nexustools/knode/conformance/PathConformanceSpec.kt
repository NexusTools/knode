package com.nexustools.knode.conformance

import com.nexustools.knode.KNode
import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.jestSuite
import com.nexustools.knode.model.KNodeParsedPath
import com.nexustools.knode.runtime.KNodeModuleId
import com.nexustools.knode.runtime.KNodeModuleRegistry

@JestSuite("PathConformance")
val pathConformanceSpec = jestSuite("PathConformance") {
    beforeEach {
        KNodeModuleRegistry.clear()
        ConformancePlatformSupport.installRuntime()
    }

    afterEach {
        KNodeModuleRegistry.clear()
    }

    describe("node:path edge cases mirrored from test-path-*.js") {
        it("validates POSIX join, normalize, resolve, relative, dirname, basename, extname, parse, format, and matchesGlob") {
            val p = KNode.path.posix
            expect(KNode.require(KNodeModuleId.PATH.specifier)).toBe(KNode.path)

            expect(p.sep).toBe("/")
            expect(p.delimiter).toBe(":")
            expect(p.join("/foo", "bar", "baz/asdf", "quux", "..")).toBe("/foo/bar/baz/asdf")
            expect(p.join()).toBe(".")
            expect(p.normalize("/foo/bar//baz/asdf/quux/..")).toBe("/foo/bar/baz/asdf")
            expect(p.resolve("/foo/bar", "/tmp/file/", "..", "/wwwroot", "static_files/png/", "../gif/image.gif"))
                .toBe("/wwwroot/static_files/gif/image.gif")
            expect(p.isAbsolute("/foo/bar")).toBe(true)
            expect(p.isAbsolute("foo/bar")).toBe(false)
            expect(p.relative("/data/orandea/test/aaa", "/data/orandea/impl/bbb")).toBe("../../impl/bbb")
            expect(p.dirname("/foo/bar/baz/asdf/quux")).toBe("/foo/bar/baz/asdf")
            expect(p.basename("/foo/bar/baz/asdf/quux.html", ".html")).toBe("quux")
            expect(p.extname("index.html")).toBe(".html")
            expect(p.extname(".index")).toBe("")
            expect(p.extname(".index.md")).toBe(".md")
            expect(p.extname("index.")).toBe(".")
            expect(p.toNamespacedPath("/var/log")).toBe("/var/log")

            val parsed = p.parse("/home/user/dir/file.txt")
            expect(parsed).toEqual(KNodeParsedPath("/", "/home/user/dir", "file.txt", ".txt", "file"))
            expect(p.format(parsed)).toBe("/home/user/dir/file.txt")
            expect(p.matchesGlob("/foo/bar/baz.kt", "/foo/**/*.kt")).toBe(true)
            expect(p.matchesGlob("src/main/App.kt", "src/{main,test}/*.kt")).toBe(true)
            expect(p.matchesGlob("src/other/App.kt", "src/{main,test}/*.kt")).toBe(false)
        }

        it("validates Win32 drive letters, UNC paths, toNamespacedPath, and case-insensitive globs") {
            val w = KNode.path.win32
            expect(w.sep).toBe("\\")
            expect(w.delimiter).toBe(";")
            expect(w.normalize("C:\\temp\\\\foo\\bar\\..\\baz")).toBe("C:\\temp\\foo\\baz")
            expect(w.join("C:\\foo", "bar", "baz\\quux", "..")).toBe("C:\\foo\\bar\\baz")
            expect(w.resolve("C:\\ignore", "D:\\dir\\sub\\..\\file.txt")).toBe("D:\\dir\\file.txt")
            expect(w.isAbsolute("C:\\Windows")).toBe(true)
            expect(w.isAbsolute("\\\\server\\share\\file")).toBe(true)
            expect(w.isAbsolute("foo\\bar")).toBe(false)
            expect(w.relative("C:\\orandea\\test\\aaa", "C:\\orandea\\impl\\bbb")).toBe("..\\..\\impl\\bbb")
            expect(w.toNamespacedPath("C:\\Windows\\System32")).toBe("\\\\?\\C:\\Windows\\System32")
            expect(w.toNamespacedPath("\\\\server\\share\\file")).toBe("\\\\?\\UNC\\server\\share\\file")

            val parsed = w.parse("C:\\path\\dir\\file.txt")
            expect(parsed).toEqual(KNodeParsedPath("C:\\", "C:\\path\\dir", "file.txt", ".txt", "file"))
            expect(w.format(parsed)).toBe("C:\\path\\dir\\file.txt")
            expect(w.matchesGlob("C:\\src\\Main.kt", "c:\\src\\*.kt")).toBe(true)
        }
    }
}
