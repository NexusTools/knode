package com.nexustools.knode.ftp.common

/**
 * Parsed FTP control command with canonical uppercase verb and optional argument.
 */
data class FtpCommand(
    val verb: String,
    val argument: String? = null
) {
    val canonicalVerb: String = verb.trim().uppercase()

    fun serialize(): String = if (argument.isNullOrEmpty()) {
        "$canonicalVerb\r\n"
    } else {
        "$canonicalVerb $argument\r\n"
    }

    companion object {
        const val USER = "USER"
        const val PASS = "PASS"
        const val ACCT = "ACCT"
        const val AUTH = "AUTH"
        const val PBSZ = "PBSZ"
        const val PROT = "PROT"
        const val CCC = "CCC"
        const val FEAT = "FEAT"
        const val OPTS = "OPTS"
        const val SYST = "SYST"
        const val TYPE = "TYPE"
        const val MODE = "MODE"
        const val STRU = "STRU"
        const val PASV = "PASV"
        const val EPSV = "EPSV"
        const val PORT = "PORT"
        const val EPRT = "EPRT"
        const val PWD = "PWD"
        const val CWD = "CWD"
        const val CDUP = "CDUP"
        const val MKD = "MKD"
        const val RMD = "RMD"
        const val DELE = "DELE"
        const val RNFR = "RNFR"
        const val RNTO = "RNTO"
        const val LIST = "LIST"
        const val NLST = "NLST"
        const val MLSD = "MLSD"
        const val MLST = "MLST"
        const val RETR = "RETR"
        const val STOR = "STOR"
        const val APPE = "APPE"
        const val STOU = "STOU"
        const val REST = "REST"
        const val SIZE = "SIZE"
        const val MDTM = "MDTM"
        const val ABOR = "ABOR"
        const val NOOP = "NOOP"
        const val QUIT = "QUIT"
        const val STAT = "STAT"
        const val SITE = "SITE"
        const val ALLO = "ALLO"
        const val REIN = "REIN"
        const val SMNT = "SMNT"
        const val HELP = "HELP"
        const val XPWD = "XPWD"
        const val XCWD = "XCWD"
        const val XMKD = "XMKD"
        const val XRMD = "XRMD"

        fun parse(line: String): FtpCommand {
            val trimmed = line.trimEnd('\r', '\n')
            val spaceIdx = trimmed.indexOf(' ')
            return if (spaceIdx < 0) {
                FtpCommand(trimmed.trim().uppercase(), null)
            } else {
                val verb = trimmed.substring(0, spaceIdx).trim().uppercase()
                val arg = trimmed.substring(spaceIdx + 1)
                FtpCommand(verb, arg)
            }
        }
    }
}
