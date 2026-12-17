package com.nexustools.knode.ftp.server

import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.ftp.common.FtpException
import com.nexustools.knode.ftp.common.FtpFileType
import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.JestSuiteNode
import com.nexustools.knode.jest.dsl.jestSuite
import com.nexustools.knode.loop.KNodeEventLoop

@JestSuite
val inMemoryFtpFilesystemSuite: JestSuiteNode = jestSuite("InMemoryFtpFilesystem") {
    describe("virtual path resolution and file operations") {
        it("prevents path traversal escaping root and manages files, dirs, renames, chmod, and offsets") {
            val loop = KNodeEventLoop.current()
            val fs = InMemoryFtpFilesystem(loop)
            val escaped = fs.resolvePath("/docs/subdir", "../../../etc/passwd")
            expect(escaped).toBe("/etc/passwd")
            expect(fs.resolvePath("/", "..\\..\\secret")).toBe("/secret")
            expect(fs.resolvePath("/a", ".")).toBe("/a")

            expect(fs.mkdir("/projects")).toBeTruthy()
            expect(fs.mkdir("/projects")).toBe(false)
            expect(fs.mkdir("/")).toBe(false)
            expect(fs.mkdir("/missing/sub")).toBe(false)
            expect(fs.mkdir("/projects/knode")).toBeTruthy()
            fs.putFile("/projects/knode/hello.txt", "HelloWorld-12345".encodeToByteArray())

            val entries = fs.list("/projects/knode")
            expect(entries).toHaveLength(1)
            expect(entries[0].name).toBe("hello.txt")
            expect(entries[0].type).toBe(FtpFileType.FILE)
            expect(entries[0].size).toBe(16L)

            // List single file returns singleton list
            expect(fs.list("/projects/knode/hello.txt")).toHaveLength(1)
            expect(fs.stat("/projects/knode/hello.txt")?.size).toBe(16L)
            expect(fs.stat("/")?.type).toBe(FtpFileType.DIRECTORY)

            // chmod on file, dir, and missing path
            expect(fs.chmod("/projects/knode/hello.txt", 0b111101000)).toBe(true)
            expect(fs.stat("/projects/knode/hello.txt")?.permissions).toBe("-rwxr-x---")
            expect(fs.chmod("/projects/knode", 0b111000000)).toBe(true)
            expect(fs.stat("/projects/knode")?.permissions).toBe("drwx------")
            expect(fs.chmod("/no-such-file", 0b111111111)).toBe(false)

            val partialStream = fs.openRead("/projects/knode/hello.txt", offset = 5L)
            val tailBytes = partialStream.readAll().await().toByteArray().decodeToString()
            expect(tailBytes).toBe("World-12345")

            // openWrite with offset on existing file (in-place patch) & new file (zero-padded) & append
            val patchStream = fs.openWrite("/projects/knode/hello.txt", offset = 5L, append = false)
            patchStream.write(KNodeBuffer.from("KNode"))
            patchStream.end().await()
            expect(fs.getFileBytes("/projects/knode/hello.txt")?.decodeToString()).toBe("HelloKNode-12345")

            val appendStream = fs.openWrite("/projects/knode/hello.txt", offset = 0L, append = true)
            appendStream.write(KNodeBuffer.from("!"))
            appendStream.end().await()
            expect(fs.getFileBytes("/projects/knode/hello.txt")?.decodeToString()).toBe("HelloKNode-12345!")

            val offsetNewStream = fs.openWrite("/projects/knode/sparse.bin", offset = 3L, append = false)
            offsetNewStream.write(KNodeBuffer.from("AB"))
            offsetNewStream.end().await()
            expect(fs.getFileBytes("/projects/knode/sparse.bin")?.contentEquals(byteArrayOf(0, 0, 0, 'A'.code.toByte(), 'B'.code.toByte()))).toBe(true)

            expect(fs.rename("/projects/knode/hello.txt", "/projects/knode/renamed.txt")).toBeTruthy()
            expect(fs.stat("/projects/knode/hello.txt")).toBeNull()
            expect(fs.rename("/", "/x")).toBe(false)
            expect(fs.rename("/missing", "/x")).toBe(false)
            expect(fs.rename("/projects/knode/renamed.txt", "/no-parent/x")).toBe(false)

            // Cannot rmdir non-empty dir or delete dir
            expect(fs.rmdir("/projects/knode")).toBe(false)
            expect(fs.delete("/projects/knode")).toBe(false)
            expect(fs.delete("/")).toBe(false)
            expect(fs.rmdir("/")).toBe(false)

            expect(fs.delete("/projects/knode/renamed.txt")).toBeTruthy()
            expect(fs.delete("/projects/knode/sparse.bin")).toBeTruthy()
            expect(fs.rmdir("/projects/knode")).toBeTruthy()
            expect(fs.list("/projects")).toHaveLength(0)

            expect.suspending { fs.list("/missing-folder") }.rejects.toThrow(FtpException::class)
            expect.suspending { fs.openRead("/missing-file", 0L) }.rejects.toThrow(FtpException::class)
            expect.suspending { fs.openWrite("/", 0L, false) }.rejects.toThrow(FtpException::class)
            expect.suspending { fs.openWrite("/missing-dir/file", 0L, false) }.rejects.toThrow(FtpException::class)
            expect.suspending { fs.openWrite("/projects", 0L, false) }.rejects.toThrow(FtpException::class)
        }
    }
}
