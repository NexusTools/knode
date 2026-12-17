package com.nexustools.knode.modules.path

import com.nexustools.knode.api.KNodePathModule
import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.jestSuite
import com.nexustools.knode.model.KNodeParsedPath
import com.nexustools.knode.runtime.KNodeModuleId
import com.nexustools.knode.runtime.KNodeModuleRegistry

private class FakePathModule : KNodePathModule {
    override val sep: String = "|"
    override val delimiter: String = ";"
    override val posix: KNodePathModule get() = this
    override val win32: KNodePathModule get() = this

    override fun resolve(vararg paths: String): String = "fake-resolve:${paths.joinToString(",")}"
    override fun normalize(path: String): String = "fake-normalize:$path"
    override fun isAbsolute(path: String): Boolean = path.startsWith("|")
    override fun join(vararg paths: String): String = "fake-join:${paths.joinToString("|")}"
    override fun relative(from: String, to: String): String = "fake-relative:$from->$to"
    override fun toNamespacedPath(path: String): String = "fake-ns:$path"
    override fun dirname(path: String): String = "fake-dir:$path"
    override fun basename(path: String, suffix: String?): String = "fake-base:$path:${suffix.orEmpty()}"
    override fun extname(path: String): String = "fake-ext:$path"
    override fun parse(path: String): KNodeParsedPath = KNodeParsedPath(base = "fake:$path")
    override fun format(pathObject: KNodeParsedPath): String = "fake-format:${pathObject.base}"
    override fun matchesGlob(path: String, pattern: String): Boolean = path == pattern
}

@JestSuite("PathJsDelegation")
val pathJsDelegationSuite = jestSuite("PathJsDelegation") {
    afterEach {
        KNodeModuleRegistry.clear()
    }

    describe("PathJsDelegation") {
        it("delegatesToRegisteredModuleAndFallsBackToHostEngineWhenUnregisteredOrSelf") {
            // 1. Unregistered fallback
            expect(KNodePath.sep).toBe("/")
            expect(KNodePath.delimiter).toBe(":")
            expect(KNodePath.posix).toBe(PosixPathEngine)
            expect(KNodePath.win32).toBe(Win32PathEngine)
            expect(KNodePath.resolve("/a", "b")).toBe("/a/b")
            expect(KNodePath.normalize("/a//b/..")).toBe("/a")
            expect(KNodePath.isAbsolute("/a")).toBe(true)
            expect(KNodePath.join("a", "b")).toBe("a/b")
            expect(KNodePath.join("a", "b", "c")).toBe("a/b/c")
            expect(KNodePath.join("a", "b", "c", "d")).toBe("a/b/c/d")
            expect(KNodePath.relative("/a/b", "/a/c")).toBe("../c")
            expect(KNodePath.toNamespacedPath("/a")).toBe("/a")
            expect(KNodePath.dirname("/a/b")).toBe("/a")
            expect(KNodePath.basename("/a/b.txt", ".txt")).toBe("b")
            expect(KNodePath.extname("a.kt")).toBe(".kt")
            expect(KNodePath.parse("/a/b.kt").base).toBe("b.kt")
            expect(KNodePath.format(KNodeParsedPath(dir = "/a", base = "b"))).toBe("/a/b")
            expect(KNodePath.matchesGlob("a/b.kt", "a/*.kt")).toBe(true)

            // 2. Self-registered fallback (loaded === this)
            KNodeModuleRegistry.registerProvider(KNodePathModuleProvider)
            expect(KNodePath.join("x", "y")).toBe("x/y")

            // 3. External module registered (e.g. NodeJsPathModule / WebPathModule)
            val fake = FakePathModule()
            KNodeModuleRegistry.registerInstance(KNodeModuleId.PATH, fake)
            expect(KNodePath.sep).toBe("|")
            expect(KNodePath.delimiter).toBe(";")
            expect(KNodePath.posix).toBe(fake)
            expect(KNodePath.win32).toBe(fake)
            expect(KNodePath.resolve("a", "b")).toBe("fake-resolve:a,b")
            expect(KNodePath.normalize("a")).toBe("fake-normalize:a")
            expect(KNodePath.isAbsolute("|a")).toBe(true)
            expect(KNodePath.join("a", "b")).toBe("fake-join:a|b")
            expect(KNodePath.join("a", "b", "c")).toBe("fake-join:a|b|c")
            expect(KNodePath.join("a", "b", "c", "d")).toBe("fake-join:a|b|c|d")
            expect(KNodePath.relative("a", "b")).toBe("fake-relative:a->b")
            expect(KNodePath.toNamespacedPath("a")).toBe("fake-ns:a")
            expect(KNodePath.dirname("a")).toBe("fake-dir:a")
            expect(KNodePath.basename("a.tx", ".tx")).toBe("fake-base:a.tx:.tx")
            expect(KNodePath.extname("a")).toBe("fake-ext:a")
            expect(KNodePath.parse("a").base).toBe("fake:a")
            expect(KNodePath.format(KNodeParsedPath(base = "x"))).toBe("fake-format:x")
            expect(KNodePath.matchesGlob("p", "p")).toBe(true)
        }
    }
}
