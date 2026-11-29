package com.nexustools.knode.ftp.server

import com.nexustools.knode.ftp.common.FtpException
import com.nexustools.knode.ftp.common.FtpFileType
import com.nexustools.knode.jest.dsl.JestSuiteNode
import com.nexustools.knode.jest.dsl.jestSuite
import com.nexustools.knode.loop.KNodeEventLoop

val inMemoryFtpFilesystemSuite: JestSuiteNode = jestSuite("InMemoryFtpFilesystem") {
    describe("virtual path resolution and file operations") {
        it("prevents path traversal escaping root and manages files, dirs, renames, and offsets") {
            val loop = KNodeEventLoop.current()
            val fs = InMemoryFtpFilesystem(loop)
            val escaped = fs.resolvePath("/docs/subdir", "../../../etc/passwd")
            expect(escaped).toBe("/etc/passwd")

            expect(fs.mkdir("/projects")).toBeTruthy()
            expect(fs.mkdir("/projects/knode")).toBeTruthy()
            fs.putFile("/projects/knode/hello.txt", "HelloWorld-12345".encodeToByteArray())

            val entries = fs.list("/projects/knode")
            expect(entries).toHaveLength(1)
            expect(entries[0].name).toBe("hello.txt")
            expect(entries[0].type).toBe(FtpFileType.FILE)
            expect(entries[0].size).toBe(16L)

            expect(fs.stat("/projects/knode/hello.txt")?.size).toBe(16L)

            val partialStream = fs.openRead("/projects/knode/hello.txt", offset = 5L)
            val tailBytes = partialStream.readAll().await().toByteArray().decodeToString()
            expect(tailBytes).toBe("World-12345")

            expect(fs.rename("/projects/knode/hello.txt", "/projects/knode/renamed.txt")).toBeTruthy()
            expect(fs.stat("/projects/knode/hello.txt")).toBeNull()
            expect(fs.getFileBytes("/projects/knode/renamed.txt")?.decodeToString()).toBe("HelloWorld-12345")

            expect(fs.delete("/projects/knode/renamed.txt")).toBeTruthy()
            expect(fs.rmdir("/projects/knode")).toBeTruthy()
            expect(fs.list("/projects")).toHaveLength(0)

            expect.suspending {
                fs.list("/missing-folder")
            }.rejects.toThrow(FtpException::class)
        }
    }
}
