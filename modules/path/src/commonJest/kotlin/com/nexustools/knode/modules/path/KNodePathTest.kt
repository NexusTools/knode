package com.nexustools.knode.modules.path

import com.nexustools.knode.KNode
import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.jestSuite
import com.nexustools.knode.model.KNodeParsedPath
import com.nexustools.knode.runtime.KNodeModuleId
import com.nexustools.knode.runtime.KNodeModuleRegistry

@JestSuite("KNodePath")
val knodePathSuite = jestSuite("KNodePath") {
    afterEach {
        KNodeModuleRegistry.clear()
    }

    describe("KNodePath") {
        it("posixEngineHandlesCoreOperations") {
            val p = KNodePath.posix
            expect(p.sep).toBe("/")
            expect(p.delimiter).toBe(":")
            expect(p.join("/foo", "bar", "baz/asdf", "quux", "..")).toBe("/foo/bar/baz/asdf")
            expect(p.normalize("/foo/bar//baz/asdf/quux/..")).toBe("/foo/bar/baz/asdf")
            expect(p.resolve("/foo/bar", "/tmp/file/", "..", "/wwwroot", "static_files/png/", "../gif/image.gif")).toBe("/wwwroot/static_files/gif/image.gif")
            expect(p.isAbsolute("/foo/bar")).toBe(true)
            expect(p.isAbsolute("foo/bar")).toBe(false)
            expect(p.relative("/data/orandea/test/aaa", "/data/orandea/impl/bbb")).toBe("../../impl/bbb")
            expect(p.dirname("/foo/bar/baz/asdf/quux")).toBe("/foo/bar/baz/asdf")
            expect(p.basename("/foo/bar/baz/asdf/quux.html")).toBe("quux.html")
            expect(p.basename("/foo/bar/baz/asdf/quux.html", ".html")).toBe("quux")
            expect(p.extname("index.html")).toBe(".html")
            expect(p.extname(".index")).toBe("")
            expect(p.extname(".index.md")).toBe(".md")
            expect(p.extname("index.")).toBe(".")
            expect(p.toNamespacedPath("/a/b")).toBe("/a/b")

            val parsed = p.parse("/home/user/dir/file.txt")
            expect(parsed).toEqual(KNodeParsedPath("/", "/home/user/dir", "file.txt", ".txt", "file"))
            expect(p.format(parsed)).toBe("/home/user/dir/file.txt")
            expect(p.matchesGlob("/foo/bar/baz.kt", "/foo/**/*.kt")).toBe(true)
            expect(p.matchesGlob("src/main/App.kt", "src/{main,test}/*.kt")).toBe(true)
            expect(p.matchesGlob("src/other/App.kt", "src/{main,test}/*.kt")).toBe(false)
        }

        it("win32EngineHandlesDriveAndUncPaths") {
            val w = KNodePath.win32
            expect(w.sep).toBe("\\")
            expect(w.delimiter).toBe(";")
            expect(w.normalize("C:\\temp\\\\foo\\bar\\..\\bar")).toBe("C:\\temp\\foo\\bar")
            expect(w.join("C:\\foo", "bar", "baz\\quux", "..")).toBe("C:\\foo\\bar\\baz")
            expect(w.resolve("C:\\ignore", "D:\\dir\\sub\\..\\file.txt")).toBe("D:\\dir\\file.txt")
            expect(w.isAbsolute("C:\\foo")).toBe(true)
            expect(w.isAbsolute("\\\\server\\share\\file")).toBe(true)
            expect(w.isAbsolute("foo\\bar")).toBe(false)
            expect(w.relative("C:\\orandea\\test\\aaa", "C:\\orandea\\impl\\bbb")).toBe("..\\..\\impl\\bbb")
            expect(w.toNamespacedPath("C:\\Windows\\System32")).toBe("\\\\?\\C:\\Windows\\System32")
            expect(w.toNamespacedPath("\\\\server\\share\\file")).toBe("\\\\?\\UNC\\server\\share\\file")
            expect(w.dirname("C:\\home\\user\\dir\\file.txt")).toBe("C:\\home\\user\\dir")
            expect(w.basename("C:\\home\\user\\dir\\file.txt", ".txt")).toBe("file")
            expect(w.extname("C:\\home\\user\\dir\\file.txt")).toBe(".txt")

            val parsed = w.parse("C:\\path\\dir\\file.txt")
            expect(parsed).toEqual(KNodeParsedPath("C:\\", "C:\\path\\dir", "file.txt", ".txt", "file"))
            expect(w.format(parsed)).toBe("C:\\path\\dir\\file.txt")
            expect(w.matchesGlob("C:\\src\\Main.kt", "c:\\src\\*.kt")).toBe(true)
        }

        it("providerRegistersAndIntegratesWithKNodeRegistry") {
            KNodeModuleRegistry.registerProvider(KNodePathModuleProvider)
            expect(KNode.path).toBe(KNodePath)
            expect(KNode.isModuleLoaded(KNodeModuleId.PATH)).toBe(true)
        }

        it("selectEngineUsesWin32ForAndroidRobolectricWindowsHostPaths") {
            expect(KNodePath.selectEngine("win32") { "/ignored" }).toBe(KNodePath.win32)
            expect(KNodePath.selectEngine("linux") { "C:\\ignored" }).toBe(KNodePath.posix)
            expect(KNodePath.selectEngine("android") { "/data/user/0/app/files" }).toBe(KNodePath.posix)
            expect(KNodePath.selectEngine("android") { "C:\\Users\\test\\robolectric\\files" }).toBe(KNodePath.win32)
        }
    }
}
