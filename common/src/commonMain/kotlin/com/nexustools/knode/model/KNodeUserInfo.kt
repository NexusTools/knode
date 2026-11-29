package com.nexustools.knode.model

/**
 * Current OS user identity returned by `os.userInfo`.
 */
data class KNodeUserInfo(
    val uid: Int,
    val gid: Int,
    val username: String,
    val homedir: String,
    val shell: String? = null
)
