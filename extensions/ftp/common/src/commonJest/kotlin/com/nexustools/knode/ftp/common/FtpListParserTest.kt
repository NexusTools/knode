package com.nexustools.knode.ftp.common

import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.JestSuiteNode
import com.nexustools.knode.jest.dsl.jestSuite

@JestSuite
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

            val extra = listOf(
                "type=pdir;sizd=0; ..",
                "type=slink;unix.owner=alice;unix.group=wheel; linkonly",
                "type=custom;unix.uid=1000;unix.gid=1000;unix.mode=0755; odd",
                "size=77; no_type.txt",
                "",
                "malformed_without_space",
                "nofacts line",
                ";;; blankfacts"
            ).joinToString("\n")
            val extraEntries = FtpListParser.parseMlsd(extra)
            expect(extraEntries).toHaveLength(4)
            expect(extraEntries[0].type).toBe(FtpFileType.PARENT_DIR)
            expect(extraEntries[1].type).toBe(FtpFileType.SYMLINK)
            expect(extraEntries[1].owner).toBe("alice")
            expect(extraEntries[1].group).toBe("wheel")
            expect(extraEntries[2].type).toBe(FtpFileType.UNKNOWN)
            expect(extraEntries[2].permissions).toBe("0755")
            expect(extraEntries[3].type).toBe(FtpFileType.UNKNOWN)
            expect(extraEntries[3].size).toBe(77L)
        }

        it("parses single-line MLST replies, handles missing facts, and formats MLSD lines") {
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

            expect(FtpListParser.parseMlst(FtpReply.single(250, "No facts here"))).toBeNull()

            val epoch = FtpListParser.parseMdtmTimestamp("20240229235959")
            expect(epoch).toBeNotNull()
            expect(FtpListParser.formatMlsxTimestamp(epoch!!)).toBe("20240229235959")
            expect(FtpListParser.parseMdtmTimestamp("2024")).toBeNull()
            expect(FtpListParser.parseMdtmTimestamp("2024XX01000000")).toBeNull()

            expect(FtpListParser.formatMlsxLine(FtpFileEntry("a.txt", FtpFileType.FILE, 12L, permissions = "rw")))
                .toBe("type=file;size=12;perm=rw; a.txt")
            expect(FtpListParser.formatMlsxLine(FtpFileEntry("dir", FtpFileType.DIRECTORY, 0L)))
                .toBe("type=dir;sizd=0; dir")
            expect(FtpListParser.formatMlsxLine(FtpFileEntry(".", FtpFileType.CURRENT_DIR)))
                .toBe("type=cdir; .")
            expect(FtpListParser.formatMlsxLine(FtpFileEntry("..", FtpFileType.PARENT_DIR)))
                .toBe("type=pdir; ..")
            expect(FtpListParser.formatMlsxLine(FtpFileEntry("lnk", FtpFileType.SYMLINK, symlinkTarget = "/tgt")))
                .toBe("type=OS.unix=slink:/tgt; lnk")
            expect(FtpListParser.formatMlsxLine(FtpFileEntry("lnk2", FtpFileType.SYMLINK)))
                .toBe("type=OS.unix=slink; lnk2")
            expect(FtpListParser.formatMlsxLine(FtpFileEntry("unk", FtpFileType.UNKNOWN)))
                .toBe("type=file; unk")
        }
    }

    describe("UNIX ls -l and DOS IIS LIST parsing") {
        it("parses UNIX file, directory, special nodes, permissions, symlinks, and skips malformed lines") {
            val unixListing = """
                total 128

                drwxr-xr-x   2 alice  staff       4096 Jan 15 09:30 docs folder
                drwxr-xr-x   2 alice  staff       4096 Jan 15 09:30 .
                drwxr-xr-x   2 alice  staff       4096 Jan 15 09:30 ..
                -rwsr-sr-t   1 alice  staff      65536 Dec  4  2023 report final.pdf
                lrwxrwxrwx   1 root   wheel         12 Feb  1 14:22 bin -> /usr/bin/app
                lrwxrwxrwx   1 root   wheel         12 Feb  1 14:22 dangling
                crw-rw----   1 root   tty            0 Mar 10 10:00 ttyS0
                this is not a valid listing line
            """.trimIndent()

            val entries = FtpListParser.parseList(unixListing)
            expect(entries).toHaveLength(7)

            expect(entries[0].type).toBe(FtpFileType.DIRECTORY)
            expect(entries[0].name).toBe("docs folder")
            expect(entries[0].owner).toBe("alice")
            expect(entries[0].group).toBe("staff")

            expect(entries[1].type).toBe(FtpFileType.CURRENT_DIR)
            expect(entries[2].type).toBe(FtpFileType.PARENT_DIR)

            expect(entries[3].type).toBe(FtpFileType.FILE)
            expect(entries[3].name).toBe("report final.pdf")
            expect(entries[3].size).toBe(65536L)
            expect(entries[3].permissions).toBe("rwsr-sr-t")

            expect(entries[4].type).toBe(FtpFileType.SYMLINK)
            expect(entries[4].name).toBe("bin")
            expect(entries[4].symlinkTarget).toBe("/usr/bin/app")

            expect(entries[5].type).toBe(FtpFileType.SYMLINK)
            expect(entries[5].name).toBe("dangling")
            expect(entries[5].symlinkTarget).toBeNull()

            expect(entries[6].type).toBe(FtpFileType.UNKNOWN)
            expect(entries[6].name).toBe("ttyS0")

            val formattedFile = FtpListParser.formatUnixLine(FtpFileEntry("f.bin", FtpFileType.FILE, 99L, permissions = "rwxr-xr-x"))
            expect(formattedFile).toContain("-rwxr-xr-x")
            val formattedLink = FtpListParser.formatUnixLine(FtpFileEntry("l", FtpFileType.SYMLINK, 0L, symlinkTarget = "/x"))
            expect(formattedLink).toContain("l -> /x")
        }

        it("parses DOS/Windows IIS directory listings across AM/PM, midnight/noon, 24h, and 2/4-digit years") {
            val dosListing = """
                05-12-25  02:45PM       <DIR>          Uploads
                05-12-25  12:05AM              1024768 midnight.zip
                05-12-99  12:30PM                  512 y1999.txt
                05-12-2024 14:15                   100 fourdigit.log
            """.trimIndent()

            val entries = FtpListParser.parseList(dosListing)
            expect(entries).toHaveLength(4)

            expect(entries[0].type).toBe(FtpFileType.DIRECTORY)
            expect(entries[0].name).toBe("Uploads")
            expect(entries[1].type).toBe(FtpFileType.FILE)
            expect(entries[1].size).toBe(1_024_768L)
            expect(entries[1].name).toBe("midnight.zip")
            expect(entries[2].name).toBe("y1999.txt")
            expect(entries[3].name).toBe("fourdigit.log")
            expect(entries[3].size).toBe(100L)
        }
    }
}
