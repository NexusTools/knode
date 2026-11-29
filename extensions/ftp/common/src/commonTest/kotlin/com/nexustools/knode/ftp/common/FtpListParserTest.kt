package com.nexustools.knode.ftp.common

import com.nexustools.knode.jest.dsl.JestSuiteNode
import com.nexustools.knode.jest.dsl.jestSuite

val ftpListParserSuite: JestSuiteNode = jestSuite("FtpListParser") {
    describe("RFC 3659 MLSD, MLST, and MDTM timestamp handling") {
        it("parses MLSD fact lines across files, directories, symlinks, and timestamps") {
            val listing = listOf(
                "type=cdir;sizd=4096;modify=20250501120000; .",
                "type=dir;sizd=4096;modify=20250501120530;perm=el; src",
                "type=file;size=1048576;modify=20250502081545.250;perm=adfrw;UNIX.mode=0644; release archive.tar.gz",
                "type=OS.unix=slink:/var/data/current;size=18;modify=20250503000000; latest"
            ).joinToString("\r\n")

            val entries = FtpListParser.parseMlsd(listing)
            expect(entries).toHaveLength(4)

            expect(entries[0].type).toBe(FtpFileType.CURRENT_DIR)
            expect(entries[0].isDirectory).toBeTruthy()

            expect(entries[1].name).toBe("src")
            expect(entries[1].type).toBe(FtpFileType.DIRECTORY)
            expect(entries[1].permissions).toBe("el")

            expect(entries[2].name).toBe("release archive.tar.gz")
            expect(entries[2].type).toBe(FtpFileType.FILE)
            expect(entries[2].size).toBe(1_048_576L)
            expect(entries[2].modifiedAtRaw).toBe("20250502081545.250")
            expect(entries[2].modifiedAt).toBeNotNull()

            expect(entries[3].type).toBe(FtpFileType.SYMLINK)
            expect(entries[3].symlinkTarget).toBe("/var/data/current")
        }

        it("parses single-line MLST replies and roundtrips MDTM timestamps") {
            val reply = FtpReply(
                code = 250,
                lines = listOf(
                    "Listing /readme.md",
                    " type=file;size=42;modify=20240229235959; /readme.md",
                    "End"
                )
            )
            val entry = FtpListParser.parseMlst(reply)
            expect(entry).toBeNotNull()
            expect(entry!!.size).toBe(42L)
            expect(entry.name).toBe("/readme.md")

            val epoch = FtpListParser.parseMdtmTimestamp("20240229235959")
            expect(epoch).toBeNotNull()
            expect(FtpListParser.formatMlsxTimestamp(epoch!!)).toBe("20240229235959")
        }
    }

    describe("UNIX ls -l and DOS IIS LIST parsing") {
        it("parses UNIX file, directory, symlink, and spaced filename lines") {
            val unixListing = """
                total 128
                drwxr-xr-x   2 alice  staff       4096 Jan 15 09:30 docs folder
                -rw-r--r--   1 alice  staff      65536 Dec  4  2023 report final.pdf
                lrwxrwxrwx   1 root   wheel         12 Feb  1 14:22 bin -> /usr/bin/app
            """.trimIndent()

            val entries = FtpListParser.parseList(unixListing)
            expect(entries).toHaveLength(3)

            expect(entries[0].type).toBe(FtpFileType.DIRECTORY)
            expect(entries[0].name).toBe("docs folder")
            expect(entries[0].owner).toBe("alice")
            expect(entries[0].group).toBe("staff")

            expect(entries[1].type).toBe(FtpFileType.FILE)
            expect(entries[1].name).toBe("report final.pdf")
            expect(entries[1].size).toBe(65536L)
            expect(entries[1].permissions).toBe("rw-r--r--")

            expect(entries[2].type).toBe(FtpFileType.SYMLINK)
            expect(entries[2].name).toBe("bin")
            expect(entries[2].symlinkTarget).toBe("/usr/bin/app")
        }

        it("parses DOS/Windows IIS directory listings with 12-hour AM/PM clock") {
            val dosListing = """
                05-12-25  02:45PM       <DIR>          Uploads
                05-12-25  09:05AM              1024768 backup 2025.zip
            """.trimIndent()

            val entries = FtpListParser.parseList(dosListing)
            expect(entries).toHaveLength(2)

            expect(entries[0].type).toBe(FtpFileType.DIRECTORY)
            expect(entries[0].name).toBe("Uploads")
            expect(entries[1].type).toBe(FtpFileType.FILE)
            expect(entries[1].size).toBe(1_024_768L)
            expect(entries[1].name).toBe("backup 2025.zip")
        }
    }
}
