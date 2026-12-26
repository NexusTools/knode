package com.nexustools.knode.ast.shell

import com.nexustools.knode.ast.model.AstParseOptions
import com.nexustools.knode.ast.source.SourceDocument

internal enum class ShellDialect {
    POSIX,
    BASH,
    ZSH,
    POWERSHELL;

    val isPowerShell: Boolean
        get() = this == POWERSHELL

    companion object {
        const val FLAG_POSIX: Int = 1
        const val FLAG_BASH: Int = 2
        const val FLAG_ZSH: Int = 4
        const val FLAG_POWERSHELL: Int = 8

        fun resolve(doc: SourceDocument, options: AstParseOptions): ShellDialect {
            val flags = options.dialectFlags
            if ((flags and FLAG_POWERSHELL) != 0) return POWERSHELL
            if ((flags and FLAG_ZSH) != 0) return ZSH
            if ((flags and FLAG_BASH) != 0) return BASH
            if ((flags and FLAG_POSIX) != 0) return POSIX

            val effectivePath = if (options.filePath != "<anonymous>") options.filePath else doc.path
            val lower = effectivePath.trim().lowercase()
            return when {
                lower.endsWith(".ps1") || lower.endsWith(".psm1") || lower.endsWith(".psd1") -> POWERSHELL
                lower.endsWith(".zsh") || lower.endsWith(".zshrc") || lower.endsWith(".zprofile") -> ZSH
                lower.endsWith(".bash") || lower.endsWith(".bashrc") || lower.endsWith(".bash_profile") -> BASH
                lower.endsWith(".sh") -> POSIX
                doc.text.startsWith("#!") -> {
                    val firstLine = doc.lineText(0).lowercase()
                    when {
                        firstLine.contains("pwsh") || firstLine.contains("powershell") -> POWERSHELL
                        firstLine.contains("zsh") -> ZSH
                        firstLine.contains("bash") -> BASH
                        else -> POSIX
                    }
                }
                else -> BASH
            }
        }
    }
}
