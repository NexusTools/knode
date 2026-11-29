package com.nexustools.knode.ftp.client

/**
 * Progress snapshot emitted during FTP file upload and download transfers.
 */
data class FtpTransferProgress(
    val bytesTransferred: Long,
    val totalBytes: Long?,
    val bytesPerSecond: Double,
    val resumedOffset: Long = 0L
)
